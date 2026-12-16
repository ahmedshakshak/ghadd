"""Labels for the evaluation set: people boxes on screenshots, with gender and subgroup tags.

Format (version 1):

    {"version": 1, "images": [
        {"file": "feed-01.png", "people": [
            {"box": [x1, y1, x2, y2], "gender": "female", "tags": ["veiled", "small"]}
        ]}
    ]}

Boxes are in image pixels. Gender is "female", "male" or "unknown". Tags are any of TAGS.
"""

from __future__ import annotations

import json
from dataclasses import dataclass
from pathlib import Path

import numpy as np

GENDERS = ("female", "male", "unknown")
TAGS = ("veiled", "back_view", "small", "partial")


@dataclass(frozen=True)
class LabeledPerson:
    box: np.ndarray
    gender: str
    tags: frozenset[str]


@dataclass(frozen=True)
class LabeledImage:
    file: str
    people: tuple[LabeledPerson, ...]


def parse(document: dict) -> list[LabeledImage]:
    if document.get("version") != 1:
        raise ValueError("labels version must be 1")
    images = []
    for entry in document["images"]:
        people = []
        for person in entry.get("people", []):
            box = np.asarray(person["box"], dtype=np.float64)
            if box.shape != (4,) or box[2] <= box[0] or box[3] <= box[1]:
                raise ValueError(f"{entry['file']}: bad box {person['box']}")
            gender = person.get("gender", "unknown")
            if gender not in GENDERS:
                raise ValueError(f"{entry['file']}: bad gender {gender!r}")
            tags = frozenset(person.get("tags", []))
            if not tags <= set(TAGS):
                raise ValueError(f"{entry['file']}: unknown tags {sorted(tags - set(TAGS))}")
            people.append(LabeledPerson(box, gender, tags))
        images.append(LabeledImage(entry["file"], tuple(people)))
    return images


def load(path: Path) -> list[LabeledImage]:
    return parse(json.loads(path.read_text()))
