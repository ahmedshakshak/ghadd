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


def convert(
    module: torch.nn.Module, sample: torch.Tensor, path: Path, precision: str, channels_last: bool = False
) -> Path:
    """Converts a PyTorch module that takes NCHW input to .tflite, with NHWC input if `channels_last`.

    precision: "fp32", "fp16" (float16 weights, float32 math on CPU) or "w8a32" (int8 weights, float activations).
    """
    import litert_torch

    path.parent.mkdir(parents=True, exist_ok=True)
    if channels_last:
        module, sample = litert_torch.to_channel_last_io(module.eval(), args=[0]), sample.permute(0, 2, 3, 1)
    edge = litert_torch.convert(module.eval(), (sample,))
    if precision == "fp32":
        edge.export(str(path))
    elif precision == "fp16":
        _float16(edge.model_content(), path)
    elif precision == "w8a32":
        _dynamic_int8(edge.model_content(), path)
    else:
        raise ValueError(f"unsupported precision {precision!r}")
    return path


def float16(source: Path, target: Path) -> Path:
    """Stores the weights of a float32 .tflite as float16. Inputs and outputs stay float32."""
    target.parent.mkdir(parents=True, exist_ok=True)
    return _float16(source.read_bytes(), target)


def _dynamic_int8(content: bytes, target: Path) -> Path:
    """int8 weights, float activations. Only layers with weights: the stock recipe also quantizes BATCH_MATMUL,
    which breaks when its constant input is on the left (attention pooling probes in PE-Core)."""
    from litert_quantizer import qtyping, quantizer

    qt = quantizer.Quantizer(content)
    for op in (qtyping.TFLOperationName.FULLY_CONNECTED, qtyping.TFLOperationName.CONV_2D):
        qt.add_dynamic_config(".*", op, num_bits=8)
    qt.quantize().export_model(str(target), overwrite=True)
    return target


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


def static_int8(content: bytes, target: Path, samples: list[np.ndarray], range_method: str = "min_max") -> Path:
    """int8 weights and activations (w8a8). `samples` calibrate the activation ranges. Input and output stay
    float: the quantizer adds QUANTIZE and DEQUANTIZE at the graph edges."""
    from ai_edge_litert.interpreter import Interpreter
    from litert_quantizer import quantizer, recipe

    interpreter = Interpreter(model_content=bytes(content))
    signatures = interpreter.get_signature_list()
    if signatures:
        key = next(iter(signatures))
        name = signatures[key]["inputs"][0]
    else:
        key, name = "serving_default", interpreter.get_input_details()[0]["name"]
    params = None if range_method == "min_max" else {"range_method": range_method}
    qt = quantizer.Quantizer(bytes(content))
    qt.load_quantization_recipe(recipe.static_wi8_ai8(activation_algorithm_params=params))
    calibration = qt.calibrate({key: [{name: sample} for sample in samples]})
    target.parent.mkdir(parents=True, exist_ok=True)
    qt.quantize(calibration).export_model(str(target), overwrite=True)
    return target


def io_runner(path: Path, threads: int = 4):
    """Like ghadd_ml.shield.tflite_runner, but also takes models with a quantized input or output."""
    from ai_edge_litert.interpreter import Interpreter

    interpreter = Interpreter(model_path=str(path), num_threads=threads)
    interpreter.allocate_tensors()
    source = interpreter.get_input_details()[0]
    output = interpreter.get_output_details()[0]
    in_type, out_type = np.dtype(source["dtype"]), np.dtype(output["dtype"])
    in_scale, in_zero = source["quantization"]
    out_scale, out_zero = output["quantization"]

    def run(tensor: np.ndarray) -> np.ndarray:
        if in_type != np.float32:
            limits = np.iinfo(in_type)
            tensor = np.clip(np.round(tensor / in_scale) + in_zero, limits.min, limits.max).astype(in_type)
        interpreter.set_tensor(source["index"], tensor)
        interpreter.invoke()
        value = np.array(interpreter.get_tensor(output["index"]))
        return value if out_type == np.float32 else (value.astype(np.float32) - out_zero) * out_scale

    return run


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
