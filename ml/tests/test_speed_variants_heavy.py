"""Speed-variant tools on a tiny random CLIP (no download). Runs only in the classifier_variants job of the models
workflow: GHADD_SPEED_VARIANTS=1 and the `export` extra. A failure there is shown but does not stop the export."""

import os

import numpy as np
import pytest

if os.environ.get("GHADD_SPEED_VARIANTS") != "1":
    pytest.skip("runs in the classifier_variants job only", allow_module_level=True)

torch = pytest.importorskip("torch")
transformers = pytest.importorskip("transformers")
pytest.importorskip("litert_torch")
pytest.importorskip("ai_edge_litert")

SIZE = 32


def cosine(a: np.ndarray, b: np.ndarray) -> float:
    a, b = np.asarray(a, dtype=np.float64).reshape(len(a), -1), np.asarray(b, dtype=np.float64).reshape(len(b), -1)
    return float(np.min(np.sum(a * b, axis=1) / (np.linalg.norm(a, axis=1) * np.linalg.norm(b, axis=1))))


@pytest.fixture(scope="module")
def tiny():
    from export.backbones import _ClipVision

    torch.manual_seed(0)
    clip = transformers.CLIPConfig(
        text_config={
            "vocab_size": 64,
            "hidden_size": 16,
            "intermediate_size": 32,
            "num_attention_heads": 2,
            "num_hidden_layers": 1,
            "max_position_embeddings": 16,
        },
        vision_config={
            "hidden_size": 32,
            "intermediate_size": 64,
            "num_attention_heads": 2,
            "num_hidden_layers": 2,
            "image_size": SIZE,
            "patch_size": 8,
            "hidden_act": "gelu",
        },
        projection_dim=16,
    )
    return _ClipVision(transformers.CLIPModel(clip).eval()).eval()


@torch.no_grad()
@pytest.mark.parametrize("plain, least", [(False, 0.999999), (True, 0.9999)])
def test_rebuilt_encoder_matches_hugging_face(tiny, plain, least):
    from export import clip_rewrite

    pixels = torch.randn(3, 3, SIZE, SIZE)
    assert cosine(clip_rewrite.build(tiny, SIZE, plain)(pixels).numpy(), tiny(pixels).numpy()) > least


@torch.no_grad()
def test_rebuilt_encoder_takes_a_smaller_input(tiny):
    from export import clip_rewrite

    table = tiny.vision.embeddings.position_embedding.weight[1:]
    assert clip_rewrite.resample_positions(table, 4) is table
    module = clip_rewrite.build(tiny, 24, plain=False)
    assert module.positions.shape == (1, 9, 32)
    assert module(torch.randn(1, 3, 24, 24)).shape == (1, 16)
    with pytest.raises(ValueError):
        clip_rewrite.build(tiny, 30, plain=False)


def test_float16_math_stays_close(tiny):
    from export import clip_rewrite

    module = clip_rewrite.build(tiny, SIZE, plain=True)
    batch = np.random.default_rng(0).standard_normal((4, 3, SIZE, SIZE)).astype(np.float32)
    full, half = clip_rewrite.half_outputs(module, [batch])
    assert full.shape == half.shape == (4, 16)
    assert np.all(np.isfinite(half))
    assert cosine(full, half) > 0.99


@torch.no_grad()
def test_plain_float16_file_matches_the_graph_and_has_no_int8_weights(tiny, tmp_path):
    from export import clip_rewrite
    from export.gpu_check import child, op_records, parse_analyzer, summarize_ops
    from export.litert import convert, io_runner

    module = clip_rewrite.build(tiny, SIZE, plain=True)
    path = convert(module, torch.zeros(1, 3, SIZE, SIZE), tmp_path / "tiny-fp16.tflite", "fp16", channels_last=True)
    pixels = torch.randn(1, 3, SIZE, SIZE)
    actual = io_runner(path)(np.ascontiguousarray(pixels.permute(0, 2, 3, 1).numpy()))
    assert cosine(actual, module(pixels).numpy()) > 0.999
    census = summarize_ops(op_records(path))
    assert census["opCount"] > 0
    assert census["int8WeightFloatActivation"] == {}
    assert census["over4d"] == {}
    print(census["ops"])
    analyzer = child("analyzer", path, False, 120)
    assert "text" in analyzer, analyzer
    parsed = parse_analyzer(analyzer["text"])
    print(parsed)
    assert parsed["ops"] == census["opCount"]


def test_shipped_precision_has_int8_weight_ops(tiny, tmp_path):
    from export import clip_rewrite
    from export.gpu_check import op_records, summarize_ops
    from export.litert import convert

    module = clip_rewrite.build(tiny, SIZE, plain=False)
    path = convert(module, torch.zeros(1, 3, SIZE, SIZE), tmp_path / "tiny-w8a32.tflite", "w8a32", channels_last=True)
    assert summarize_ops(op_records(path))["int8WeightFloatActivation"].get("FULLY_CONNECTED", 0) > 0


def test_static_int8_runs_with_float_input_and_output(tiny, tmp_path):
    from export import clip_rewrite
    from export.litert import convert, io_runner, static_int8, tensor_details

    module = clip_rewrite.build(tiny, SIZE, plain=False)
    float_path = convert(module, torch.zeros(1, 3, SIZE, SIZE), tmp_path / "tiny.tflite", "fp32", channels_last=True)
    rng = np.random.default_rng(0)
    samples = [rng.standard_normal((1, SIZE, SIZE, 3)).astype(np.float32) for _ in range(8)]
    path = static_int8(float_path.read_bytes(), tmp_path / "tiny-int8.tflite", samples)
    source, output = tensor_details(path)
    assert np.dtype(source["dtype"]) == np.float32
    assert np.dtype(output["dtype"]) == np.float32
    assert cosine(io_runner(path)(samples[0]), io_runner(float_path)(samples[0])) > 0.9
