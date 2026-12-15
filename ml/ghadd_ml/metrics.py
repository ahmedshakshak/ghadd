"""Detection and classification metrics."""

from __future__ import annotations

from collections.abc import Sequence
from dataclasses import dataclass

import numpy as np

from ghadd_ml.boxes import as_boxes, iou


@dataclass(frozen=True)
class Detections:
    boxes: np.ndarray
    scores: np.ndarray


def _match(preds: Sequence[Detections], truths: Sequence[np.ndarray], iou_threshold: float):
    """Greedy COCO-style matching.

    Returns scores and true-positive flags of all predictions (best first), and found flags per truth box.
    """
    entries = [(float(s), i, j) for i, det in enumerate(preds) for j, s in enumerate(np.asarray(det.scores))]
    entries.sort(key=lambda e: -e[0])
    used = [np.zeros(len(as_boxes(t)), dtype=bool) for t in truths]
    overlaps = [iou(as_boxes(det.boxes), as_boxes(t)) for det, t in zip(preds, truths, strict=True)]
    scores = np.empty(len(entries))
    hits = np.zeros(len(entries), dtype=bool)
    for k, (score, i, j) in enumerate(entries):
        scores[k] = score
        row = overlaps[i][j] if overlaps[i].size else np.empty(0)
        candidates = np.where(~used[i] & (row >= iou_threshold))[0]
        if candidates.size:
            best = candidates[np.argmax(row[candidates])]
            used[i][best] = True
            hits[k] = True
    return scores, hits, used


def average_precision(preds: Sequence[Detections], truths: Sequence[np.ndarray], iou_threshold: float = 0.5) -> float:
    """101-point interpolated AP, as in the COCO evaluation."""
    total = sum(len(as_boxes(t)) for t in truths)
    if total == 0:
        return float("nan")
    _, hits, _ = _match(preds, truths, iou_threshold)
    if hits.size == 0:
        return 0.0
    tp = np.cumsum(hits)
    fp = np.cumsum(~hits)
    recall = tp / total
    precision = tp / np.maximum(tp + fp, 1)
    envelope = np.maximum.accumulate(precision[::-1])[::-1]
    points = np.linspace(0, 1, 101)
    index = np.searchsorted(recall, points, side="left")
    sampled = np.where(index < len(envelope), envelope[np.minimum(index, len(envelope) - 1)], 0.0)
    return float(sampled.mean())


def average_precision_range(preds: Sequence[Detections], truths: Sequence[np.ndarray]) -> float:
    """Mean AP over IoU thresholds 0.50:0.05:0.95."""
    return float(np.mean([average_precision(preds, truths, t) for t in np.linspace(0.5, 0.95, 10)]))


def precision_recall_at(
    preds: Sequence[Detections], truths: Sequence[np.ndarray], score_threshold: float, iou_threshold: float = 0.5
) -> tuple[float, float]:
    total = sum(len(as_boxes(t)) for t in truths)
    _, hits, _ = _match(_above(preds, score_threshold), truths, iou_threshold)
    precision = float(hits.mean()) if hits.size else 1.0
    recall = float(hits.sum() / total) if total else float("nan")
    return precision, recall


def found_truths(
    preds: Sequence[Detections], truths: Sequence[np.ndarray], score_threshold: float, iou_threshold: float = 0.5
) -> list[np.ndarray]:
    """For each image, which truth boxes a prediction at or above the score threshold found."""
    return _match(_above(preds, score_threshold), truths, iou_threshold)[2]


def _above(preds: Sequence[Detections], score_threshold: float) -> list[Detections]:
    return [
        Detections(as_boxes(d.boxes)[d.scores >= score_threshold], d.scores[d.scores >= score_threshold]) for d in preds
    ]


def accuracy(probability: np.ndarray, labels: np.ndarray, threshold: float = 0.5) -> float:
    labels = np.asarray(labels, dtype=bool)
    return float(np.mean((np.asarray(probability) >= threshold) == labels)) if labels.size else float("nan")


def balanced_accuracy(probability: np.ndarray, labels: np.ndarray, threshold: float = 0.5) -> float:
    labels = np.asarray(labels, dtype=bool)
    predicted = np.asarray(probability) >= threshold
    rates = [np.mean(predicted[labels == value] == value) for value in (True, False) if np.any(labels == value)]
    return float(np.mean(rates)) if rates else float("nan")
