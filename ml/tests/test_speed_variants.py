"""Classifier speed variants (benchmark only): config, report tables, rules and the analyzer parser."""

import copy
import json
import subprocess
import sys
from pathlib import Path

import numpy as np
import pytest

from export import config
from export.gpu_check import parse_analyzer, summarize_ops
from export.variants_report import (
    answer_stats,
    checks_table,
    gpu_table,
    gpu_verdict,
    litert_version,
    phone_document,
    phone_note,
    recommend,
    report_lines,
    safety_table,
    same_label,
    summary_table,
    why_lines,
)

ML = Path(__file__).resolve().parents[1]


def test_speed_variants_config():
    assert config.SPEED_VARIANTS
    for name, variant in config.SPEED_VARIANTS.items():
        assert variant.precision in ("fp16", "w8a32", "int8"), name
        assert variant.target in ("gpu", "cpu"), name
        assert variant.input_size % 16 == 0, name
        # A GPU variant must avoid int8 weights and use the plain graph.
        assert (variant.target == "gpu") == (variant.plain and variant.precision == "fp16"), name
        assert variant.range_method in ("min_max", "histogram_mse", "histogram_percentile"), name
    assert config.SPEED_THREADS[0] == 2  # the app's thread count, used for the speed-up
    assert config.SPEED_HARMFUL in config.SPEED_SURE
    assert set(config.PHONE_ACCELERATORS.values()) <= {"gpu", "cpu"}


def test_config_cli_lists_speed_variants_for_the_workflow_matrix():
    out = subprocess.run(
        [sys.executable, "-m", "export.config", "--speed-variants"], cwd=ML, capture_output=True, text=True
    )
    # The GPU pair's variant has its own job (decision 0056).
    assert json.loads(out.stdout) == [name for name in config.SPEED_VARIANTS if name != config.SHIP_GPU_VARIANT]


def test_answer_stats_counts_sure_and_harmful_answers():
    female = np.array([0.99, 0.96, 0.6, 0.03, 0.01, 0.93, 0.4, 0.5])
    women = np.array([True, True, True, True, False, False, False, False])
    stats = answer_stats(female, women)
    assert stats["crops"] == 8
    assert stats["accuracy"] == pytest.approx(5 / 8)
    assert stats["women"] == pytest.approx(3 / 4)
    assert stats["men"] == pytest.approx(2 / 4)  # 0.5 counts as female
    assert stats["sure92"] == pytest.approx(5 / 8)
    assert stats["sure95"] == pytest.approx(4 / 8)
    assert stats["sureRight"] == pytest.approx(3 / 5)
    assert stats["womenCalledMen"] == 1  # P(female) 0.03
    assert stats["menCalledWomen"] == 1  # P(female) 0.93
    assert same_label(female, 1.0 - female) == pytest.approx(1 / 8)  # only 0.5 keeps its label
    assert same_label(female, female) == 1.0


def _row(target="cpu", accuracy=0.95, harmful=0, speedup=2.0, gpu="unknown", half=None, error=None) -> dict:
    stats = {
        "crops": 1000,
        "accuracy": accuracy,
        "women": accuracy,
        "men": accuracy,
        "womenCount": 500,
        "menCount": 500,
        "sure92": 0.8,
        "sure95": 0.7,
        "sureRight": 0.99,
        "womenCalledMen": harmful,
        "menCalledWomen": 0,
    }
    row = {
        "inputSize": 224,
        "precision": "fp16" if target == "gpu" else "int8",
        "target": target,
        "bytes": 40_000_000,
        "sets": {name: dict(stats) for name in ("body", "face", "face_small")},
        "agreement": {name: 0.99 for name in ("body", "face", "face_small")},
        "latency": {str(t): 100.0 / speedup for t in config.SPEED_THREADS},
        "speedup": speedup,
        "gpu": gpu,
        "checks": {"half": half} if half else {},
        "shippedHeads": {"body": 0.9, "face": 0.9},
    }
    if error:
        row = {"inputSize": 224, "precision": "int8", "target": target, "error": error}
    return row


def test_recommend_rules():
    shipped = _row(speedup=1.0)
    assert recommend(shipped, _row()) == (True, [])
    ok, reasons = recommend(shipped, _row(accuracy=0.93))
    assert not ok and "body accuracy 2.0 points lower" in reasons
    ok, reasons = recommend(shipped, _row(harmful=config.SPEED_MAX_EXTRA_HARMFUL + 1))
    assert not ok and any("more harmful errors" in r for r in reasons)
    ok, reasons = recommend(shipped, _row(speedup=1.1))
    assert not ok and any("as fast" in r for r in reasons)
    # GPU variants are judged by the GPU check and float16 math, not by CPU speed.
    assert recommend(shipped, _row(target="gpu", speedup=0.5, gpu="compatible"))[0]
    ok, reasons = recommend(shipped, _row(target="gpu", gpu="not compatible"))
    assert not ok and any("GPU check" in r for r in reasons)
    ok, reasons = recommend(shipped, _row(target="gpu", half={"sameLabel": 0.9, "nonFinite": 3, "maxDiff": 0.5}))
    assert not ok and len(reasons) == 2
    assert recommend(shipped, _row(error="ValueError: boom")) == (False, ["failed (ValueError: boom)"])


def test_gpu_verdict_prefers_a_working_accelerator():
    entry = {"analyzer": {"verdict": "not compatible"}, "accelerator": {"fullyAccelerated": True}}
    assert gpu_verdict(entry, accelerator_works=True) == "compatible"
    assert gpu_verdict(entry, accelerator_works=False) == "not compatible"
    assert gpu_verdict({"analyzer": {"error": "x"}}, accelerator_works=None) == "unknown"
    assert gpu_verdict(None, accelerator_works=True) == "unknown"


ANALYZER = """=== gender.tflite ===

Your TFLite model has '1' subgraph(s). In the subgraph description below,
Subgraph#0 main(T#0) -> [T#9]
  Op#0 CONV_2D(T#0, T#1, T#-1) -> [T#2]
  Op#1 FULLY_CONNECTED(T#2, T#3, T#-1) -> [T#4]
GPU COMPATIBILITY WARNING: Not supported op FULLY_CONNECTED with int8 weights and float input
  Op#2 FULLY_CONNECTED(T#4, T#5, T#-1) -> [T#6]
GPU COMPATIBILITY WARNING: Not supported op FULLY_CONNECTED with int8 weights and float input
  Op#3 GELU(T#6) -> [T#9]

GPU COMPATIBILITY WARNING: Subgraph#0 has GPU delegate compatibility issues at nodes 1, 2 with TFLite runtime

Tensors of Subgraph#0
  T#0(serving_default_args_0:0) shape:[1, 224, 224, 3], type:FLOAT32
"""


def test_parse_analyzer_groups_warnings_by_op():
    parsed = parse_analyzer(ANALYZER)
    assert parsed["ops"] == 4
    assert parsed["verdict"] == "not compatible"
    assert parsed["unsupportedOps"] == 2
    assert parsed["unsupported"] == [
        {
            "op": "FULLY_CONNECTED",
            "reason": "Not supported op FULLY_CONNECTED with int8 weights and float input",
            "count": 2,
        }
    ]
    assert parsed["summary"][0].startswith("GPU COMPATIBILITY WARNING: Subgraph#0")
    good = "  Op#0 ADD(T#0, T#1) -> [T#2]\n\nYour model looks compatible with GPU delegate on LiteRT.\n"
    expected = {"ops": 1, "verdict": "compatible", "unsupportedOps": 0, "unsupported": [], "summary": []}
    assert parse_analyzer(good) == expected
    assert parse_analyzer("  Op#0 ADD(T#0, T#1) -> [T#2]\n")["verdict"] == "unknown"


def test_summarize_ops_flags_what_gpus_refuse():
    def t(kind, rank=3, constant=False):
        return {"type": kind, "rank": rank, "constant": constant}

    records = [
        {"op": "FULLY_CONNECTED", "inputs": [t("FLOAT32"), t("INT8", 2, True)], "outputs": [t("FLOAT32")]},
        {"op": "FULLY_CONNECTED", "inputs": [t("INT8"), t("INT8", 2, True)], "outputs": [t("INT8")]},
        {"op": "DEQUANTIZE", "inputs": [t("FLOAT16", 2, True)], "outputs": [t("FLOAT32", 2)]},
        {"op": "TRANSPOSE", "inputs": [t("FLOAT32", 5), t("INT32", 1, True)], "outputs": [t("FLOAT32", 5)]},
        {"op": "CUSTOM", "custom": "odml.thing", "inputs": [t("FLOAT32")], "outputs": [t("FLOAT32")]},
    ]
    census = summarize_ops(records)
    assert census["opCount"] == 5
    assert census["ops"]["FULLY_CONNECTED"] == 2
    assert census["int8WeightFloatActivation"] == {"FULLY_CONNECTED": 1}
    assert census["intActivation"] == {"FULLY_CONNECTED": 1}
    assert census["float16Weights"] == {"DEQUANTIZE": 1}
    assert census["over4d"] == {"TRANSPOSE": 1}
    assert census["custom"] == {"odml.thing": 1}


def _gpu() -> dict:
    return {
        "acceleratorWorks": False,
        "models": {
            "face-detector": {"analyzer": {"verdict": "compatible", "ops": 80, "unsupportedOps": 0, "unsupported": []}},
            "shipped": {
                "analyzer": {"tool": "x", **parse_analyzer(ANALYZER)},
                "census": summarize_ops(
                    [
                        {
                            "op": "FULLY_CONNECTED",
                            "inputs": [
                                {"type": "FLOAT32", "rank": 3, "constant": False},
                                {"type": "INT8", "rank": 2, "constant": True},
                            ],
                            "outputs": [],
                        }
                    ]
                ),
                "accelerator": {"fullyAccelerated": False},
            },
        },
    }


def test_report_tables_have_matching_columns():
    rows = {
        "shipped": _row(speedup=1.0),
        "gpu-fp16": _row(target="gpu", gpu="compatible", half={"sameLabel": 1.0, "nonFinite": 0, "maxDiff": 0.01}),
        "int8": _row(error="RuntimeError: no calibration"),
    }
    rows["gpu-fp16"]["checks"].update(rebuiltVsHuggingFace={"min": 0.9999}, fileVsRebuilt={"min": 0.999})
    for table in (summary_table(rows), safety_table(rows), checks_table(rows), gpu_table(_gpu())):
        assert all(line.count("|") == table[0].count("|") for line in table), table
    assert any("failed: RuntimeError" in line for line in summary_table(rows))
    assert "| shipped | cpu | 2 of 4 ops unsupported |" in gpu_table(_gpu())[3]
    lines = report_lines(rows, _gpu(), {"body": 1000, "face": 2000, "face_small": 2000})
    assert lines[0] == "# Classifier speed variants (benchmark, not shipped)"
    assert "- **gpu-fp16**: OK to try on a phone (GPU)." in lines
    assert any(line.startswith("- **int8**: not yet: failed (RuntimeError") for line in lines)


def test_why_lines_explain_the_shipped_file():
    lines = why_lines(_gpu())
    assert lines[0] == "- The shipped file has 1 int8-weight ops among its 1 ops."
    assert lines[1] == "- The analyzer rejects 2 of 4 ops: FULLY_CONNECTED (2)."
    assert "no usable GPU" in lines[2]
    assert why_lines({}) == ["- This run has no GPU check of the shipped file."]


def test_phone_document_swaps_the_shared_encoder(with_faces):
    pytest.importorskip("jsonschema")
    from ghadd_ml import contract

    shipped = copy.deepcopy(with_faces)
    body = shipped["genderClassifier"]
    body["head"] = {"weights": [0.5, -0.5], "bias": 0.1}
    face = copy.deepcopy(body)
    face.update(name="tiny-face", crop={"expand": 0.25}, head={"weights": [0.2, 0.3], "bias": 0.0})
    face["fusion"] = shipped["faceGender"]["fusion"]
    shipped["faceGender"] = face
    contract.validate(shipped)
    variant = {
        "variant": "gpu-fp16-160",
        "inputSize": 160,
        "precision": "fp16",
        "heads": {"body": {"weights": [1.0, 2.0], "bias": 0.3}, "face": {"weights": [3.0, 4.0], "bias": -0.3}},
    }
    document = phone_document(shipped, variant, "gender-gpu-fp16-160.tflite", "a" * 64, 123)
    contract.validate(document)
    for section, head in (("genderClassifier", "body"), ("faceGender", "face")):
        entry = document[section]
        assert entry["file"] == "gender-gpu-fp16-160.tflite"
        assert (entry["sha256"], entry["size"], entry["inputSize"], entry["precision"]) == ("a" * 64, 123, 160, "fp16")
        assert entry["head"] == variant["heads"][head]
        assert entry["name"].endswith("-gpu-fp16-160")
        assert "not shipped" in entry["weights"]
    assert document["faceGender"]["fusion"] == shipped["faceGender"]["fusion"]
    assert shipped["genderClassifier"]["file"] == "gender.tflite"  # the shipped document is not changed
    variant["io"] = {"input": "int8", "inputQuantization": [0.02, -3]}
    quantized = phone_document(shipped, variant, "gender-int8.tflite", "b" * 64, 9)
    contract.validate(quantized)
    for section in ("genderClassifier", "faceGender"):
        assert quantized[section]["inputType"] == "int8"
        assert quantized[section]["quantization"] == {"scale": 0.02, "zeroPoint": -3}


def test_phone_note_names_the_app_runtime():
    toml = (ML.parent / "android" / "gradle" / "libs.versions.toml").read_text()
    version = litert_version(toml)
    assert version and version[0].isdigit()
    assert litert_version('kotlin = "2.0"\nlitert = "9.9.9"\n') == "9.9.9"
    note = phone_note(version, "2.4.1", ["gpu-fp16"])
    assert f"LiteRT {version}" in note
    assert "setNumThreads(2)" in note and "allowSrcQuantizedFcConvOps" in note
    assert "- `phone/gpu-fp16/`" in note
    assert "none: no variant exported" in phone_note(None, "2.4.1", [])
