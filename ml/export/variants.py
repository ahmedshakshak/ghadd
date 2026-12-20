"""Exports one classifier speed variant and measures it.

    python -m export.variants --variant gpu-fp16 --data data --faces data-faces --out build/variants

The variants are benchmark files: models.json never names them. The one exception is config.SHIP_GPU_VARIANT,
which export.package ships as the GPU pair (decision 0056, export/gpu_pair.py).

Writes <out>/<variant>/:
- encoder-<variant>.tflite: the 39M image encoder, rebuilt (export/clip_rewrite.py) and exported as the variant
  says (config.SPEED_VARIANTS). NHWC float32 input, embedding output.
- embeddings.npz: the file's embeddings of the test sets, in crop order: `body` (Open Images test crops), `face`
  and `face_small` (FairFace validation faces, as cut and shrunk to a quarter).
- logits.npz: the heads' logits on the test sets, and on the train crops from heads that did not train on them.
- variant.json: settings, the variant's own body and face heads, checks, run times, and `error` if a step failed.

The heads train as the shipped heads do (export.classifier and export.face_gender with --ship-only): on the file's
own embeddings of the same train crops. With --default-classifier and --default-face they also take the shipped
heads' L2 strength, as the GPU pair does. export.variants_report compares all of it with gender.tflite.
Needs the `export` extra.
"""

from __future__ import annotations

import argparse
import contextlib
import json
import time
import traceback
from collections.abc import Iterator
from pathlib import Path

import numpy as np
import torch
from ai_edge_litert.interpreter import Interpreter

from export import backbones, clip_rewrite, config
from export.classifier import batched, embed, head_json, tensors, torch_runner
from export.datasets import load_crops
from export.face_gender import person_faces
from export.gpu_pair import HEAD_OF_SET, LOGITS, HeadAnswers, crop_ids, save_logits
from export.litert import convert, io_runner, static_int8
from ghadd_ml.contract import sha256_file
from ghadd_ml.faces import FaceDetector
from ghadd_ml.gender import head_logits, l2_normalize
from ghadd_ml.linear import LinearHead, fit, fit_with_validation, out_of_fold_logits
from ghadd_ml.shield import tflite_outputs_runner

CHECK_CROPS = 16  # per set, for the graph and file checks
HALF_BATCH = 16


def cosine(a: np.ndarray, b: np.ndarray) -> dict[str, float]:
    similarity = np.sum(l2_normalize(a) * l2_normalize(b), axis=1)
    return {"min": float(np.min(similarity)), "mean": float(np.mean(similarity)), "crops": len(similarity)}


def labels(entries: list[dict]) -> np.ndarray:
    return np.array([e["gender"] == "female" for e in entries])


def shipped_l2(report: Path | None) -> float | None:
    """The L2 strength of the shipped head, from its job's classifier.json or face.json."""
    return None if report is None else float(json.loads(report.read_text())["linearL2"])


def train_head(features: np.ndarray, women: np.ndarray, l2: float | None) -> tuple[LinearHead, float]:
    """A head and its L2 strength. Without `l2` the strength is chosen as for the shipped heads."""
    return fit_with_validation(features, women) if l2 is None else (fit(features, women, l2), l2)


class Steps:
    """Seconds per step, into the report."""

    def __init__(self, report: dict):
        self.seconds: dict[str, float] = report.setdefault("seconds", {})

    @contextlib.contextmanager
    def step(self, name: str) -> Iterator[None]:
        start = time.perf_counter()
        print(f"== {name}", flush=True)
        yield
        self.seconds[name] = round(time.perf_counter() - start, 1)


def run(args: argparse.Namespace, variant: config.SpeedVariant, out: Path, report: dict) -> None:
    torch.set_grad_enabled(False)
    steps = Steps(report)
    with steps.step("load"):
        backbone = backbones.load(config.CANDIDATES[config.SHIP_CLASSIFIER])
        module = clip_rewrite.build(backbone.image, variant.input_size, variant.plain)
    normalize = {"mean": [float(m) for m in backbone.mean], "std": [float(s) for s in backbone.std]}
    spec = {
        "inputSize": variant.input_size,
        "layout": config.LAYOUT,
        "resize": {"mode": "letterbox", "padColor": list(config.PAD_COLOR)},
        "normalize": normalize,
    }
    full_size = {**spec, "inputSize": backbone.input_size}
    report["spec"] = spec
    report["activation"] = module.activation_name
    body_dir, face_dir = args.data / "openimages", args.faces / "fairface"
    body_train, body_test = load_crops(body_dir / "train"), load_crops(body_dir / "test")
    face_train, face_test = load_crops(face_dir / "train"), load_crops(face_dir / "test")
    face_small = load_crops(face_dir / "test-small")
    checks: dict = report.setdefault("checks", {})

    # The rebuilt graph at the model's own size must give Hugging Face's embedding (float32, PyTorch).
    check_sets = [(body_dir / "test", body_test[:CHECK_CROPS]), (face_dir / "test", face_test[:CHECK_CROPS])]
    with steps.step("graph check"):
        same_size = clip_rewrite.build(backbone.image, backbone.input_size, variant.plain)
        reference = np.concatenate(
            [embed(torch_runner(backbone.image), batched(tensors(d, e, full_size, "NCHW"), 32)) for d, e in check_sets]
        )
        rebuilt = np.concatenate(
            [embed(torch_runner(same_size), batched(tensors(d, e, full_size, "NCHW"), 32)) for d, e in check_sets]
        )
        checks["rebuiltVsHuggingFace"] = cosine(reference, rebuilt)
        mine = np.concatenate(
            [embed(torch_runner(module), batched(tensors(d, e, spec, "NCHW"), 32)) for d, e in check_sets]
        )
        print(json.dumps(checks), flush=True)

    path = out / f"encoder-{args.variant}.tflite"
    sample = torch.zeros(1, 3, variant.input_size, variant.input_size)
    with steps.step("export"):
        if variant.precision == "int8":
            float_path = out / "float.tflite"
            convert(module, sample, float_path, "fp32", channels_last=True)
            count = config.SPEED_CALIBRATION_CROPS
            calibration = [
                *tensors(body_dir / "train", body_train[:count], spec),
                *tensors(face_dir / "train", face_train[:count], spec),
            ]
            static_int8(float_path.read_bytes(), path, calibration, variant.range_method)
            float_path.unlink()
            report["calibrationCrops"] = len(calibration)
        else:
            convert(module, sample, path, variant.precision, channels_last=True)
    report.update(file=path.name, size=path.stat().st_size, sha256=sha256_file(path), io=io_details(path))
    lite = io_runner(path)
    checks["fileVsRebuilt"] = cosine(mine, np.concatenate([embed(lite, tensors(d, e, spec)) for d, e in check_sets]))
    print(json.dumps(checks), flush=True)

    with steps.step("heads"):
        body_embeddings = embed(lite, tensors(body_dir / "train", body_train, spec))
        given = {
            "body": shipped_l2(args.default_classifier and args.default_classifier / "classifier.json"),
            "face": shipped_l2(args.default_face and args.default_face / "face.json"),
        }
        body_head, body_l2 = train_head(l2_normalize(body_embeddings), labels(body_train), given["body"])
        face_embeddings = embed(lite, tensors(face_dir / "train", face_train, spec))
        face_labels = labels(face_train)
        detector = FaceDetector(
            config.face_detector_fragment(config.SHIP_FACE_DETECTOR),
            tflite_outputs_runner(args.faces / "models" / f"{config.SHIP_FACE_DETECTOR}.tflite"),
        )
        person: list[dict] = []
        if config.FACE_TRAIN_FROM_PERSON_CROPS:
            found, person = person_faces(body_dir / "train", detector, spec, config.LAYOUT)
            if found:
                face_embeddings = np.concatenate([face_embeddings, embed(lite, iter(found))])
                face_labels = np.concatenate([face_labels, labels(person)])
        face_head, face_l2 = train_head(l2_normalize(face_embeddings), face_labels, given["face"])
        body_held_out = out_of_fold_logits(l2_normalize(body_embeddings), labels(body_train), body_l2)
        face_held_out = out_of_fold_logits(l2_normalize(face_embeddings), face_labels, face_l2)
        face_ids = [*crop_ids("fairface", face_train), *crop_ids("openimages", person)]
        logits = {
            "body_validation": HeadAnswers(body_held_out, labels(body_train), crop_ids("openimages", body_train)),
            "face_validation": HeadAnswers(face_held_out, face_labels, face_ids),
        }
    report["heads"] = {"body": head_json(body_head), "face": head_json(face_head)}
    report["l2"] = {"body": body_l2, "face": face_l2}
    report["l2FromShippedHeads"] = {head: l2 is not None for head, l2 in given.items()}
    report["train"] = {"body": len(body_train), "faceFairFace": len(face_train), "facePersonCrops": len(person)}

    with steps.step("test embeddings"):
        test = {
            "body": embed(lite, tensors(body_dir / "test", body_test, spec)),
            "face": embed(lite, tensors(face_dir / "test", face_test, spec)),
            "face_small": embed(lite, tensors(face_dir / "test-small", face_small, spec)),
        }
        np.savez_compressed(out / "embeddings.npz", **{k: v.astype(np.float32) for k, v in test.items()})
        crops = {"body": body_test, "face": face_test, "face_small": face_small}
        for name, entries in crops.items():
            source = "openimages" if name == "body" else "fairface"
            head = report["heads"][HEAD_OF_SET[name]]
            logits[name] = HeadAnswers(head_logits(test[name], head), labels(entries), crop_ids(source, entries))
        save_logits(out / LOGITS, **logits)
    report["test"] = {name: len(values) for name, values in test.items()}

    if variant.plain:
        count = config.SPEED_HALF_CHECK_CROPS
        sets = [(body_dir / "test", body_test[:count], body_head), (face_dir / "test", face_test[:count], face_head)]
        with steps.step("float16 check"):
            checks["half"] = half_check(module, spec, sets)
        print(json.dumps(checks["half"]), flush=True)


def io_details(path: Path) -> dict:
    """Types and shapes of a file's input and output tensors."""
    interpreter = Interpreter(model_path=str(path))
    source, output = interpreter.get_input_details()[0], interpreter.get_output_details()[0]
    return {
        "input": str(np.dtype(source["dtype"])),
        "inputQuantization": [float(source["quantization"][0]), int(source["quantization"][1])],
        "inputShape": [int(v) for v in source["shape"]],
        "output": str(np.dtype(output["dtype"])),
        "outputShape": [int(v) for v in output["shape"]],
    }


def half_check(module: clip_rewrite.Encoder, spec: dict, sets: list) -> dict:
    """The plain graph with float16 math (a GPU's default) against float32, with the variant's heads.

    sets: (folder, crop entries, LinearHead) per test set."""
    result: dict = {"crops": sum(len(entries) for _, entries, _ in sets)}
    try:
        parts = []
        for directory, entries, head in sets:
            batches = list(batched(tensors(directory, entries, spec, "NCHW"), HALF_BATCH))
            full, half = clip_rewrite.half_outputs(module, batches)
            finite = np.all(np.isfinite(half), axis=1)
            p_full = head.probability(l2_normalize(full))
            p_half = np.where(finite, head.probability(l2_normalize(np.nan_to_num(half))), np.nan)
            parts.append((p_full, p_half, finite))
        p_full = np.concatenate([p[0] for p in parts])
        p_half = np.concatenate([p[1] for p in parts])
        finite = np.concatenate([p[2] for p in parts])
        result.update(
            nonFinite=int(np.sum(~finite)),
            sameLabel=float(np.mean((p_full >= 0.5) == (p_half >= 0.5))),
            maxDiff=float(np.nanmax(np.abs(p_full - p_half))) if finite.any() else float("nan"),
        )
    except Exception as error:
        result["error"] = f"{type(error).__name__}: {str(error)[:300]}"
    return result


def main() -> None:
    parser = argparse.ArgumentParser()
    parser.add_argument("--variant", required=True, choices=list(config.SPEED_VARIANTS))
    parser.add_argument("--data", type=Path, default=Path("data"))
    parser.add_argument("--faces", type=Path, default=Path("data-faces"))
    parser.add_argument("--out", type=Path, default=Path("build/variants"))
    parser.add_argument("--default-classifier", type=Path, help="classifier job folder: use its body head's L2")
    parser.add_argument("--default-face", type=Path, help="face job folder: use its face head's L2")
    args = parser.parse_args()

    variant = config.SPEED_VARIANTS[args.variant]
    out = args.out / args.variant
    out.mkdir(parents=True, exist_ok=True)
    report: dict = {
        "variant": args.variant,
        "inputSize": variant.input_size,
        "precision": variant.precision,
        "plain": variant.plain,
        "target": variant.target,
        "rangeMethod": variant.range_method if variant.precision == "int8" else None,
        "note": variant.note,
        "encoder": config.SHIP_CLASSIFIER,
    }
    try:
        run(args, variant, out, report)
    except Exception as error:
        traceback.print_exc()
        report["error"] = f"{type(error).__name__}: {str(error)[:400]}"
    (out / "variant.json").write_text(json.dumps(report, indent=1) + "\n")
    print(json.dumps({k: v for k, v in report.items() if k != "heads"}, indent=1))
    if "error" in report:
        raise SystemExit(f"{args.variant}: {report['error']}")


if __name__ == "__main__":
    main()
