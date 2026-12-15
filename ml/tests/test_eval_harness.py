from dataclasses import dataclass

import numpy as np
import pytest
from PIL import Image

from eval.harness import evaluate, format_table, should_hide
from eval.labels import parse

LABELS = {
    "version": 1,
    "images": [
        {
            "file": "a.png",
            "people": [
                {"box": [0, 0, 10, 20], "gender": "female", "tags": ["veiled"]},
                {"box": [20, 0, 30, 20], "gender": "female", "tags": ["back_view", "small"]},
                {"box": [40, 0, 50, 20], "gender": "male"},
                {"box": [60, 0, 70, 20], "gender": "unknown"},
            ],
        },
        {"file": "b.png", "people": [{"box": [0, 0, 10, 20], "gender": "female", "tags": ["partial"]}]},
    ],
}


@dataclass
class Guess:
    box: np.ndarray
    female: float


class FakeModel:
    def __init__(self, answers: list[list[Guess]]):
        self.answers = iter(answers)

    def people(self, image):
        return next(self.answers)


def _samples():
    images = parse(LABELS)
    return [(Image.new("RGB", (80, 20)), entry.people) for entry in images]


def _model():
    return FakeModel(
        [
            [
                Guess(np.array([0, 0, 10, 20]), 0.9),  # veiled woman, found
                Guess(np.array([20, 0, 30, 6]), 0.9),  # back-view woman, covers only 30%
                Guess(np.array([40, 0, 50, 20]), 0.6),  # man, wrongly scored female
                Guess(np.array([60, 0, 70, 20]), 0.1),  # unknown gender, ignored
                Guess(np.array([100, 100, 110, 110]), 0.8),  # nobody there
            ],
            [Guess(np.array([0, 0, 10, 15]), 0.3)],  # partial woman, scored male
        ]
    )


def test_female_target_reports_recall_per_subgroup_and_over_hiding():
    report = evaluate(_samples(), _model(), targets=("female",), hide_threshold=0.5)["female"]
    assert (report.recall["all"].hidden, report.recall["all"].total) == (1, 3)
    assert report.recall["veiled"].value == 1.0
    assert report.recall["back_view"].value == 0.0
    assert report.recall["small"].value == 0.0
    assert report.recall["partial"].value == 0.0
    assert report.recall["untagged"].total == 0
    assert (report.over_hiding.hidden, report.over_hiding.total) == (1, 1)
    assert report.false_hides == 1
    assert report.images == 2


def test_lower_threshold_hides_more():
    report = evaluate(_samples(), _model(), targets=("female",), hide_threshold=0.25)["female"]
    assert report.recall["partial"].value == 1.0


def test_male_and_both_targets():
    reports = evaluate(_samples(), _model(), targets=("male", "both"), hide_threshold=0.5)
    male = reports["male"]
    assert (male.recall["all"].hidden, male.recall["all"].total) == (0, 1)
    assert (male.over_hiding.hidden, male.over_hiding.total) == (1, 3)
    both = reports["both"]
    assert (both.recall["all"].hidden, both.recall["all"].total) == (4, 5)
    assert both.recall["untagged"].total == 2
    assert "| both |" in format_table(reports)


def test_should_hide():
    assert should_hide(0.4, "male", 0.5)
    assert not should_hide(0.4, "female", 0.5)
    assert should_hide(0.0, "both", 0.99)


@pytest.mark.parametrize(
    "person",
    [
        {"box": [10, 0, 5, 20], "gender": "female"},
        {"box": [0, 0, 10, 20], "gender": "woman"},
        {"box": [0, 0, 10, 20], "gender": "female", "tags": ["blurry"]},
        {"box": [0, 0, 10], "gender": "female"},
    ],
)
def test_parse_rejects_bad_people(person):
    with pytest.raises(ValueError):
        parse({"version": 1, "images": [{"file": "x.png", "people": [person]}]})


def test_parse_rejects_unknown_version():
    with pytest.raises(ValueError):
        parse({"version": 2, "images": []})
