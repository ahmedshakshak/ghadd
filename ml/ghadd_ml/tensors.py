"""Turns a square RGB image into a model input tensor, as the contract describes."""

from __future__ import annotations

from collections.abc import Sequence

import numpy as np
from PIL import Image


def to_input(image: Image.Image, mean: Sequence[float], std: Sequence[float], layout: str) -> np.ndarray:
    """value = (pixel / 255 - mean[c]) / std[c], batch of one, float32."""
    pixels = np.asarray(image.convert("RGB"), dtype=np.float32) / 255.0
    pixels = (pixels - np.asarray(mean, dtype=np.float32)) / np.asarray(std, dtype=np.float32)
    if layout == "NCHW":
        pixels = pixels.transpose(2, 0, 1)
    elif layout != "NHWC":
        raise ValueError(f"unknown layout {layout!r}")
    return np.ascontiguousarray(pixels[None, ...], dtype=np.float32)


def input_shape(size: int, layout: str) -> list[int]:
    return [1, 3, size, size] if layout == "NCHW" else [1, size, size, 3]
