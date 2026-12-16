"""Checks our BlazeFace decoding (ghadd_ml/blazeface.py) against MediaPipe's own face detector task.

    python -m export.face_parity --data data-faces --json build/face-parity.json

Needs the `mediapipe` package. Both run the same .tflite file on the same images. MediaPipe blends overlapping
boxes (weighted NMS), so its box differs a little from ours; a wrong anchor layout would put boxes far apart.
"""

from __future__ import annotations

import argparse
import json
import statistics
from pathlib import Path

import numpy as np
from PIL import Image

from export import config
from export.face_data import detectors
from ghadd_ml.boxes import iou

MIN_MEDIAN_IOU = 0.7


def mediapipe_best(path: Path, image: Image.Image) -> tuple[np.ndarray, float] | None:
    import mediapipe as mp
    from mediapipe.tasks import python as tasks
    from mediapipe.tasks.python import vision

    options = vision.FaceDetectorOptions(
        base_options=tasks.BaseOptions(model_asset_path=str(path)),
        min_detection_confidence=config.FACE_SCORE_THRESHOLD,
    )
    with vision.FaceDetector.create_from_options(options) as detector:
        result = detector.detect(mp.Image(image_format=mp.ImageFormat.SRGB, data=np.asarray(image)))
    if not result.detections:
        return None
    best = max(result.detections, key=lambda d: d.categories[0].score)
    b = best.bounding_box
    box = np.array([b.origin_x, b.origin_y, b.origin_x + b.width, b.origin_y + b.height], dtype=np.float64)
    return box, float(best.categories[0].score)


def main() -> None:
    parser = argparse.ArgumentParser()
    parser.add_argument("--data", type=Path, default=Path("data-faces"))
    parser.add_argument("--json", type=Path)
    args = parser.parse_args()
    paths = {name: args.data / "models" / f"{name}.tflite" for name in config.FACE_DETECTORS}
    ours = detectors(paths)
    report = {}
    for name, detector in ours.items():
        overlaps, score_gaps, agree, images = [], [], 0, 0
        for file in sorted((args.data / "parity").glob("*.jpg")):
            with Image.open(file) as opened:
                image = opened.convert("RGB")
            mine = detector.best(image, [0, 0, image.width, image.height])
            theirs = mediapipe_best(paths[name], image)
            images += 1
            agree += (mine is None) == (theirs is None)
            if mine and theirs:
                overlaps.append(float(iou(mine[0], theirs[0])[0, 0]))
                score_gaps.append(abs(mine[1] - theirs[1]))
        report[name] = {
            "images": images,
            "sameFound": agree,
            "medianIou": statistics.median(overlaps) if overlaps else float("nan"),
            "minIou": min(overlaps) if overlaps else float("nan"),
            "maxScoreGap": max(score_gaps) if score_gaps else float("nan"),
        }
    print(json.dumps(report, indent=1))
    if args.json:
        args.json.parent.mkdir(parents=True, exist_ok=True)
        args.json.write_text(json.dumps(report, indent=1) + "\n")
    bad = [n for n, r in report.items() if not r["medianIou"] >= MIN_MEDIAN_IOU]
    if bad:
        raise SystemExit(f"face boxes differ from MediaPipe's: {bad}")


if __name__ == "__main__":
    main()
