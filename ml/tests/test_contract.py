import json

import pytest

jsonschema = pytest.importorskip("jsonschema")

from ghadd_ml import contract  # noqa: E402


def test_valid_document_passes(document):
    contract.validate(document)


def test_logits_classifier_needs_no_prompts(document):
    classifier = document["genderClassifier"]
    classifier["output"] = {"format": "logits", "labels": ["female", "male"]}
    del classifier["prompts"], classifier["logitScale"]
    contract.validate(document)


def test_embedding_classifier_needs_prompts(document):
    del document["genderClassifier"]["prompts"]
    with pytest.raises(jsonschema.ValidationError):
        contract.validate(document)


def test_prompt_dimension_must_match(document):
    document["genderClassifier"]["prompts"]["male"] = [[0.0, 1.0, 0.0]]
    with pytest.raises(ValueError, match="male"):
        contract.validate(document)


def test_integer_input_needs_quantization(document):
    document["detector"]["inputType"] = "uint8"
    with pytest.raises(jsonschema.ValidationError):
        contract.validate(document)
    document["detector"]["quantization"] = {"scale": 0.0039, "zeroPoint": 0}
    contract.validate(document)


@pytest.mark.parametrize(
    ("section", "key", "value"),
    [
        ("detector", "layout", "CHW"),
        ("detector", "typo", 1),
        ("detector", "sha256", "abc"),
        ("detector", "source", "http://example.com"),
        ("genderClassifier", "file", "../gender.tflite"),
    ],
)
def test_rejects_bad_fields(document, section, key, value):
    document[section][key] = value
    with pytest.raises(jsonschema.ValidationError):
        contract.validate(document)


def test_load_checks_size_and_hash(tmp_path, document):
    for section, payload in (("detector", b"detector"), ("genderClassifier", b"gender")):
        path = tmp_path / document[section]["file"]
        path.write_bytes(payload)
        document[section]["size"] = len(payload)
        document[section]["sha256"] = contract.sha256_file(path)
    contract.write(tmp_path, document)
    assert contract.load(tmp_path) == document

    (tmp_path / "gender.tflite").write_bytes(b"GENDER")
    with pytest.raises(ValueError, match="sha256"):
        contract.load(tmp_path)


def test_schema_is_valid_json_schema():
    jsonschema.Draft202012Validator.check_schema(contract.schema())
    assert json.dumps(contract.schema())


def test_face_sections_are_optional_but_come_together(with_faces):
    contract.validate(with_faces)
    assert contract.sections(with_faces) == (*contract.SECTIONS, *contract.FACE_SECTIONS)
    del with_faces["faceGender"]
    with pytest.raises(jsonschema.ValidationError):
        contract.validate(with_faces)


@pytest.mark.parametrize(
    ("change", "error"),
    [
        (lambda d: d["faceDetector"]["output"].update(boxesShape=[1, 15, 16]), ValueError),
        (lambda d: d["faceDetector"]["output"].update(anchors=[{"stride": 8, "perCell": 3}]), ValueError),
        (lambda d: d["faceDetector"]["region"].update(mode="box"), jsonschema.ValidationError),
        (lambda d: d["faceGender"].update(file="gender.tflite"), ValueError),
        (lambda d: d["faceGender"]["fusion"].update(faceSure=0.4), jsonschema.ValidationError),
        (lambda d: d["faceGender"].pop("fusion"), jsonschema.ValidationError),
        (lambda d: d["faceGender"].update(typo=1), jsonschema.ValidationError),
    ],
)
def test_rejects_bad_face_sections(with_faces, change, error):
    change(with_faces)
    with pytest.raises(error):
        contract.validate(with_faces)


def test_body_and_face_heads_may_share_one_encoder(with_faces):
    gender = with_faces["genderClassifier"]
    gender["output"] = {"format": "embedding", "dim": 2}
    gender["head"] = {"weights": [1.0, -1.0], "bias": 0.0}
    face = with_faces["faceGender"]
    shared = {k: gender[k] for k in ("file", *contract.SHARED_FIELDS) if k in gender}
    face.update(shared)
    face["head"] = {"weights": [2.0, -2.0], "bias": 0.1}
    contract.validate(with_faces)
    face["normalize"] = {"mean": [0, 0, 0], "std": [1, 1, 1]}
    with pytest.raises(ValueError, match="describes it differently"):
        contract.validate(with_faces)


def test_embedding_needs_a_head_or_prompts(document):
    classifier = document["genderClassifier"]
    del classifier["prompts"], classifier["logitScale"]
    with pytest.raises(jsonschema.ValidationError):
        contract.validate(document)
    classifier["head"] = {"weights": [1.0, 0.0], "bias": 0.0}
    contract.validate(document)
    classifier["head"]["weights"] = [1.0]
    with pytest.raises(ValueError, match="2 weights"):
        contract.validate(document)
