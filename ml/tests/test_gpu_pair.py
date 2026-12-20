"""The GPU pair (decision 0056): the `gpu` section of models.json, calibration and the gate."""

import copy
import json
import subprocess
import sys
from pathlib import Path

import numpy as np
import pytest

from export import config, gpu_pair
from export.gpu_pair import HeadAnswers
from ghadd_ml.gender import head_logits
from ghadd_ml.linear import sigmoid

ML = Path(__file__).resolve().parents[1]
FUSION = {"minFaceScore": 0.5, "minFaceSize": 24.0, "faceSure": 0.95, "bodySure": 0.8}


def _shared(with_faces: dict) -> dict:
    """The conftest document with one encoder for the body and face heads, as shipped (decision 0043)."""
    document = copy.deepcopy(with_faces)
    body = document["genderClassifier"]
    body["head"] = {"weights": [0.5, -0.5], "bias": 0.1}
    face = copy.deepcopy(body)
    face.update(name="tiny-face", crop={"expand": 0.25}, head={"weights": [0.2, 0.3], "bias": 0.0}, fusion=FUSION)
    del face["prompts"], face["logitScale"]
    document["faceGender"] = face
    return document


def _with_gpu(with_faces: dict) -> dict:
    document = _shared(with_faces)
    document["gpu"] = {}
    for section in ("genderClassifier", "faceGender"):
        entry = copy.deepcopy(document[section])
        entry.update(file=config.GPU_CLASSIFIER_FILE, sha256="5" * 64, size=2, precision="fp16")
        entry["head"] = {"weights": [1.0, -1.0], "bias": 0.2}
        document["gpu"][section] = entry
    return document


# --- models.json -----------------------------------------------------------------------------------------------------


def test_gpu_config_names_a_gpu_variant():
    variant = config.SPEED_VARIANTS[config.SHIP_GPU_VARIANT]
    assert variant.target == "gpu" and variant.precision == "fp16"
    assert config.GPU_CLASSIFIER_FILE.endswith(".tflite")
    assert config.GPU_SCALES[0] == 1.0 and min(config.GPU_SCALES) > 0
    assert list(config.GPU_SCALES) == sorted(config.GPU_SCALES, reverse=True)
    # The report's harmful errors and the gate use one line.
    assert config.SPEED_HARMFUL == config.SHIELD_VOTE
    out = subprocess.run(
        [sys.executable, "-m", "export.config", "--ship-gpu-variant"], cwd=ML, capture_output=True, text=True
    )
    assert out.stdout.strip() == config.SHIP_GPU_VARIANT


def test_gpu_section_is_optional_and_has_both_entries(with_faces):
    jsonschema = pytest.importorskip("jsonschema")
    from ghadd_ml import contract

    contract.validate(_shared(with_faces))
    document = _with_gpu(with_faces)
    contract.validate(document)
    names = [name for name, _ in contract.entries(document)]
    assert names[-2:] == ["gpu.genderClassifier", "gpu.faceGender"]
    assert set(document["gpu"]["faceGender"]["fusion"]) == {"minFaceScore", "minFaceSize", "faceSure", "bodySure"}
    for section in ("genderClassifier", "faceGender"):
        assert set(document["gpu"][section]) >= set(document[section]) - {"prompts", "promptTexts", "logitScale"}
    del document["gpu"]["faceGender"]
    with pytest.raises(jsonschema.ValidationError):
        contract.validate(document)


def test_gpu_section_needs_the_face_path(with_faces):
    jsonschema = pytest.importorskip("jsonschema")
    from ghadd_ml import contract

    document = _with_gpu(with_faces)
    del document["faceDetector"], document["faceGender"]
    with pytest.raises(jsonschema.ValidationError):
        contract.validate(document)


@pytest.mark.parametrize(
    ("change", "error"),
    [
        (lambda gpu: gpu.update(typo=1), "schema"),
        (lambda gpu: gpu["genderClassifier"].update(typo=1), "schema"),
        (lambda gpu: gpu["faceGender"].pop("fusion"), "schema"),
        (lambda gpu: gpu["faceGender"]["fusion"].update(faceSure=0.4), "schema"),
        (lambda gpu: gpu["genderClassifier"].pop("sha256"), "schema"),
        (lambda gpu: gpu.pop("genderClassifier"), "schema"),
        (lambda gpu: gpu["faceGender"].update(file="other.tflite"), "one file"),
        (lambda gpu: gpu["faceGender"].update(sha256="7" * 64), "describes it differently"),
        (lambda gpu: gpu["faceGender"].update(inputSize=16), "describes it differently"),
        (lambda gpu: gpu["faceGender"].update(layout="NHWC"), "describes it differently"),
        (lambda gpu: gpu["faceGender"]["normalize"].update(mean=[0, 0, 0]), "describes it differently"),
        (lambda gpu: gpu["faceGender"]["resize"].update(padColor=[1, 1, 1]), "describes it differently"),
        (lambda gpu: gpu["faceGender"]["output"].update(dim=3), "3 weights"),
        (
            lambda gpu: (gpu["faceGender"]["output"].update(dim=1), gpu["faceGender"]["head"].update(weights=[1.0])),
            "differently",
        ),
        (
            lambda gpu: [
                e.update(inputType="int8", quantization={"scale": 0.02, "zeroPoint": 0}) for e in gpu.values()
            ],
            "float32",
        ),
        (lambda gpu: [e.update(file="gender.tflite", sha256="1" * 64, size=1) for e in gpu.values()], "another model"),
        (
            lambda gpu: [e.update(file="detector.tflite") for e in gpu.values()],
            "describes it differently|another model",
        ),
        (lambda gpu: gpu["genderClassifier"]["head"].update(weights=[1.0]), "2 weights"),
    ],
)
def test_rejects_bad_gpu_sections(with_faces, change, error):
    jsonschema = pytest.importorskip("jsonschema")
    from ghadd_ml import contract

    document = _with_gpu(with_faces)
    change(document["gpu"])
    if error == "schema":
        with pytest.raises(jsonschema.ValidationError):
            contract.validate(document)
    else:
        with pytest.raises(ValueError, match=error):
            contract.validate(document)


def test_load_checks_the_gpu_file(tmp_path, with_faces):
    pytest.importorskip("jsonschema")
    from ghadd_ml import contract

    document = _with_gpu(with_faces)
    for _, entry in contract.entries(document):
        path = tmp_path / entry["file"]
        path.write_bytes(entry["file"].encode())
        entry.update(size=path.stat().st_size, sha256=contract.sha256_file(path))
    contract.write(tmp_path, document)
    assert contract.load(tmp_path) == document
    (tmp_path / config.GPU_CLASSIFIER_FILE).write_bytes(b"x" * len(config.GPU_CLASSIFIER_FILE))
    with pytest.raises(ValueError, match="sha256"):
        contract.load(tmp_path)


# --- Calibration and the gate ----------------------------------------------------------------------------------------


def _answers(seed: int, crops: int, surer: float = 1.0, name: str = "v") -> tuple[HeadAnswers, HeadAnswers]:
    """A default head and a GPU head on the same crops. The GPU head's logits are `surer` times as large."""
    rng = np.random.default_rng(seed)
    women = rng.integers(0, 2, crops).astype(bool)
    logits = np.where(women, 1.0, -1.0) * rng.normal(3.0, 2.0, crops)
    ids = np.array([f"{name}/{i}.jpg" for i in range(crops)])
    own = surer * (logits + rng.normal(0.0, 0.05, crops))
    return HeadAnswers(logits, women, ids), HeadAnswers(own, women, ids)


def test_logits_round_trip(tmp_path):
    default, own = _answers(0, 20)
    gpu_pair.save_logits(tmp_path / "logits.npz", body=default, face_small=own)
    loaded = gpu_pair.load_logits(tmp_path / "logits.npz")
    assert set(loaded) == {"body", "face_small"}
    np.testing.assert_array_equal(loaded["face_small"].logits, own.logits)
    np.testing.assert_array_equal(loaded["body"].women, default.women)
    assert loaded["body"].ids.tolist() == default.ids.tolist()
    assert gpu_pair.crop_ids("fairface", [{"file": "a.jpg"}]) == ["fairface/a.jpg"]


def test_sure_errors_count_the_opposite_label_at_the_line():
    female = np.array([0.95, 0.92, 0.5, 0.08, 0.06, 0.94])
    women = np.array([False, False, False, True, True, True])
    logits = np.log(female / (1 - female))
    assert gpu_pair.sure_errors(logits, women, 0.93).tolist() == [True, False, False, False, True, False]
    assert int(gpu_pair.sure_errors(logits, women, 0.9).sum()) == 4


def test_paired_keeps_the_crops_both_heads_answered():
    default, own = _answers(1, 6)
    fewer = HeadAnswers(own.logits[[4, 1, 2]], own.women[[4, 1, 2]], own.ids[[4, 1, 2]])
    mine, theirs, women = gpu_pair.paired(fewer, default)
    np.testing.assert_array_equal(theirs, default.logits[[4, 1, 2]])
    np.testing.assert_array_equal(mine, fewer.logits)
    np.testing.assert_array_equal(women, default.women[[4, 1, 2]])
    wrong = HeadAnswers(own.logits, ~own.women, own.ids)
    with pytest.raises(ValueError, match="do not match"):
        gpu_pair.paired(wrong, default)


def test_choose_scale_keeps_a_head_that_is_no_surer_when_wrong(monkeypatch):
    monkeypatch.setattr(config, "GPU_DRAWS", 200)
    default, _ = _answers(2, 1500)
    scale, tried = gpu_pair.choose_scale(default.logits, default.logits, default.women, (0.92, 0.8), draw=500)
    assert scale == 1.0
    assert tried == [{"scale": 1.0, "errors": tried[0]["errors"], "passed": 1.0}]


def test_choose_scale_shrinks_a_surer_head(monkeypatch):
    monkeypatch.setattr(config, "GPU_DRAWS", 200)
    default, own = _answers(3, 1500, surer=1.6)
    lines = (0.92, 0.95)
    scale, tried = gpu_pair.choose_scale(own.logits, default.logits, default.women, lines, draw=500)
    # About 1 / 1.6.
    assert 0.5 <= scale <= 0.66
    assert [row["scale"] for row in tried] == list(config.GPU_SCALES[: len(tried)])
    assert tried[-1]["passed"] >= config.GPU_CONFIDENCE > tried[-2]["passed"]
    for line, before, after in zip(lines, tried[0]["errors"], tried[-1]["errors"], strict=True):
        limit = int(gpu_pair.sure_errors(default.logits, default.women, line).sum())
        assert after <= limit < before


def test_choose_scale_gives_up_below_the_last_factor(monkeypatch):
    monkeypatch.setattr(config, "GPU_DRAWS", 100)
    monkeypatch.setattr(config, "GPU_SCALES", (1.0, 0.9))
    default, own = _answers(4, 800, surer=3.0)
    scale, tried = gpu_pair.choose_scale(own.logits, default.logits, default.women, (0.92,), draw=400)
    assert scale is None and len(tried) == 2


def test_scaled_head_scales_the_logits():
    head = {"weights": [0.731, -1.204, 2.5], "bias": 0.118}
    embeddings = np.random.default_rng(5).normal(size=(8, 3))
    scaled = gpu_pair.scaled_head(head, 0.57)
    np.testing.assert_allclose(head_logits(embeddings, scaled), 0.57 * head_logits(embeddings, head), atol=1e-6)


def test_head_lines_are_the_vote_line_and_the_heads_own_line():
    assert gpu_pair.head_lines(FUSION) == {"body": (config.SHIELD_VOTE, 0.8), "face": (config.SHIELD_VOTE, 0.95)}
    same = {**FUSION, "faceSure": config.SHIELD_VOTE}
    assert gpu_pair.head_lines(same)["face"] == (config.SHIELD_VOTE,)


def _pairs(surer: float = 1.6) -> tuple[dict[str, HeadAnswers], dict[str, HeadAnswers]]:
    sizes = {"body_validation": 1500, "face_validation": 3000, "body": 500, "face": 800, "face_small": 800}
    default, gpu = {}, {}
    for seed, (name, crops) in enumerate(sizes.items()):
        default[name], gpu[name] = _answers(10 + seed, crops, surer if name.startswith("face") else 1.0, name)
    return default, gpu


def test_gate_compares_each_set_at_its_heads_lines():
    default, gpu = _pairs()
    rows = gpu_pair.gate_rows(default, gpu, {"body": 1.0, "face": 0.6}, FUSION)
    assert [(row["set"], row["line"]) for row in rows] == [
        ("body", 0.92),
        ("body", 0.8),
        ("face", 0.92),
        ("face", 0.95),
        ("face_small", 0.92),
        ("face_small", 0.95),
    ]
    face = next(row for row in rows if row["set"] == "face" and row["line"] == 0.92)
    assert face["before"] > face["default"] >= face["after"]
    assert gpu_pair.gate_failures(rows) == []
    unscaled = gpu_pair.gate_rows(default, gpu, {"body": 1.0, "face": 1.0}, FUSION)
    failures = gpu_pair.gate_failures(unscaled)
    assert failures and all("sure errors, default" in text for text in failures)
    assert any(text.startswith("small face set at 0.92") for text in failures)


def _folder(tmp_path: Path, gpu: dict[str, HeadAnswers], **changes) -> Path:
    folder = tmp_path / config.SHIP_GPU_VARIANT
    folder.mkdir()
    variant = {
        "variant": config.SHIP_GPU_VARIANT,
        "precision": "fp16",
        "file": f"encoder-{config.SHIP_GPU_VARIANT}.tflite",
        "spec": {
            "inputSize": 8,
            "layout": "NCHW",
            "resize": {"mode": "letterbox", "padColor": [0, 0, 0]},
            "normalize": {"mean": [0.5, 0.5, 0.5], "std": [0.25, 0.25, 0.25]},
        },
        "io": {"input": "float32", "inputShape": [1, 3, 8, 8], "output": "float32", "outputShape": [1, 2]},
        "heads": {"body": {"weights": [1.0, -1.0], "bias": 0.25}, "face": {"weights": [2.0, 4.0], "bias": -0.5}},
        **changes,
    }
    (folder / "variant.json").write_text(json.dumps(variant))
    (folder / variant["file"]).write_bytes(b"gpu encoder")
    gpu_pair.save_logits(folder / gpu_pair.LOGITS, **gpu)
    return folder


def _fragments(with_faces: dict) -> tuple[dict, dict]:
    """The default pair's entries as export.package holds them: without file, sha256 and size."""
    document = _shared(with_faces)
    body, face = (
        {key: value for key, value in document[section].items() if key not in ("file", "sha256", "size")}
        for section in ("genderClassifier", "faceGender")
    )
    return body, face


def _build(tmp_path, with_faces, default, gpu, **changes) -> gpu_pair.Result:
    return gpu_pair.build(_folder(tmp_path, gpu, **changes), *_fragments(with_faces), default, 4_000_000)


def test_build_ships_a_calibrated_pair_that_passes_the_gate(tmp_path, with_faces, monkeypatch):
    pytest.importorskip("jsonschema")
    from ghadd_ml import contract

    monkeypatch.setattr(config, "GPU_DRAWS", 200)
    default, gpu = _pairs()
    result = _build(tmp_path, with_faces, default, gpu)
    default_body, default_face = _fragments(with_faces)
    assert result.reason == "" and result.file.name == f"encoder-{config.SHIP_GPU_VARIANT}.tflite"
    scales = {head: found["scale"] for head, found in result.numbers["calibration"].items()}
    assert 0.9 <= scales["body"] <= 1.0 and 0.5 <= scales["face"] <= 0.66
    body, face = result.section["genderClassifier"], result.section["faceGender"]
    # Every field of the default entries, and `weights` in words.
    assert set(body) == set(default_body) | {"weights"}
    assert set(face) == set(default_face) | {"weights"}
    assert body["prompts"] == default_body["prompts"] and body["output"] == default_body["output"]
    assert body["head"] == gpu_pair.scaled_head({"weights": [1.0, -1.0], "bias": 0.25}, scales["body"])
    assert face["head"] == gpu_pair.scaled_head({"weights": [2.0, 4.0], "bias": -0.5}, scales["face"])
    assert face["fusion"] == FUSION and face["crop"] == {"expand": 0.25} and body["crop"] == {"expand": 0.0}
    assert (body["precision"], body["inputSize"], body["inputType"]) == ("fp16", 8, "float32")
    assert body["name"] == f"tiny-{config.SHIP_GPU_VARIANT}" and "decision 0056" in face["weights"]
    # The same crops, so accuracy stays; the calibrated face head is sure less often.
    face_set = result.numbers["sets"]["face"]
    assert face_set["after"]["accuracy"] == face_set["before"]["accuracy"]
    assert face_set["after"]["sure92"] < face_set["before"]["sure92"]
    assert all(row["after"] <= row["default"] for row in result.numbers["gate"])
    # As export.package writes it.
    document = _shared(with_faces)
    document["gpu"] = {
        section: {**entry, "file": config.GPU_CLASSIFIER_FILE, "sha256": "6" * 64, "size": 11}
        for section, entry in result.section.items()
    }
    contract.validate(document)
    text = "\n".join(result.lines)
    assert "## GPU pair (decision 0056)" in text and "**Shipped.**" in text and "Passed." in text
    assert "| face | " + str(scales["face"]) in text
    for start in ("| Head |", "| Set |"):
        table = result.lines[next(i for i, line in enumerate(result.lines) if line.startswith(start)) :]
        table = table[: next(i for i, line in enumerate(table) if not line.startswith("|"))]
        assert len(table) == (4 if start == "| Head |" else 11)
        assert all(line.count("|") == table[0].count("|") for line in table), table
    assert sum(line.startswith("| Small face | GPU, calibrated |") for line in result.lines) == 1


def test_build_leaves_the_section_out_when_the_gate_fails(tmp_path, with_faces, monkeypatch):
    monkeypatch.setattr(config, "GPU_DRAWS", 200)
    default, gpu = _pairs()
    # On the face test set only, the GPU head is sure of the wrong label where the default head is unsure.
    face, base = gpu["face"], default["face"]
    unsure = np.flatnonzero(np.abs(base.logits) < 1.0)[:40]
    logits = face.logits.copy()
    logits[unsure] = np.where(face.women[unsure], -30.0, 30.0)
    gpu["face"] = HeadAnswers(logits, face.women, face.ids)
    result = _build(tmp_path, with_faces, default, gpu)
    assert result.section is None and result.file is None
    assert result.reason.startswith("the gate fails on the face set at 0.92: ")
    text = "\n".join(result.lines)
    assert "**Not shipped:** the gate fails" in text and "models.json has no `gpu` section." in text
    assert "Failed." in text and "| Face | GPU, calibrated |" in text


def test_build_reports_why_there_is_no_pair(tmp_path, with_faces, monkeypatch):
    monkeypatch.setattr(config, "GPU_DRAWS", 100)
    default, gpu = _pairs()
    body, face = _fragments(with_faces)
    missing = gpu_pair.build(tmp_path / "none", body, face, default, 1)
    assert missing.section is None and "no export of" in missing.reason
    assert "**Not shipped:**" in "\n".join(missing.lines)
    failed = _build(tmp_path, with_faces, default, gpu, error="RuntimeError: boom")
    assert "failed: RuntimeError: boom" in failed.reason
    folder = tmp_path / config.SHIP_GPU_VARIANT
    variant = json.loads((folder / "variant.json").read_text())
    del variant["error"]

    def rebuilt(logits: dict, **io) -> gpu_pair.Result:
        (folder / "variant.json").write_text(json.dumps({**variant, "io": {**variant["io"], **io}}))
        return gpu_pair.build(folder, body, face, logits, 1)

    assert "logits" in rebuilt({}).reason
    assert "embedding size" in rebuilt(default, outputShape=[1, 3]).reason
    assert "float32 input" in rebuilt(default, input="int8").reason
    monkeypatch.setattr(config, "GPU_SCALES", (1.0,))
    none = rebuilt(default)
    assert (
        none.section is None and none.reason == "no factor down to 1.0 passes on the body and face validation answers"
    )
    assert "| face | none |" in "\n".join(none.lines)


def test_load_default_merges_the_two_jobs_files(tmp_path):
    default, _ = _pairs()
    classifier, face = tmp_path / "classifier", tmp_path / "face"
    classifier.mkdir()
    face.mkdir()
    gpu_pair.save_logits(classifier / gpu_pair.LOGITS, body=default["body"], body_validation=default["body_validation"])
    gpu_pair.save_logits(face / gpu_pair.LOGITS, face=default["face"])
    assert set(gpu_pair.load_default(classifier, face)) == {"body", "body_validation", "face"}
    assert set(gpu_pair.load_default(classifier, None)) == {"body", "body_validation"}
    assert gpu_pair.load_default(tmp_path, None) == {}


def test_sigmoid_of_scaled_logits_is_never_surer():
    logits = np.array([-6.0, -1.0, 0.0, 2.0, 9.0])
    assert np.all(np.abs(sigmoid(0.6 * logits) - 0.5) <= np.abs(sigmoid(logits) - 0.5))
