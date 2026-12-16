"""Box geometry shared by export, smoke tests and the evaluation harness.

Boxes are numpy arrays of shape (N, 4) in (x1, y1, x2, y2) pixel order.
"""

from __future__ import annotations

from dataclasses import dataclass

import numpy as np
from PIL import Image


def as_boxes(boxes: np.ndarray | list) -> np.ndarray:
    array = np.asarray(boxes, dtype=np.float64)
    return array.reshape(-1, 4)


def area(boxes: np.ndarray) -> np.ndarray:
    boxes = as_boxes(boxes)
    return np.clip(boxes[:, 2] - boxes[:, 0], 0, None) * np.clip(boxes[:, 3] - boxes[:, 1], 0, None)


def intersection(a: np.ndarray, b: np.ndarray) -> np.ndarray:
    """Pairwise intersection areas, shape (len(a), len(b))."""
    a, b = as_boxes(a), as_boxes(b)
    x1 = np.maximum(a[:, None, 0], b[None, :, 0])
    y1 = np.maximum(a[:, None, 1], b[None, :, 1])
    x2 = np.minimum(a[:, None, 2], b[None, :, 2])
    y2 = np.minimum(a[:, None, 3], b[None, :, 3])
    return np.clip(x2 - x1, 0, None) * np.clip(y2 - y1, 0, None)


def iou(a: np.ndarray, b: np.ndarray) -> np.ndarray:
    """Pairwise intersection over union, shape (len(a), len(b))."""
    inter = intersection(a, b)
    union = area(a)[:, None] + area(b)[None, :] - inter
    return np.divide(inter, union, out=np.zeros_like(inter), where=union > 0)


def coverage(people: np.ndarray, covers: np.ndarray) -> np.ndarray:
    """Share of each person box inside each cover box, shape (len(people), len(covers))."""
    inter = intersection(people, covers)
    person_area = area(people)[:, None]
    return np.divide(inter, person_area, out=np.zeros_like(inter), where=person_area > 0)


def cxcywh_to_xyxy(boxes: np.ndarray) -> np.ndarray:
    boxes = as_boxes(boxes)
    half_w, half_h = boxes[:, 2] / 2, boxes[:, 3] / 2
    return np.stack([boxes[:, 0] - half_w, boxes[:, 1] - half_h, boxes[:, 0] + half_w, boxes[:, 1] + half_h], axis=1)


def nms(boxes: np.ndarray, scores: np.ndarray, iou_threshold: float) -> np.ndarray:
    """Greedy non-maximum suppression. Returns kept indices, highest score first."""
    boxes = as_boxes(boxes)
    order = np.argsort(-np.asarray(scores), kind="stable")
    keep: list[int] = []
    while order.size:
        best = int(order[0])
        keep.append(best)
        if order.size == 1:
            break
        overlaps = iou(boxes[best : best + 1], boxes[order[1:]])[0]
        order = order[1:][overlaps <= iou_threshold]
    return np.asarray(keep, dtype=np.int64)


@dataclass(frozen=True)
class Letterbox:
    """Maps between an image and its square letterboxed copy."""

    size: int
    scale: float
    pad_x: int
    pad_y: int
    width: int
    height: int

    @staticmethod
    def fit(width: int, height: int, size: int) -> Letterbox:
        scale = min(size / width, size / height)
        new_w = max(1, round(width * scale))
        new_h = max(1, round(height * scale))
        return Letterbox(size, scale, (size - new_w) // 2, (size - new_h) // 2, new_w, new_h)

    def apply(self, image: Image.Image, pad_color: tuple[int, int, int]) -> Image.Image:
        canvas = Image.new("RGB", (self.size, self.size), pad_color)
        resized = image.convert("RGB").resize((self.width, self.height), Image.Resampling.BILINEAR)
        canvas.paste(resized, (self.pad_x, self.pad_y))
        return canvas

    def to_source(self, boxes: np.ndarray, source_width: int, source_height: int) -> np.ndarray:
        """Maps boxes in letterboxed pixels back to source pixels, clipped to the source image."""
        boxes = as_boxes(boxes).copy()
        boxes[:, [0, 2]] = (boxes[:, [0, 2]] - self.pad_x) / self.scale
        boxes[:, [1, 3]] = (boxes[:, [1, 3]] - self.pad_y) / self.scale
        boxes[:, [0, 2]] = np.clip(boxes[:, [0, 2]], 0, source_width)
        boxes[:, [1, 3]] = np.clip(boxes[:, [1, 3]], 0, source_height)
        return boxes


def letterbox(image: Image.Image, size: int, pad_color: tuple[int, int, int]) -> tuple[Image.Image, Letterbox]:
    box = Letterbox.fit(image.width, image.height, size)
    return box.apply(image, pad_color), box


def crop_bounds(width: int, height: int, box: np.ndarray | list[float], expand: float = 0.0) -> tuple[int, ...]:
    """Pixel bounds (left, top, right, bottom) of a box grown by `expand` of its width and height on each side,
    clipped to the image. Left and top round down, right and bottom up. At least one pixel wide and high."""
    x1, y1, x2, y2 = (float(v) for v in as_boxes(box)[0])
    dx, dy = (x2 - x1) * expand, (y2 - y1) * expand
    left = int(np.floor(max(0.0, x1 - dx)))
    top = int(np.floor(max(0.0, y1 - dy)))
    right = int(np.ceil(min(float(width), x2 + dx)))
    bottom = int(np.ceil(min(float(height), y2 + dy)))
    return left, top, max(right, left + 1), max(bottom, top + 1)


def crop(image: Image.Image, box: np.ndarray | list[float], expand: float = 0.0) -> Image.Image:
    """Crops a box, grown by `expand` of its width and height on each side, clipped to the image."""
    return image.crop(crop_bounds(image.width, image.height, box, expand))
