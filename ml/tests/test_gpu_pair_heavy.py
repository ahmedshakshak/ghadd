"""The GPU pair on a tiny random CLIP (no download): a real float16 file under a `gpu` section. Runs only in the
gpu_classifier job of the models workflow: GHADD_SPEED_VARIANTS=1 and the `export` extra."""

import json
import os

import numpy as np
import pytest

if os.environ.get("GHADD_SPEED_VARIANTS") != "1":
    pytest.skip("runs in the gpu_classifier job only", allow_module_level=True)

torch = pytest.importorskip("torch")
transformers = pytest.importorskip("transformers")
pytest.importorskip("litert_torch")
pytest.importorskip("ai_edge_litert")
pytest.importorskip("jsonschema")

SIZE, DIM, CROPS = 32, 16, 200
FUSION = {"minFaceScore": 0.5, "minFaceSize": 24.0, "faceSure": 0.95, "bodySure": 0.8}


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
        projection_dim=DIM,
    )
    return _ClipVision(transformers.CLIPModel(clip).eval()).eval()


@torch.no_grad()
def test_gpu_section_describes_a_real_float16_file(tiny, tmp_path, with_faces, monkeypatch):
    from export import clip_rewrite, config, gpu_pair
    from export.classifier import head_json
    from export.gpu_check import op_records, summarize_ops
    from export.litert import convert, io_runner, tensor_details
    from export.variants import io_details
    from ghadd_ml import contract
    from ghadd_ml.gender import female_probability, head_logits, l2_normalize
    from ghadd_ml.linear import fit_with_validation, out_of_fold_logits
    from ghadd_ml.tensors import input_shape

    monkeypatch.setattr(config, "GPU_DRAWS", 200)
    name = config.SHIP_GPU_VARIANT
    variant = config.SPEED_VARIANTS[name]
    folder = tmp_path / name
    module = clip_rewrite.build(tiny, SIZE, variant.plain)
    path = convert(
        module, torch.zeros(1, 3, SIZE, SIZE), folder / f"encoder-{name}.tflite", variant.precision, channels_last=True
    )

    # Crops whose label shows in the pixels, a head on the file's own embeddings, and its logits.
    # Some labels are flipped, so no head separates the classes and the fit stays well-conditioned.
    rng = np.random.default_rng(0)
    shown = rng.integers(0, 2, CROPS).astype(bool)
    women = shown ^ (rng.random(CROPS) < 0.15)
    shift = np.where(shown, 1.0, -1.0).reshape(CROPS, 1, 1, 1, 1)
    pixels = (rng.standard_normal((CROPS, 1, SIZE, SIZE, 3)) + shift).astype(np.float32)
    run = io_runner(path)
    embeddings = np.concatenate([run(crop) for crop in pixels])
    train, test = slice(0, CROPS // 2), slice(CROPS // 2, CROPS)
    fitted, l2 = fit_with_validation(l2_normalize(embeddings[train]), women[train])
    head = head_json(fitted)
    ids = np.array([f"crops/{i}.jpg" for i in range(CROPS)])
    held_out = out_of_fold_logits(l2_normalize(embeddings[train]), women[train], l2)
    tested = gpu_pair.HeadAnswers(head_logits(embeddings[test], head), women[test], ids[test])
    logits = {key: tested for key in ("body", "face", "face_small")}
    logits |= {
        key: gpu_pair.HeadAnswers(held_out, women[train], ids[train]) for key in ("body_validation", "face_validation")
    }

    spec = {
        "inputSize": SIZE,
        "layout": "NHWC",
        "resize": {"mode": "letterbox", "padColor": [114, 114, 114]},
        "normalize": {"mean": [0.5, 0.5, 0.5], "std": [0.25, 0.25, 0.25]},
    }
    report = {
        "variant": name,
        "precision": variant.precision,
        "file": path.name,
        "spec": spec,
        "io": io_details(path),
        "heads": {"body": head, "face": head},
    }
    (folder / "variant.json").write_text(json.dumps(report))
    gpu_pair.save_logits(folder / gpu_pair.LOGITS, **logits)
    body = {
        "name": "tiny",
        "license": "MIT",
        "source": "https://huggingface.co/example/tiny",
        "precision": "w8a32",
        "inputType": "float32",
        **spec,
        "crop": {"expand": 0.0},
        "output": {"format": "embedding", "dim": DIM},
        "head": head,
    }
    face = {**body, "name": "tiny-face", "crop": {"expand": 0.25}, "fusion": FUSION}

    # A default pair with the same answers: the factor is 1 and the gate passes.
    result = gpu_pair.build(folder, body, face, logits, 1)
    assert result.section is not None, result.reason
    assert {found["scale"] for found in result.numbers["calibration"].values()} == {1.0}

    # The section as export.package writes it, and the file as export.smoke checks it.
    with_faces["gpu"] = {
        section: {
            **entry,
            "file": config.GPU_CLASSIFIER_FILE,
            "sha256": contract.sha256_file(path),
            "size": path.stat().st_size,
        }
        for section, entry in result.section.items()
    }
    contract.validate(with_faces)
    source, output = tensor_details(path)
    for section, entry in with_faces["gpu"].items():
        assert list(source["shape"]) == input_shape(entry["inputSize"], entry["layout"]), section
        assert np.dtype(source["dtype"]) == np.dtype(entry["inputType"]) == np.float32, section
        assert list(output["shape"]) == [1, entry["output"]["dim"]], section
        assert entry["precision"] == "fp16" and len(entry["head"]["weights"]) == DIM, section
        assert 0.0 <= female_probability(run(pixels[0]), entry)[0] <= 1.0, section
    assert with_faces["gpu"]["faceGender"]["fusion"] == FUSION
    assert "fusion" not in with_faces["gpu"]["genderClassifier"]

    # A GPU file has no int8 weights and no tensor over four dimensions.
    census = summarize_ops(op_records(path))
    assert census["int8WeightFloatActivation"] == {} and census["over4d"] == {}


def test_a_head_can_take_the_shipped_heads_l2(tmp_path):
    from export.variants import shipped_l2, train_head
    from ghadd_ml.linear import fit

    rng = np.random.default_rng(1)
    women = rng.integers(0, 2, 120).astype(bool)
    features = rng.normal(size=(120, 4)) + np.where(women, 0.8, -0.8)[:, None]
    (tmp_path / "face.json").write_text(json.dumps({"linearL2": 10.0}))
    assert shipped_l2(tmp_path / "face.json") == 10.0 and shipped_l2(None) is None
    head, l2 = train_head(features, women, shipped_l2(tmp_path / "face.json"))
    assert l2 == 10.0
    np.testing.assert_allclose(head.weight, fit(features, women, 10.0).weight)
    chosen, tried = train_head(features, women, None)
    assert tried in (0.01, 0.1, 1.0, 10.0, 100.0)
    assert np.mean((chosen.probability(features) >= 0.5) == women) > 0.8
