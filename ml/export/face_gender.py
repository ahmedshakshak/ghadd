"""Measures one face gender candidate, exports it to LiteRT, and runs the face path on the person test crops.

    python -m export.face_gender --candidate tinyclip-vit-8m-16 --data data --faces data-faces --out build/face

Writes <out>/<candidate>/:
- face_gender.tflite: the image encoder alone (L2-normalized embedding). For the body classifier's candidate it is
  the same model as gender.tflite, so the package ships one file for both (decision 0043).
- face.json: metrics plus the models.json `faceGender` fragment, with the linear face head (`head`).
- face-answers-<detector>.json: for each Open Images person test crop and view (as in answers.json from
  export.classifier), the best face the detector finds in the top of the box, and its P(female).
- face-answers-portraits.json: the same for the FairFace portraits (export/face_data.py), shipped detector.

The head trains on FairFace face crops and, with config.FACE_TRAIN_FROM_PERSON_CROPS, also on the faces the shipped
detector finds in the Open Images person train crops (labeled with the person's gender).

Needs the `export` extra.
"""

from __future__ import annotations

import argparse
import json
from collections.abc import Callable
from pathlib import Path

import numpy as np
import torch
from PIL import Image

from export import backbones, config
from export.classifier import BATCH, Exported, batched, embed, head_json, tensors, torch_runner
from export.datasets import load_crops
from export.gpu_pair import LOGITS, HeadAnswers, crop_ids, save_logits
from export.litert import convert, latency_ms
from ghadd_ml.boxes import crop, letterbox
from ghadd_ml.contract import sha256_file
from ghadd_ml.faces import FaceDetector, FaceGender, search_region
from ghadd_ml.gender import ensemble, female_probability, head_logits, l2_normalize, softmax, zero_shot_logits
from ghadd_ml.linear import fit_with_validation, out_of_fold_logits
from ghadd_ml.metrics import accuracy
from ghadd_ml.shield import tflite_outputs_runner, tflite_runner
from ghadd_ml.tensors import to_input

FACE_SETS = ("train", "test", "test-small")
SURE = 0.9  # "sure" face answers in the report: at least this for one label
AGE_GROUPS = {"10-19": ("10-19",), "20-59": ("20-29", "30-39", "40-49", "50-59"), "60+": ("60-69", "70+")}


def face_scores(female: np.ndarray, entries: list[dict]) -> dict[str, float]:
    labels = np.array([e["gender"] == "female" for e in entries])
    result = {"accuracy": accuracy(female, labels)}
    for gender in ("female", "male"):
        mask = labels == (gender == "female")
        result[gender] = accuracy(female[mask], labels[mask])
    for race in sorted({e["race"] for e in entries}):
        mask = np.array([e["race"] == race for e in entries])
        result[f"race:{race}"] = accuracy(female[mask], labels[mask])
    for group, ages in AGE_GROUPS.items():
        mask = np.array([e["age"] in ages for e in entries])
        result[f"age:{group}"] = accuracy(female[mask], labels[mask])
    # Answers the fusion rule takes from a face when the body disagrees.
    sure = np.maximum(female, 1.0 - female) >= SURE
    result["sureShare"] = float(np.mean(sure)) if sure.size else float("nan")
    result["sureAccuracy"] = accuracy(female[sure], labels[sure])
    return result


def person_faces(
    directory: Path, detector: FaceDetector, spec: dict, layout: str = "NCHW"
) -> tuple[list[np.ndarray], list[dict]]:
    """Input tensors of the usable faces found in person crops, and their crop entries."""
    min_score, min_size = config.FACE_FUSION["minFaceScore"], config.FACE_TRAIN_MIN_SIZE
    found, entries = [], []
    for entry in load_crops(directory):
        with Image.open(directory / entry["file"]) as opened:
            person = opened.convert("RGB")
        best = detector.best(person, search_region([0, 0, person.width, person.height], config.FACE_REGION))
        if best is None:
            continue
        box, score = best
        if score < min_score or min(box[2] - box[0], box[3] - box[1]) < min_size:
            continue
        face = crop(person, box, config.FACE_CROP_EXPAND)
        square, _ = letterbox(face, spec["inputSize"], tuple(spec["resize"]["padColor"]))
        found.append(to_input(square, spec["normalize"]["mean"], spec["normalize"]["std"], layout))
        entries.append(entry)
    return found, entries


def person_answers(
    directory: Path, detector: FaceDetector, gender: FaceGender, views: list[tuple[str, float]]
) -> dict[str, object]:
    """The face path on each person crop in a folder: best face in the top of the box, and its P(female)."""
    crops = load_crops(directory)
    answers = []
    for entry in crops:
        with Image.open(directory / entry["file"]) as opened:
            person = opened.convert("RGB")
        faces = []
        for _, expand in views:
            image = crop(person, [0, 0, person.width, person.height], expand) if expand else person
            best = detector.best(image, search_region([0, 0, image.width, image.height], config.FACE_REGION))
            if best is None:
                faces.append(None)
                continue
            box, score = best
            size = float(min(box[2] - box[0], box[3] - box[1]))
            female = gender.female(image, box)
            faces.append({"score": round(score, 4), "size": round(size, 1), "female": round(female, 6)})
        answers.append({"file": entry["file"], "gender": entry["gender"], "tags": entry["tags"], "faces": faces})
    return {"version": 1, "views": [name for name, _ in views], "crops": answers}


def main() -> None:
    parser = argparse.ArgumentParser()
    parser.add_argument("--candidate", required=True, choices=config.FACE_GENDER_CANDIDATES)
    parser.add_argument("--data", type=Path, default=Path("data"))
    parser.add_argument("--faces", type=Path, default=Path("data-faces"))
    parser.add_argument("--out", type=Path, default=Path("build/face"))
    parser.add_argument(
        "--ship-only",
        action="store_true",
        help="embed with the exported encoder file (no PyTorch pass) and run only the shipped face detector",
    )
    args = parser.parse_args()
    torch.set_grad_enabled(False)

    candidate = config.CANDIDATES[args.candidate]
    out = args.out / args.candidate
    out.mkdir(parents=True, exist_ok=True)
    backbone = backbones.load(candidate)
    spec = {
        "inputSize": backbone.input_size,
        "layout": config.LAYOUT,
        "resize": {"mode": "letterbox", "padColor": list(config.PAD_COLOR)},
        "normalize": {"mean": [float(m) for m in backbone.mean], "std": [float(s) for s in backbone.std]},
    }
    folders = {name: args.faces / "fairface" / name for name in FACE_SETS}
    sets = {name: load_crops(folder) for name, folder in folders.items()}

    sample = torch.zeros(1, 3, backbone.input_size, backbone.input_size)
    # The image encoder alone (L2-normalized embedding out); the face head goes into models.json. With the body
    # classifier's candidate this is the same model as gender.tflite (decision 0043).
    ship = out / "face_gender.tflite"
    convert(Exported(backbone.image, None), sample, ship, config.CLASSIFIER_PRECISION, config.LAYOUT == "NHWC")
    lite: Callable[[np.ndarray], np.ndarray] = tflite_runner(ship)
    if args.ship_only:
        # The head trains on the shipped file's own embeddings; "torch" metrics then come from that file.
        run, layout = lite, config.LAYOUT
        embeddings = {name: embed(lite, tensors(folders[name], sets[name], spec)) for name in FACE_SETS}
    else:
        run, layout = torch_runner(backbone.image), "NCHW"
        embeddings = {
            name: embed(run, batched(tensors(folders[name], sets[name], spec, "NCHW"), BATCH)) for name in FACE_SETS
        }
    prompts = {
        label: [ensemble(backbone.encode_text(list(texts))).tolist()] for label, texts in config.FACE_PROMPTS.items()
    }
    train_embeddings = embeddings["train"]
    labels = np.array([e["gender"] == "female" for e in sets["train"]])
    ship_detector = FaceDetector(
        config.face_detector_fragment(config.SHIP_FACE_DETECTOR),
        tflite_outputs_runner(args.faces / "models" / f"{config.SHIP_FACE_DETECTOR}.tflite"),
    )
    person_train: list[dict] = []
    if config.FACE_TRAIN_FROM_PERSON_CROPS:
        faces, person_train = person_faces(args.data / "openimages" / "train", ship_detector, spec, layout)
        if faces:
            found = embed(run, iter(faces)) if args.ship_only else embed(run, batched(iter(faces), BATCH))
            train_embeddings = np.concatenate([train_embeddings, found])
            labels = np.concatenate([labels, [e["gender"] == "female" for e in person_train]])
    head, l2 = fit_with_validation(l2_normalize(train_embeddings), labels)
    metrics: dict[str, dict] = {}
    for name in ("test", "test-small"):
        zero_shot = softmax(zero_shot_logits(embeddings[name], prompts, backbone.logit_scale))[:, 0]
        linear = head.probability(l2_normalize(embeddings[name]))
        metrics[f"torch/{name}"] = {
            "zeroShot": face_scores(zero_shot, sets[name]),
            "linear": face_scores(linear, sets[name]),
        }
    print(json.dumps({args.candidate: metrics}, indent=1), flush=True)

    weights = candidate.model + (f" ({candidate.pretrained})" if candidate.pretrained else "")
    fragment = {
        "name": f"{args.candidate}-face",
        "license": candidate.license,
        "source": candidate.source,
        "weights": f"{weights}; face head in models.json, trained on FairFace (CC BY 4.0) and Open Images faces",
        "precision": config.CLASSIFIER_PRECISION,
        "inputType": "float32",
        **spec,
        "crop": {"expand": config.FACE_CROP_EXPAND},
        "output": {"format": "embedding", "dim": int(train_embeddings.shape[1])},
        "head": head_json(head),
        "fusion": config.FACE_FUSION,
    }
    # For the GPU pair (decision 0056): validation answers to calibrate against, test answers for its gate.
    train_ids = [*crop_ids("fairface", sets["train"]), *crop_ids("openimages", person_train)]
    held_out = out_of_fold_logits(l2_normalize(train_embeddings), labels, l2)
    logits = {"face_validation": HeadAnswers(held_out, labels, train_ids)}
    for name, key in (("test", "face"), ("test-small", "face_small")):
        shipped = embeddings[name] if args.ship_only else embed(lite, tensors(folders[name], sets[name], spec))
        metrics[f"ship/{name}"] = face_scores(female_probability(shipped, fragment), sets[name])
        women = np.array([e["gender"] == "female" for e in sets[name]])
        logits[key] = HeadAnswers(head_logits(shipped, fragment["head"]), women, crop_ids("fairface", sets[name]))
    save_logits(out / LOGITS, **logits)

    gender = FaceGender(fragment, lite)
    views = [("crop", 0.0), *config.REVEAL_VIEWS]
    found = {}
    for name in [config.SHIP_FACE_DETECTOR] if args.ship_only else config.FACE_DETECTORS:
        detector = FaceDetector(
            config.face_detector_fragment(name), tflite_outputs_runner(args.faces / "models" / f"{name}.tflite")
        )
        answers = person_answers(args.data / "openimages" / "test", detector, gender, views)
        (out / f"face-answers-{name}.json").write_text(json.dumps(answers) + "\n")
        found[name] = float(np.mean([c["faces"][0] is not None for c in answers["crops"]]))
    portraits = person_answers(args.faces / "portraits", ship_detector, gender, views)
    (out / "face-answers-portraits.json").write_text(json.dumps(portraits) + "\n")

    report = {
        "candidate": args.candidate,
        "license": candidate.license,
        "imageParameters": backbone.parameters(),
        "inputSize": backbone.input_size,
        "embeddings": "shipped file" if args.ship_only else "torch",
        "linearL2": l2,
        "crops": {**{name: len(entries) for name, entries in sets.items()}, "trainPersonFaces": len(person_train)},
        "metrics": metrics,
        "personCropsWithFace": found,
        "size": ship.stat().st_size,
        "encoderSha256": sha256_file(ship),
        "latencyMs": latency_ms(ship),
        "contract": fragment,
    }
    (out / "face.json").write_text(json.dumps(report, indent=1) + "\n")
    print(json.dumps({k: v for k, v in report.items() if k != "contract"}, indent=1))


if __name__ == "__main__":
    main()
