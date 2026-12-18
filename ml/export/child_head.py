"""Trains a child-or-adult head on the shipped face encoder and benchmarks it. Runs in CI only. Nothing here ships.

    python -m export.child_head --data data-child --classifier build/classifier --out build/child

- Encoder: the shipped gender.tflite from the classifier job; `--classifier` holds it and classifier.json. The face
  gender head runs on the same file (decision 0043).
- Faces: the shipped BlazeFace, box grown by 25% per side, as the face path cuts them. Half the train images are
  shrunk to 15-60% first, as for the face gender head.
- Head: logistic regression on the L2-normalized embedding, children and adults in equal numbers.
- Test: each validation image as cut and trimmed 5% per side (config.REVEAL_VIEWS). The face is found again in each.

Writes <out>/:
- child-head.json: the head in the models.json head format, P(child) = sigmoid(weights . e + bias). A CI artifact
  only; export.package never puts it into models.json.
- child-answers.json: P(child) per test face and view (eval/child.py).
- child.json: counts, accuracy, timing and sizes.
- child.md: the report section, for the job summary and report.md.

Needs numpy, pillow and ai-edge-litert (no PyTorch). Data: export/child_data.py.
"""

from __future__ import annotations

import argparse
import json
import statistics
import time
from collections.abc import Callable, Mapping
from pathlib import Path

import numpy as np
from PIL import Image

from eval import child
from export import child_data, config, face_data
from export.litert import latency_ms
from ghadd_ml.boxes import crop, letterbox
from ghadd_ml.contract import sha256_file
from ghadd_ml.faces import FaceDetector, search_region
from ghadd_ml.gender import l2_normalize
from ghadd_ml.linear import LinearHead, fit_with_validation
from ghadd_ml.shield import tflite_outputs_runner, tflite_runner
from ghadd_ml.tensors import to_input

SEED = 20261218
Encoder = Callable[[np.ndarray], np.ndarray]


def load(folder: Path, entry: Mapping, scale: float | None = None) -> Image.Image:
    with Image.open(folder / entry["file"]) as opened:
        image = opened.convert("RGB")
    return face_data.shrink(image, scale) if scale else image


def face_tensor(image: Image.Image, box: np.ndarray, spec: Mapping) -> np.ndarray:
    """The face crop as the face path cuts it, as an encoder input."""
    face = crop(image, box, config.FACE_CROP_EXPAND)
    square, _ = letterbox(face, spec["inputSize"], tuple(spec["resize"]["padColor"]))
    return to_input(square, spec["normalize"]["mean"], spec["normalize"]["std"], spec["layout"])


def balance(labels: np.ndarray, cap: int, rng: np.random.Generator) -> np.ndarray:
    """Indices with children and adults in equal numbers, at most `cap` each, in their original order."""
    labels = np.asarray(labels, dtype=bool)
    n = min(int(labels.sum()), int((~labels).sum()), cap)
    chosen: list[int] = []
    for value in (True, False):
        indices = np.flatnonzero(labels == value)
        chosen += indices[rng.permutation(len(indices))[:n]].tolist()
    return np.array(sorted(chosen), dtype=np.int64)


def train_head(
    folder: Path, entries: list[dict], detector: FaceDetector, encoder: Encoder, spec: Mapping, rng: np.random.Generator
) -> tuple[LinearHead, float, dict]:
    # Plan the shrinks first, so the second pass cuts the same faces.
    scales = [rng.uniform(*face_data.TRAIN_SHRINK) if rng.random() < 0.5 else None for _ in entries]
    found = []
    for entry, scale in zip(entries, scales, strict=True):
        image = load(folder, entry, scale)
        best = detector.best(image, [0, 0, image.width, image.height])
        if best is not None:
            found.append((entry, scale, best[0]))
    labels = np.array([entry["child"] for entry, _, _ in found], dtype=bool)
    keep = balance(labels, child_data.TRAIN_PER_CLASS, rng)
    embeddings = []
    for k, i in enumerate(keep):
        entry, scale, box = found[i]
        embeddings.append(encoder(face_tensor(load(folder, entry, scale), box, spec))[0])
        if k % 500 == 0:
            print(f"train faces embedded: {k}/{len(keep)}", flush=True)
    head, l2 = fit_with_validation(l2_normalize(np.array(embeddings)), labels[keep])
    counts = {
        "images": len(entries),
        "facesFound": len(found),
        "children": int(labels[keep].sum()),
        "adults": int((~labels[keep]).sum()),
        "teens": sum(found[i][0]["age"] == child_data.TEEN_AGE for i in keep),
    }
    return head, l2, counts


def bench_answers(
    folder: Path, entries: list[dict], detector: FaceDetector, encoder: Encoder, spec: Mapping, head: LinearHead
) -> dict:
    """P(child) per test image and view; the face is found again in each view, as in export.face_gender."""
    views = [("crop", 0.0), *config.REVEAL_VIEWS]
    faces = []
    for k, entry in enumerate(entries):
        image = load(folder, entry)
        answers = []
        for _, expand in views:
            view = crop(image, [0, 0, image.width, image.height], expand) if expand else image
            best = detector.best(view, search_region([0, 0, view.width, view.height], config.FACE_REGION))
            if best is None:
                answers.append(None)
                continue
            box, score = best
            p = float(head.probability(l2_normalize(encoder(face_tensor(view, box, spec))))[0])
            size = float(min(box[2] - box[0], box[3] - box[1]))
            answers.append({"score": round(score, 4), "size": round(size, 1), "child": round(p, 6)})
        faces.append({key: entry[key] for key in ("file", "age", "gender", "race")} | {"answers": answers})
        if k % 500 == 0:
            print(f"test images done: {k}/{len(entries)}", flush=True)
    return {"version": 1, "views": [name for name, _ in views], "faces": faces}


def head_microseconds(head: LinearHead, runs: int = 2000) -> float:
    """Median time of the head alone on one embedding (normalize, dot product, sigmoid), in microseconds."""
    embedding = np.random.default_rng(0).random((1, len(head.weight)))
    times = []
    for _ in range(runs):
        start = time.perf_counter()
        head.probability(l2_normalize(embedding))
        times.append(time.perf_counter() - start)
    return statistics.median(times) * 1e6


def accuracy(doc: Mapping) -> float:
    """Child-or-adult accuracy at 0.5 on view 0, faces found only."""
    faces = child.parse(doc)
    found = ~np.isnan(faces.child[:, 0])
    labels = np.isin(faces.age, list(child.CHILD_AGES))
    return float(np.mean((faces.child[found, 0] >= 0.5) == labels[found])) if found.any() else float("nan")


def main() -> None:
    parser = argparse.ArgumentParser()
    parser.add_argument("--data", type=Path, default=Path("data-child"))
    parser.add_argument("--classifier", type=Path, required=True, help="folder with gender.tflite, classifier.json")
    parser.add_argument("--out", type=Path, default=Path("build/child"))
    args = parser.parse_args()
    args.out.mkdir(parents=True, exist_ok=True)
    rng = np.random.default_rng(SEED)

    classifier = json.loads((args.classifier / "classifier.json").read_text())
    spec = classifier["contract"]
    encoder_path = args.classifier / "gender.tflite"
    encoder = tflite_runner(encoder_path)
    detector_path = args.data / "models" / f"{config.SHIP_FACE_DETECTOR}.tflite"
    detector = FaceDetector(
        config.face_detector_fragment(config.SHIP_FACE_DETECTOR), tflite_outputs_runner(detector_path)
    )
    train_dir, test_dir = args.data / "train", args.data / "test"
    train = json.loads((train_dir / "labels.json").read_text())
    test = json.loads((test_dir / "labels.json").read_text())

    head, l2, counts = train_head(train_dir, train, detector, encoder, spec, rng)
    print(json.dumps({"train": counts, "l2": l2}), flush=True)
    answers = bench_answers(test_dir, test, detector, encoder, spec, head)
    head_json = {"weights": [round(float(w), 7) for w in head.weight], "bias": round(float(head.bias), 7)}
    document = {
        "name": "child-head",
        "note": "Benchmark only. Not in models.json.",
        "encoder": {"file": encoder_path.name, "name": classifier["candidate"], "sha256": sha256_file(encoder_path)},
        "crop": {"expand": config.FACE_CROP_EXPAND},
        "output": "P(child) = sigmoid(weights . e + bias), e the L2-normalized embedding",
        "trainedOn": "FairFace (CC BY 4.0, Karkkainen and Joo), ages 0-9 as child, 10 and up as adult",
        "head": head_json,
    }
    report = {
        "encoder": document["encoder"],
        "embeddingDim": len(head.weight),
        "train": counts,
        "l2": l2,
        "testPerCell": child_data.TEST_PER_CELL,
        "testPeople": len(test),
        "accuracy": accuracy(answers),
        "latencyMs": {"faceDetector": latency_ms(detector_path, runs=50), "encoder": latency_ms(encoder_path, runs=50)},
        "headMicroseconds": head_microseconds(head),
        "headBytes": {"float32": 4 * (len(head.weight) + 1), "json": len(json.dumps(head_json).encode())},
    }
    (args.out / "child-head.json").write_text(json.dumps(document, indent=1) + "\n")
    (args.out / "child-answers.json").write_text(json.dumps(answers) + "\n")
    (args.out / "child.json").write_text(json.dumps(report, indent=1) + "\n")
    lines = child.section(answers, report, config.CHILD_THRESHOLDS)
    (args.out / "child.md").write_text("\n".join(lines).strip("\n") + "\n")
    print("\n".join(lines))


if __name__ == "__main__":
    main()
