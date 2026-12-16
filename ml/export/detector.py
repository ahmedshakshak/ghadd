"""Exports YOLO11n to LiteRT at each size and precision, measures each on COCO persons, keeps the chosen one.

    python -m export.detector --data data --out build/detector

Writes <out>/detector.tflite, detector.json (report plus the models.json fragment) and variants/*.tflite.
Needs the `export` extra.
"""

from __future__ import annotations

import argparse
import contextlib
import json
import shutil
from collections.abc import Iterator
from pathlib import Path

import numpy as np
from PIL import Image

from export import config
from export.datasets import fetch
from export.litert import float16, latency_ms, tensor_details
from ghadd_ml.boxes import area, letterbox
from ghadd_ml.contract import sha256_file
from ghadd_ml.metrics import Detections, average_precision, average_precision_range, found_truths, precision_recall_at
from ghadd_ml.shield import tflite_runner
from ghadd_ml.tensors import to_input
from ghadd_ml.yolo import decode_people

QUANTIZE = {"fp32": None, "w8a32": "w8a32", "int8": 8}  # Ultralytics `quantize` values
EVAL_SCORE_FLOOR = 0.001
SIZE_BUCKETS = {"small": (0, 32**2), "medium": (32**2, 96**2), "large": (96**2, float("inf"))}


def calibration_yaml(calib_dir: Path) -> Path:
    names = json.loads((calib_dir / "names.json").read_text())
    lines = [f"path: {calib_dir.resolve()}", "train: images", "val: images", "names:"]
    lines += [f"  {i}: {json.dumps(name)}" for i, name in enumerate(names)]
    path = calib_dir / "calib.yaml"
    path.write_text("\n".join(lines) + "\n")
    return path


@contextlib.contextmanager
def channels_last_input() -> Iterator[None]:
    """Makes Ultralytics' LiteRT export take NHWC input, which it has no option for.

    Wraps the model at conversion time with litert_torch.to_channel_last_io, and transposes the int8
    calibration images to match. Accuracy is measured afterwards on the exported file.
    """
    import litert_torch
    from litert_quantizer import quantizer

    original_convert, original_calibrate = litert_torch.convert, quantizer.Quantizer.calibrate

    def convert(module, sample_args, *args, **kwargs):
        (sample,) = sample_args
        wrapped = litert_torch.to_channel_last_io(module, args=[0])
        return original_convert(wrapped, (sample.permute(0, 2, 3, 1),), *args, **kwargs)

    def nhwc(value):
        return np.transpose(value, (0, 2, 3, 1)) if getattr(value, "ndim", 0) == 4 and value.shape[1] == 3 else value

    def calibrate(self, data, *args, **kwargs):
        data = {key: [{k: nhwc(v) for k, v in sample.items()} for sample in samples] for key, samples in data.items()}
        return original_calibrate(self, data, *args, **kwargs)

    litert_torch.convert, quantizer.Quantizer.calibrate = convert, calibrate
    try:
        yield
    finally:
        litert_torch.convert, quantizer.Quantizer.calibrate = original_convert, original_calibrate


def export_variant(weights: Path, size: int, precision: str, data_yaml: Path, out: Path) -> Path:
    target = out / f"{config.DETECTOR_NAME}-{size}-{precision}.tflite"
    if precision == "fp16":
        # Ultralytics exports no float16 file, so cast the float32 export's weights.
        return float16(out / f"{config.DETECTOR_NAME}-{size}-fp32.tflite", target)
    from ultralytics import YOLO

    model = YOLO(str(weights))
    if model.names[0] != "person":
        raise ValueError(f"class 0 is {model.names[0]!r}, not person")
    kwargs: dict = {"format": "litert", "imgsz": size, "batch": 1}
    if QUANTIZE[precision] is not None:
        kwargs["quantize"] = QUANTIZE[precision]
    if precision == "int8":
        kwargs["data"] = str(data_yaml)
    with channels_last_input() if config.LAYOUT == "NHWC" else contextlib.nullcontext():
        produced = Path(model.export(**kwargs))
    target.parent.mkdir(parents=True, exist_ok=True)
    shutil.move(produced, target)
    return target


def layout_of(shape: list[int]) -> str:
    return "NCHW" if shape[1] == 3 else "NHWC"


def evaluate(path: Path, size: int, eval_dir: Path) -> dict:
    input_detail, output_detail = tensor_details(path)
    layout = layout_of(list(input_detail["shape"]))
    run = tflite_runner(path)
    entries = json.loads((eval_dir / "people.json").read_text())["images"]
    coordinates = None
    preds, truths = [], []
    for entry in entries:
        with Image.open(eval_dir / "images" / entry["file"]) as image:
            square, box = letterbox(image.convert("RGB"), size, config.PAD_COLOR)
        output = run(to_input(square, (0, 0, 0), (1, 1, 1), layout))
        if coordinates is None:
            # Anchor centers span the whole input: about 1.0 when normalized, about `size` in pixels.
            coordinates = "normalized" if float(np.max(output[0, :2])) <= 2.0 else "pixels"
        found, scores = decode_people(
            output,
            person_class=0,
            score_threshold=EVAL_SCORE_FLOOR,
            iou_threshold=config.IOU_THRESHOLD,
            input_size=size,
            coordinates=coordinates,
        )
        preds.append(Detections(box.to_source(found, entry["width"], entry["height"]), scores))
        truths.append(np.asarray(entry["boxes"], dtype=np.float64).reshape(-1, 4))

    at_threshold = {}
    for threshold in config.REPORT_SCORE_THRESHOLDS:
        precision, recall = precision_recall_at(preds, truths, threshold)
        at_threshold[str(threshold)] = {"precision": precision, "recall": recall}
    flags = np.concatenate(found_truths(preds, truths, config.SCORE_THRESHOLD))
    areas = np.concatenate([area(t) for t in truths])
    by_size = {name: float(flags[(areas >= low) & (areas < high)].mean()) for name, (low, high) in SIZE_BUCKETS.items()}
    return {
        "file": path.name,
        "size": size,
        "bytes": path.stat().st_size,
        "layout": layout,
        "inputShape": [int(v) for v in input_detail["shape"]],
        "inputType": str(np.dtype(input_detail["dtype"])),
        "outputShape": [int(v) for v in output_detail["shape"]],
        "coordinates": coordinates,
        "ap50": average_precision(preds, truths, 0.5),
        "ap50_95": average_precision_range(preds, truths),
        "atThreshold": at_threshold,
        "recallBySize": by_size,
        "persons": len(flags),
        "latencyMs": latency_ms(path),
    }


def main() -> None:
    parser = argparse.ArgumentParser()
    parser.add_argument("--data", type=Path, default=Path("data"))
    parser.add_argument("--out", type=Path, default=Path("build/detector"))
    args = parser.parse_args()

    weights = fetch(config.DETECTOR_WEIGHTS, args.out / "weights" / Path(config.DETECTOR_WEIGHTS).name)
    data_yaml = calibration_yaml(args.data / "coco" / "calib")
    variants = []
    for size in config.DETECTOR_SIZES:
        for precision in config.DETECTOR_PRECISIONS:
            path = export_variant(weights, size, precision, data_yaml, args.out / "variants")
            result = {"precision": precision, **evaluate(path, size, args.data / "coco" / "eval")}
            print(json.dumps(result), flush=True)
            variants.append(result)

    ship = next(
        v
        for v in variants
        if v["size"] == config.SHIP_DETECTOR_SIZE and v["precision"] == config.SHIP_DETECTOR_PRECISION
    )
    if ship["inputType"] != "float32":
        raise ValueError(f"expected float32 input, got {ship['inputType']}")
    shutil.copyfile(args.out / "variants" / ship["file"], args.out / "detector.tflite")
    fragment = {
        "name": config.DETECTOR_NAME,
        "license": config.DETECTOR_LICENSE,
        "source": config.DETECTOR_WEIGHTS,
        "weights": f"{Path(config.DETECTOR_WEIGHTS).name} sha256 {sha256_file(weights)}",
        "precision": ship["precision"],
        "inputSize": ship["size"],
        "inputType": "float32",
        "layout": ship["layout"],
        "resize": {"mode": "letterbox", "padColor": list(config.PAD_COLOR)},
        "normalize": {"mean": [0.0, 0.0, 0.0], "std": [1.0, 1.0, 1.0]},
        "output": {
            "format": "yolo",
            "shape": ship["outputShape"],
            "personClass": 0,
            "boxFormat": "cxcywh",
            "coordinates": ship["coordinates"],
        },
        "scoreThreshold": config.SCORE_THRESHOLD,
        "iouThreshold": config.IOU_THRESHOLD,
    }
    report = {"variants": variants, "ship": ship["file"], "contract": fragment}
    (args.out / "detector.json").write_text(json.dumps(report, indent=1) + "\n")


if __name__ == "__main__":
    main()
