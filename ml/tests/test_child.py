import json
import subprocess
import sys
from pathlib import Path

import numpy as np
import pytest

from eval import child
from export import child_data, child_head, config, face_data


def _answer(p: float | None) -> dict | None:
    return None if p is None else {"score": 0.9, "size": 100.0, "child": p}


# (age, gender, P(child) as cut, P(child) trimmed)
PEOPLE = [
    ("0-2", "female", 0.99, 0.98),
    ("0-2", "male", 0.97, None),  # face lost in the trimmed view: one vote only
    ("3-9", "female", 0.85, 0.92),
    ("3-9", "male", 0.75, 0.8),
    ("10-19", "female", 0.72, 0.4),  # one vote at 0.7, never two
    ("10-19", "male", 0.2, 0.1),
    ("20-29", "female", 0.05, 0.02),
    ("30-39", "male", None, None),  # no face found
]


def _doc(people=PEOPLE) -> dict:
    return {
        "version": 1,
        "views": ["crop", "inset"],
        "faces": [
            {"file": f"{i}.jpg", "age": a, "gender": g, "race": "White", "answers": [_answer(p), _answer(q)]}
            for i, (a, g, p, q) in enumerate(people)
        ],
    }


REPORT = {
    "encoder": {"file": "gender.tflite", "name": "tinyclip-vit-39m-16", "sha256": "0" * 64},
    "embeddingDim": 512,
    "train": {"images": 10, "facesFound": 9, "children": 4, "adults": 4, "teens": 1},
    "l2": 1.0,
    "testPerCell": 200,
    "testPeople": 8,
    "accuracy": 0.9,
    "latencyMs": {"faceDetector": 0.7, "encoder": 22.9},
    "headMicroseconds": 6.0,
    "headBytes": {"float32": 2052, "json": 6000},
}


def test_labels_match_the_face_data():
    assert child.AGES == face_data.AGES
    assert child.CHILD_AGES == child_data.CHILD_AGES
    assert tuple(sorted(face_data.GENDERS)) == child.GENDERS
    assert child_data.labeled({"age": 1, "gender": 1, "race": 4}) == {
        "age": "3-9",
        "gender": "female",
        "race": "Middle Eastern",
        "child": True,
    }
    assert not child_data.labeled({"age": 2, "gender": 0, "race": 0})["child"]


def test_one_and_two_votes():
    faces = child.parse(_doc())
    one = child.called_child(faces, 0.7, 1)
    two = child.called_child(faces, 0.7, 2)
    assert one.tolist() == [True, True, True, True, True, False, False, False]
    assert two.tolist() == [True, False, True, True, False, False, False, False]
    with pytest.raises(ValueError):
        child.called_child(child.parse({**_doc(), "views": ["crop"], "faces": []}), 0.5, 2)


@pytest.mark.parametrize(
    "doc",
    [
        {"version": 2, "views": ["crop"], "faces": []},
        {"version": 1, "views": ["crop"], "faces": [{"age": "5-6", "gender": "female", "answers": [None]}]},
        {"version": 1, "views": ["crop", "inset"], "faces": [{"age": "3-9", "gender": "male", "answers": [None]}]},
    ],
)
def test_parse_rejects_bad_documents(doc):
    with pytest.raises(ValueError):
        child.parse(doc)


def test_safety_table_counts_people_not_faces():
    lines = child.safety_table(child.parse(_doc()), (0.7, 0.9))
    assert len(lines) == 2 + 2 * len(child.CHECKS)
    assert "| (a) Women 10-19 called child | one | 100.0% (1/1) | 0.0% (0/1) |" in lines
    assert "| (a) Women 10-19 called child | two | 0.0% (0/1) | 0.0% (0/1) |" in lines
    # The man with no face found counts in the denominator.
    assert "| (b) Men 10+ called child | one | 0.0% (0/2) | 0.0% (0/2) |" in lines
    assert "| (c) Children 0-2 called child (recall) | two | 50.0% (1/2) | 50.0% (1/2) |" in lines


def test_meets_bar_needs_no_woman_called_child_and_enough_recall():
    faces = child.parse(_doc())
    # Two votes: 0.5 calls no woman 10+ a child, and 3 of 4 children (75%).
    assert child.meets_bar(faces, (0.5, 0.7, 0.9)) == 0.5
    people = [*PEOPLE, ("20-29", "female", 0.6, 0.55)]  # a woman called child at 0.5 with two votes
    assert child.meets_bar(child.parse(_doc(people)), (0.5, 0.7, 0.9)) == 0.7
    assert child.meets_bar(faces, (0.9,)) is None  # recall 1 of 4


def test_section_renders(tmp_path):
    lines = child.section(_doc(), REPORT, (0.5, 0.7))
    text = "\n".join(lines)
    assert f"## {child.TITLE}" in text
    assert "**Threshold 0.5** meets the bar" in text
    assert "| 0-2 | female | 1 | 1 | 100.0% / 100.0% | 100.0% / 100.0% |" in text
    assert "| 30-39 | male | 1 | 0 | 0.0% / 0.0% | 0.0% / 0.0% |" in text
    assert "23.6 ms" in text and "2.0 KB as float32 (512 weights and a bias)" in text
    tables = [line for line in lines if line.startswith("|")]
    safety = [line for line in tables if line.startswith("| (") or line.startswith("| Check")]
    assert all(line.count("|") == safety[0].count("|") for line in safety)


def test_train_quotas_balance_children_and_adults():
    quotas = child_data.train_quotas(per_class=2000, teen_share=0.3, spare=1.1)
    children = sum(v for (group, _), v in quotas.items() if group == "child")
    adults = sum(v for (group, _), v in quotas.items() if group != "child")
    assert children == adults == 2200
    assert quotas[("teen", "female")] == quotas[("teen", "male")] == 330
    assert set(child_data.validation_quotas(5).values()) == {5}
    assert len(child_data.validation_quotas()) == len(face_data.AGES) * len(face_data.GENDERS)


def test_pick_keeps_quotas_and_order():
    ages = ["3-9"] * 5 + ["20-29"]
    entries = [{"age": a, "gender": "male", "child": child_data.is_child(a), "n": i} for i, a in enumerate(ages)]
    chosen = child_data.pick(entries, child_data.train_group, {("child", "male"): 2}, np.random.default_rng(0))
    assert len(chosen) == 2
    assert all(e["age"] == "3-9" for e in chosen)
    assert [e["n"] for e in chosen] == sorted(e["n"] for e in chosen)
    assert child_data.train_group({"age": "10-19", "gender": "female", "child": False}) == ("teen", "female")


def test_balance_gives_equal_classes_under_the_cap():
    labels = np.array([True] * 3 + [False] * 10)
    keep = child_head.balance(labels, cap=5, rng=np.random.default_rng(0))
    assert labels[keep].sum() == 3 and (~labels[keep]).sum() == 3
    assert keep.tolist() == sorted(keep.tolist())
    keep = child_head.balance(np.array([True] * 8 + [False] * 8), cap=5, rng=np.random.default_rng(0))
    assert len(keep) == 10


def test_accuracy_counts_found_faces_only():
    # Found faces at 0.5: 0-2 f, 0-2 m, 3-9 f, 3-9 m right; 10-19 f wrong; 10-19 m, 20-29 f right.
    assert child_head.accuracy(_doc()) == pytest.approx(6 / 7)


def test_child_data_key_for_the_workflow_cache():
    key = config.child_data_key()
    assert key.startswith("ml-child-") and len(key) == len("ml-child-") + 16
    ml = Path(__file__).resolve().parents[1]
    out = subprocess.run(
        [sys.executable, "-m", "export.config", "--child-data-key"], cwd=ml, capture_output=True, text=True
    )
    assert out.stdout.strip() == key
    assert set(config.CHILD_THRESHOLDS) == set(child.THRESHOLDS)
    assert json.loads(json.dumps(config.EARLY_REVEAL_THRESHOLDS)) == [0.9, 0.92, 0.95, 0.97]


def test_child_head_main_writes_the_benchmark(tmp_path, monkeypatch):
    """The whole job with fake models: red images are children, blue ones adults."""
    from PIL import Image

    data, classifier, out = tmp_path / "data", tmp_path / "classifier", tmp_path / "out"
    for split, ages in (("train", ["3-9", "0-2", "20-29", "10-19"] * 6), ("test", ["0-2", "3-9", "10-19", "40-49"])):
        folder = data / split
        folder.mkdir(parents=True)
        labels = []
        for k, age in enumerate(ages):
            color = (200, 0, 0) if child_data.is_child(age) else (0, 0, 200)
            Image.new("RGB", (64, 64), color).save(folder / f"{k}.jpg")
            gender = ("female", "male")[k % 2]
            labels.append(
                {"file": f"{k}.jpg", "age": age, "gender": gender, "race": "White", "child": child_data.is_child(age)}
            )
        (folder / "labels.json").write_text(json.dumps(labels))
    classifier.mkdir()
    (classifier / "gender.tflite").write_bytes(b"encoder")
    spec = {
        "inputSize": 8,
        "layout": "NHWC",
        "resize": {"mode": "letterbox", "padColor": [114, 114, 114]},
        "normalize": {"mean": [0.5, 0.5, 0.5], "std": [0.25, 0.25, 0.25]},
    }
    (classifier / "classifier.json").write_text(json.dumps({"candidate": "tiny", "contract": spec}))

    class Detector:
        def __init__(self, spec, run):
            pass

        def best(self, image, region):
            x1, y1, x2, y2 = (float(v) for v in region)
            return np.array([x1 + 4, y1 + 4, x2 - 4, y2 - 4]), 0.9

    def encoder(tensor: np.ndarray) -> np.ndarray:
        rgb = tensor[0].mean(axis=(0, 1))
        return np.array([[rgb[0], rgb[2], 0.1]])

    monkeypatch.setattr(child_head, "FaceDetector", Detector)
    monkeypatch.setattr(child_head, "tflite_runner", lambda path: encoder)
    monkeypatch.setattr(child_head, "tflite_outputs_runner", lambda path: None)
    monkeypatch.setattr(child_head, "latency_ms", lambda path, runs: 1.5)
    argv = ["child_head", "--data", str(data), "--classifier", str(classifier), "--out", str(out)]
    monkeypatch.setattr(sys, "argv", argv)
    child_head.main()

    report = json.loads((out / "child.json").read_text())
    assert report["train"]["children"] == report["train"]["adults"] == 12
    assert report["accuracy"] == 1.0
    head = json.loads((out / "child-head.json").read_text())
    assert len(head["head"]["weights"]) == report["embeddingDim"] == 3
    answers = json.loads((out / "child-answers.json").read_text())
    assert answers["views"] == ["crop", *(name for name, _ in config.REVEAL_VIEWS)]
    assert all(len(face["answers"]) == len(answers["views"]) for face in answers["faces"])
    text = (out / "child.md").read_text()
    assert text.startswith(f"## {child.TITLE}")
    assert "**Threshold 0.5** meets the bar" in text
