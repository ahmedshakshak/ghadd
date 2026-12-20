"""Why a model does or does not run on the GPU: three checks on each .tflite (speed variants, benchmark only).

    python -m export.gpu_check --shipped gender.tflite --detector detector.tflite \
        --face-models data-faces/models --variants build/variants --out build/gpu

- analyzer: LiteRT's model analyzer with the GPU compatibility check (the classic GPU delegate's rules). Falls
  back to TensorFlow's `tf.lite.experimental.Analyzer` where ai-edge-litert is missing (`--analyzer-only`).
- accelerator: LiteRT's own GPU accelerator (WebGPU in the Python package; the app uses OpenCL or OpenGL). Opens
  the model on GPU + CPU and asks whether every op went to the GPU. CI runners have no GPU, so this needs a
  software Vulkan driver (Mesa lavapipe). The face detector runs on phone GPUs, so it probes the check first.
- census: op counts from the flatbuffer, and ops the GPU usually refuses: int8 weights with float activations,
  int8 activations, tensors with more than 4 dimensions, custom ops.

Writes <out>/gpu.json and <out>/<model>-analyzer.txt. Each check runs in its own process with a time limit, so a
crash or a hang in native code costs only that check. This module imports only the standard library and
export.config at the top: the TensorFlow fallback runs it in a separate virtualenv.
"""

from __future__ import annotations

import argparse
import json
import os
import re
import subprocess
import sys
import time
from collections import Counter
from pathlib import Path

from export import config

ANALYZER_SECONDS = 300
ACCELERATOR_SECONDS = 300
ACCELERATOR_BUDGET_SECONDS = 1800  # all accelerator checks together; a software GPU can be very slow
OP_LINE = re.compile(r"^\s*Op#(\d+)\s+([A-Za-z0-9_]+)\(")
WARNING_WORDS = ("warning", "not supported", "unsupported", "incompatib", "issue")
INT_TYPES = ("INT8", "UINT8", "INT16", "INT4")


def parse_analyzer(text: str) -> dict:
    """Ops, GPU warnings per op and the verdict from the analyzer's text dump."""
    ops, current = 0, None
    unsupported: Counter[tuple[str, str]] = Counter()
    warnings: list[str] = []
    for line in text.splitlines():
        match = OP_LINE.match(line)
        if match:
            ops += 1
            current = match.group(2)
            continue
        lower = line.lower()
        if line.lstrip().startswith("T#") or "gpu" not in lower or not any(w in lower for w in WARNING_WORDS):
            continue
        warnings.append(line.strip())
        if current is not None and "subgraph#" not in lower:
            reason = line.split(":", 1)[1].strip() if ":" in line else line.strip()
            unsupported[(current, reason)] += 1
    compatible = "looks compatib" in text.lower() and not unsupported
    if compatible:
        verdict = "compatible"
    elif unsupported or warnings:
        verdict = "not compatible"
    else:
        verdict = "unknown"
    return {
        "ops": ops,
        "verdict": verdict,
        "unsupportedOps": sum(unsupported.values()),
        "unsupported": [
            {"op": op, "reason": reason, "count": count}
            for (op, reason), count in sorted(unsupported.items(), key=lambda item: (-item[1], item[0]))
        ],
        "summary": [w for w in warnings if "subgraph#" in w.lower()][:3],
    }


def summarize_ops(records: list[dict]) -> dict:
    """Census from op records: {"op", "inputs": [{"type", "rank", "constant"}], "outputs": [{"type", "rank"}]}."""
    ops: Counter[str] = Counter()
    int8_weights: Counter[str] = Counter()
    int_activations: Counter[str] = Counter()
    float16_weights: Counter[str] = Counter()
    over_4d: Counter[str] = Counter()
    custom: Counter[str] = Counter()
    for record in records:
        name = record["op"]
        ops[name] += 1
        runtime = [t for t in record["inputs"] if not t["constant"]]
        constants = [t for t in record["inputs"] if t["constant"]]
        if any(t["type"] == "FLOAT32" for t in runtime) and any(t["type"] in INT_TYPES for t in constants):
            int8_weights[name] += 1
        if any(t["type"] in INT_TYPES for t in runtime):
            int_activations[name] += 1
        if any(t["type"] == "FLOAT16" for t in constants):
            float16_weights[name] += 1
        if any(t["rank"] > 4 for t in [*record["inputs"], *record["outputs"]]):
            over_4d[name] += 1
        if record.get("custom"):
            custom[record["custom"]] += 1
    return {
        "opCount": sum(ops.values()),
        "ops": dict(ops.most_common()),
        "int8WeightFloatActivation": dict(int8_weights.most_common()),
        "intActivation": dict(int_activations.most_common()),
        "float16Weights": dict(float16_weights.most_common()),
        "over4d": dict(over_4d.most_common()),
        "custom": dict(custom.most_common()),
    }


def op_records(path: Path) -> list[dict]:
    from ai_edge_litert.tools import flatbuffer_utils as fb

    model = fb.read_model(str(path))
    graph = model.subgraphs[0]
    produced = {i for op in graph.operators for i in op.outputs}
    graph_inputs = set(graph.inputs)

    def tensor(index: int) -> dict:
        t = graph.tensors[index]
        shape = [] if t.shape is None else list(t.shape)
        constant = index not in produced and index not in graph_inputs
        return {"type": fb.type_to_name(t.type), "rank": len(shape), "constant": constant}

    records = []
    for op in graph.operators:
        name = fb.opcode_to_name(model, op.opcodeIndex) or "UNKNOWN"
        code = model.operatorCodes[op.opcodeIndex]
        custom = code.customCode.decode() if name == "CUSTOM" and code.customCode else None
        records.append(
            {
                "op": name,
                "custom": custom,
                "inputs": [tensor(i) for i in op.inputs if i >= 0],
                "outputs": [tensor(i) for i in op.outputs if i >= 0],
            }
        )
    return records


def analyze(path: Path) -> dict:
    """Runs in a child process. LiteRT's analyzer first, TensorFlow's where LiteRT is missing."""
    try:
        import ai_edge_litert
        from ai_edge_litert import _pywrap_analyzer_wrapper as wrapper
    except ImportError:
        return _tensorflow_analyze(path)
    tool = f"ai-edge-litert {getattr(ai_edge_litert, '__version__', '?')}"
    # Same binding as TensorFlow's: (model, input is a file path, check GPU compatibility).
    return {"tool": tool, "text": wrapper.ModelAnalyzer(str(path), True, True)}


def _tensorflow_analyze(path: Path) -> dict:
    import contextlib
    import io

    import tensorflow as tf

    buffer = io.StringIO()
    with contextlib.redirect_stdout(buffer):
        result = tf.lite.experimental.Analyzer.analyze(model_path=str(path), gpu_compatibility=True)
    return {"tool": f"tensorflow {tf.__version__}", "text": buffer.getvalue() + (result or "")}


def accelerate(path: Path, allow_quantized: bool) -> dict:
    """Runs in a child process. Opens the model on LiteRT's GPU accelerator with CPU fallback."""
    import numpy as np
    from ai_edge_litert.compiled_model import CompiledModel
    from ai_edge_litert.hardware_accelerator import HardwareAccelerator
    from ai_edge_litert.interpreter import Interpreter
    from ai_edge_litert.options import GpuOptions, Options

    result: dict = {"allowQuantizedFcConv": allow_quantized}
    gpu_options = GpuOptions(allow_src_quantized_fc_conv_ops=allow_quantized)
    try:
        gpu_only = CompiledModel.from_file(str(path), options=Options(HardwareAccelerator.GPU, gpu_options=gpu_options))
        result["gpuOnly"] = "opened"
        del gpu_only
    except Exception as error:
        result["gpuOnly"] = f"failed: {str(error)[:300]}"
    options = Options(HardwareAccelerator.GPU | HardwareAccelerator.CPU, gpu_options=gpu_options)
    model = CompiledModel.from_file(str(path), options=options)
    result["fullyAccelerated"] = bool(model.is_fully_accelerated())
    # One run, compared with the CPU interpreter: is the GPU's answer the same?
    interpreter = Interpreter(model_path=str(path))
    interpreter.allocate_tensors()
    source = interpreter.get_input_details()[0]
    if np.dtype(source["dtype"]) != np.float32:
        return result
    tensor = np.random.default_rng(0).standard_normal(tuple(source["shape"])).astype(np.float32)
    interpreter.set_tensor(source["index"], tensor)
    interpreter.invoke()
    output = interpreter.get_output_details()[0]
    expected = np.asarray(interpreter.get_tensor(output["index"]), dtype=np.float32).reshape(-1)
    inputs, outputs = model.create_input_buffers(0), model.create_output_buffers(0)
    inputs[0].write(tensor)
    model.run_by_index(0, inputs, outputs)
    actual = outputs[0].read(expected.size, np.float32)
    denominator = float(np.linalg.norm(actual) * np.linalg.norm(expected)) or 1.0
    result["cosineToCpu"] = float(np.dot(actual, expected) / denominator)
    result["maxAbsDiff"] = float(np.max(np.abs(actual - expected)))
    return result


def child(task: str, path: Path, allow_quantized: bool, seconds: int) -> dict:
    command = [sys.executable, "-m", "export.gpu_check", "--one", str(path), "--task", task]
    if allow_quantized:
        command.append("--allow-quantized")
    try:
        done = subprocess.run(command, capture_output=True, text=True, timeout=seconds, check=False)
    except subprocess.TimeoutExpired:
        return {"error": f"timed out after {seconds} s"}
    lines = [line for line in done.stdout.splitlines() if line.startswith("{")]
    if done.returncode != 0 or not lines:
        tail = (done.stderr or done.stdout).strip().splitlines()[-3:]
        return {"error": f"exit {done.returncode}: " + " | ".join(tail)[:500]}
    return json.loads(lines[-1])


def models(args: argparse.Namespace) -> dict[str, Path]:
    face = args.face_models / f"{config.SHIP_FACE_DETECTOR}.tflite" if args.face_models else None
    found = {"shipped": args.shipped, "detector": args.detector, "face-detector": face}
    found = {name: path for name, path in found.items() if path is not None and path.is_file()}
    if args.variants is not None:
        for report in sorted(args.variants.rglob("variant.json")):
            variant = json.loads(report.read_text())
            if variant.get("file") and (report.parent / variant["file"]).is_file():
                found[variant["variant"]] = report.parent / variant["file"]
    return found


def check_all(found: dict[str, Path], out: Path, analyzer_only: bool) -> dict:
    results: dict = {"models": {}}
    accelerator_works: bool | None = None
    deadline = time.monotonic() + ACCELERATOR_BUDGET_SECONDS
    # The face detector first: phones run it on the GPU, so it shows whether this runner's GPU check works.
    order = sorted(found, key=lambda name: (name != "face-detector", name))
    for name in order:
        path = found[name]
        entry: dict = {"file": path.name, "bytes": path.stat().st_size}
        analyzer = child("analyzer", path, False, ANALYZER_SECONDS)
        if "text" in analyzer:
            (out / f"{name}-analyzer.txt").write_text(analyzer["text"])
            entry["analyzer"] = {"tool": analyzer["tool"], **parse_analyzer(analyzer["text"])}
        else:
            entry["analyzer"] = analyzer
        if not analyzer_only:
            try:
                entry["census"] = summarize_ops(op_records(path))
            except Exception as error:
                entry["census"] = {"error": f"{type(error).__name__}: {str(error)[:300]}"}
            if accelerator_works is not False and time.monotonic() > deadline:
                entry["accelerator"] = {"error": "skipped: accelerator checks ran out of time"}
            elif accelerator_works is not False:
                entry["accelerator"] = child("accelerator", path, False, ACCELERATOR_SECONDS)
                if name == "face-detector":
                    accelerator_works = bool(entry["accelerator"].get("fullyAccelerated"))
                if entry["census"].get("int8WeightFloatActivation"):
                    entry["acceleratorAllowQuantized"] = child("accelerator", path, True, ACCELERATOR_SECONDS)
        results["models"][name] = entry
        print(json.dumps({name: {k: v for k, v in entry.items() if k != "census"}}), flush=True)
    results["acceleratorWorks"] = accelerator_works
    return results


def main() -> None:
    parser = argparse.ArgumentParser()
    parser.add_argument("--shipped", type=Path)
    parser.add_argument("--detector", type=Path)
    parser.add_argument("--face-models", type=Path, help="export.face_data's models folder")
    parser.add_argument("--variants", type=Path)
    parser.add_argument("--out", type=Path, default=Path("build/gpu"))
    parser.add_argument("--analyzer-only", action="store_true", help="only the analyzer (TensorFlow fallback)")
    parser.add_argument("--one", type=Path, help=argparse.SUPPRESS)
    parser.add_argument("--task", choices=("analyzer", "accelerator"), help=argparse.SUPPRESS)
    parser.add_argument("--allow-quantized", action="store_true", help=argparse.SUPPRESS)
    args = parser.parse_args()

    if args.one is not None:
        result = analyze(args.one) if args.task == "analyzer" else accelerate(args.one, args.allow_quantized)
        print(json.dumps(result))
        return
    args.out.mkdir(parents=True, exist_ok=True)
    results = check_all(models(args), args.out, args.analyzer_only)
    (args.out / "gpu.json").write_text(json.dumps(results, indent=1) + "\n")
    analyzed = all("verdict" in m.get("analyzer", {}) for m in results["models"].values())
    if os.environ.get("GITHUB_OUTPUT"):
        with open(os.environ["GITHUB_OUTPUT"], "a") as handle:
            handle.write(f"analyzer={'ok' if analyzed and results['models'] else 'missing'}\n")


if __name__ == "__main__":
    main()
