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
    """Converts a PyTorch module to .tflite.

    precision: "fp32", "fp16" (float16 weights, float32 math on CPU) or "w8a32" (int8 weights, float activations).
    """
    import litert_torch

    path.parent.mkdir(parents=True, exist_ok=True)
    edge = litert_torch.convert(module.eval(), (sample,))
    if precision == "fp32":
        edge.export(str(path))
    elif precision == "fp16":
        _float16(edge.model_content(), path)
    elif precision == "w8a32":
        from litert_quantizer import quantizer, recipe

        qt = quantizer.Quantizer(edge.model_content())
        qt.load_quantization_recipe(recipe.dynamic_wi8_afp32())
        qt.quantize().export_model(str(path), overwrite=True)
    else:
        raise ValueError(f"unsupported precision {precision!r}")
    return path


def float16(source: Path, target: Path) -> Path:
    """Stores the weights of a float32 .tflite as float16. Inputs and outputs stay float32."""
    target.parent.mkdir(parents=True, exist_ok=True)
    return _float16(source.read_bytes(), target)


def _float16(content: bytes, target: Path) -> Path:
    from litert_quantizer import qtyping, quantizer, recipe

    qt = quantizer.Quantizer(content)
    for op in (
        qtyping.TFLOperationName.FULLY_CONNECTED,
        qtyping.TFLOperationName.CONV_2D,
        qtyping.TFLOperationName.DEPTHWISE_CONV_2D,
    ):
        qt.add_weight_only_config(".*", op, num_bits=16, algorithm_key=recipe.AlgorithmName.FLOAT_CASTING)
    qt.quantize().export_model(str(target), overwrite=True)
    return target


def tensor_details(path: Path) -> tuple[dict, dict]:
    from ai_edge_litert.interpreter import Interpreter

    interpreter = Interpreter(model_path=str(path))
    return interpreter.get_input_details()[0], interpreter.get_output_details()[0]


def latency_ms(path: Path, threads: int = 4, runs: int = 30) -> float:
    """Median CPU (XNNPACK) latency on random input. Measured on a CI runner, so compare, don't quote."""
    detail, _ = tensor_details(path)
    run = tflite_runner(path, threads)
    tensor = np.random.default_rng(0).random(tuple(int(v) for v in detail["shape"]), dtype=np.float32)
    for _ in range(3):
        run(tensor)
    times = []
    for _ in range(runs):
        start = time.perf_counter()
        run(tensor)
        times.append((time.perf_counter() - start) * 1000)
    return statistics.median(times)
