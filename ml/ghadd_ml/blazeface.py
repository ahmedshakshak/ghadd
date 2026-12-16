"""Decodes raw BlazeFace output (MediaPipe's SSD face detector), as docs/architecture/model-format.md describes.

The model has two outputs: `boxes` (1, anchors, 4 + 2 * keypoints) and `scores` (1, anchors, 1). Box rows are
cx, cy, w, h in input pixels, with cx and cy relative to the anchor center. Scores are logits.
"""

from __future__ import annotations

import math
from collections.abc import Mapping, Sequence

import numpy as np

from ghadd_ml.boxes import cxcywh_to_xyxy, nms

SCORE_CLIP = 100.0


def anchor_centers(input_size: int, groups: Sequence[Mapping[str, int]], offset: float) -> np.ndarray:
    """Anchor centers (cx, cy) in input pixels, in output order: per group, rows top to bottom, then columns,
    then `perCell` anchors per cell. A group's grid has ceil(input_size / stride) cells per side."""
    centers = []
    for group in groups:
        cells = math.ceil(input_size / group["stride"])
        for y in range(cells):
            for x in range(cells):
                center = ((x + offset) / cells * input_size, (y + offset) / cells * input_size)
                centers.extend([center] * group["perCell"])
    return np.asarray(centers, dtype=np.float64).reshape(-1, 2)


def sigmoid(x: np.ndarray) -> np.ndarray:
    x = np.clip(np.asarray(x, dtype=np.float64), -SCORE_CLIP, SCORE_CLIP)
    return 1.0 / (1.0 + np.exp(-x))


def decode_faces(
    boxes: np.ndarray,
    scores: np.ndarray,
    anchors: np.ndarray,
    *,
    score_threshold: float,
    iou_threshold: float,
) -> tuple[np.ndarray, np.ndarray]:
    """Returns face boxes (x1, y1, x2, y2 in model-input pixels) and scores (0 to 1), best first."""
    boxes = np.asarray(boxes, dtype=np.float64).reshape(-1, np.asarray(boxes).shape[-1])
    scores = sigmoid(np.asarray(scores).reshape(-1))
    if boxes.shape[0] != len(anchors) or scores.shape[0] != len(anchors) or boxes.shape[1] < 4:
        raise ValueError(f"BlazeFace output {boxes.shape} / {scores.shape} does not fit {len(anchors)} anchors")
    keep = scores >= score_threshold
    raw = boxes[keep, :4].copy()
    raw[:, :2] += anchors[keep]
    found = cxcywh_to_xyxy(raw)
    valid = (found[:, 2] > found[:, 0]) & (found[:, 3] > found[:, 1])
    found, kept_scores = found[valid], scores[keep][valid]
    order = nms(found, kept_scores, iou_threshold)
    return found[order], kept_scores[order]
