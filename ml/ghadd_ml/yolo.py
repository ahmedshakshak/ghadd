"""Decodes raw YOLO detector output as described in docs/architecture/model-format.md."""

from __future__ import annotations

import numpy as np

from ghadd_ml.boxes import cxcywh_to_xyxy, nms


def decode_people(
    output: np.ndarray,
    *,
    person_class: int,
    score_threshold: float,
    iou_threshold: float,
    input_size: int,
    coordinates: str,
) -> tuple[np.ndarray, np.ndarray]:
    """Returns person boxes (x1, y1, x2, y2 in model-input pixels) and scores, best first.

    `output` has shape (1, 4 + classes, anchors): rows 0-3 are cx, cy, w, h; row 4 + c is the score of class c.
    """
    if output.ndim != 3 or output.shape[0] != 1 or output.shape[1] <= 4 + person_class:
        raise ValueError(f"unexpected YOLO output shape {output.shape}")
    rows = output[0].astype(np.float64)
    scores = rows[4 + person_class]
    keep = scores >= score_threshold
    boxes = cxcywh_to_xyxy(rows[:4, keep].T)
    scores = scores[keep]
    if coordinates == "normalized":
        boxes = boxes * input_size
    elif coordinates != "pixels":
        raise ValueError(f"unknown coordinates {coordinates!r}")
    order = nms(boxes, scores, iou_threshold)
    return boxes[order], scores[order]
