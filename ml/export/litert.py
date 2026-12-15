"""LiteRT conversion and timing helpers. Needs the `export` extra."""

from __future__ import annotations

import statistics
import time
from pathlib import Path
from typing import TYPE_CHECKING

import numpy as np

from ghadd_ml.shield import tflite_runner

if TYPE_CHECKING:
    import torch


def convert(module: torch.nn.Module, sample: torch.Tensor, path: Path, precision: str) -> Path:
    """Converts a PyTorch module to .tflite. precision: "fp32" or "w8a32" (int8 weights, float activations)."""
    import litert_torch

    path.parent.mkdir(parents=True, exist_ok=True)
    edge = litert_torch.convert(module.eval(), (sample,))
    if precision == "fp32":
        edge.export(str(path))
        return path
    if precision != "w8a32":
        raise ValueError(f"unsupported classifier precision {precision!r}")
    from litert_quantizer import quantizer, recipe

    qt = quantizer.Quantizer(edge.model_content())
    qt.load_quantization_recipe(recipe.dynamic_wi8_afp32())
    qt.quantize().export_model(str(path), overwrite=True)
    return path


def tensor_details(path: Path) -> tuple[dict, dict]:
    from ai_edge_litert.interpreter import Interpreter

    interpreter = Interpreter(model_path=str(path))
    return interpreter.get_input_details()[0], interpreter.get_output_details()[0]


def latency_ms(path: Path, threads: int = 4, runs: int = 30) -> float:
    """Median CPU (XNNPACK) latency on random input. Measured on a CI runner, so compare, don't quote."""
    detail, _ = tensor_details(path)
    run = tflite_runner(path, threads)
    tensor = np.random.default_rng(0).random(detail["shape"], dtype=np.float32)
    for _ in range(3):
        run(tensor)
    times = []
    for _ in range(runs):
        start = time.perf_counter()
        run(tensor)
        times.append((time.perf_counter() - start) * 1000)
    return statistics.median(times)
