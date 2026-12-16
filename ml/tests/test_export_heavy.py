"""Runs only where the `export` extra is installed (the models workflow)."""

import numpy as np
import pytest

torch = pytest.importorskip("torch")
pytest.importorskip("litert_torch")
pytest.importorskip("ai_edge_litert")


@pytest.mark.parametrize("precision", ["fp32", "fp16", "w8a32"])
@pytest.mark.parametrize("channels_last", [False, True])
def test_convert_tiny_model_matches_torch(tmp_path, precision, channels_last):
    from export.litert import convert, latency_ms
    from ghadd_ml.shield import tflite_runner

    torch.manual_seed(0)
    model = torch.nn.Sequential(
        torch.nn.Conv2d(3, 8, 3, stride=2), torch.nn.ReLU(), torch.nn.AdaptiveAvgPool2d(1), torch.nn.Flatten()
    ).eval()
    sample = torch.rand(1, 3, 32, 32)
    path = convert(model, sample, tmp_path / f"tiny-{precision}.tflite", precision, channels_last)
    expected = model(sample).detach().numpy()
    feed = sample.permute(0, 2, 3, 1) if channels_last else sample
    actual = tflite_runner(path)(np.ascontiguousarray(feed.numpy()))
    assert actual.shape == expected.shape
    assert np.allclose(actual, expected, atol={"fp32": 1e-4, "fp16": 5e-3, "w8a32": 0.05}[precision])
    assert latency_ms(path, runs=2) > 0
