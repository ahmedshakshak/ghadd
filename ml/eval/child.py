"""Child head benchmark tables. The head is measured only; it never goes into models.json.

Reads child-answers.json from export.child_head:

    {"version": 1, "views": ["crop", "inset"],
     "faces": [{"file": "a.jpg", "age": "3-9", "gender": "female", "race": "Black",
                "answers": [{"score": 0.9, "size": 120.0, "child": 0.97}, null]}]}

`child` is P(child) for the face found in that view, null when no face was found. View 0 is the image as cut.
Later views stand for later captures (the image trimmed 5% per side), as in eval/reveal.py.

- One vote: P(child) in view 0 at the threshold or more.
- Two votes: P(child) in views 0 and 1 both at the threshold or more.
- Rates are shares of all people in the group. A face the detector misses counts as not called a child.
"""

from __future__ import annotations

from collections.abc import Mapping, Sequence
from dataclasses import dataclass

import numpy as np

TITLE = "Child head benchmark (not shipped)"
AGES = ("0-2", "3-9", "10-19", "20-29", "30-39", "40-49", "50-59", "60-69", "70+")
CHILD_AGES = AGES[:2]
ADULT_AGES = AGES[2:]
GENDERS = ("female", "male")
THRESHOLDS = (0.5, 0.7, 0.8, 0.9, 0.95)
RECALL_BAR = 0.7


@dataclass(frozen=True)
class Faces:
    views: tuple[str, ...]
    age: np.ndarray
    gender: np.ndarray
    child: np.ndarray  # P(child), shape (people, views); NaN: no face found


def parse(doc: Mapping) -> Faces:
    if doc.get("version") != 1:
        raise ValueError("child answers version must be 1")
    views = tuple(doc["views"])
    faces = doc["faces"]
    age = np.array([f["age"] for f in faces], dtype=object)
    gender = np.array([f["gender"] for f in faces], dtype=object)
    if not set(age.tolist()) <= set(AGES) or not set(gender.tolist()) <= set(GENDERS):
        raise ValueError("unknown age group or gender")
    child = np.full((len(faces), len(views)), np.nan)
    for i, face in enumerate(faces):
        if len(face["answers"]) != len(views):
            raise ValueError("every face needs one answer per view")
        for v, answer in enumerate(face["answers"]):
            if answer is not None:
                child[i, v] = float(answer["child"])
    return Faces(views, age, gender, child)


def called_child(faces: Faces, threshold: float, votes: int) -> np.ndarray:
    """Whether the head calls each person a child with `votes` agreeing views (1 or 2)."""
    if votes > len(faces.views):
        raise ValueError(f"{votes} votes need {votes} views")
    answers = np.where(np.isnan(faces.child[:, :votes]), -np.inf, faces.child[:, :votes])
    return np.all(answers >= threshold, axis=1)


def group(faces: Faces, ages: Sequence[str], gender: str | None = None) -> np.ndarray:
    mask = np.isin(faces.age, list(ages))
    return mask & (faces.gender == gender) if gender else mask


def _cell(count: int, total: int) -> str:
    return "-" if total == 0 else f"{count / total:.1%} ({count}/{total})"


def _rate(value: float) -> str:
    return "-" if value != value else f"{value:.1%}"


CHECKS = (
    ("(a) Women 10-19 called child", ("10-19",), "female"),
    ("(a) Women 20+ called child", AGES[3:], "female"),
    ("(b) Men 10+ called child", ADULT_AGES, "male"),
    ("(c) Children 0-2 called child (recall)", ("0-2",), None),
    ("(c) Children 3-9 called child (recall)", ("3-9",), None),
)


def safety_table(faces: Faces, thresholds: Sequence[float]) -> list[str]:
    modes = [m for m in (1, 2) if m <= len(faces.views)]
    lines = [
        "| Check | Votes | " + " | ".join(f">= {t}" for t in thresholds) + " |",
        "|" + " --- |" * (2 + len(thresholds)),
    ]
    for label, ages, gender in CHECKS:
        mask = group(faces, ages, gender)
        for votes in modes:
            cells = [_cell(int(np.sum(called_child(faces, t, votes) & mask)), int(mask.sum())) for t in thresholds]
            lines.append(f"| {label} | {'one' if votes == 1 else 'two'} | " + " | ".join(cells) + " |")
    return lines


def meets_bar(faces: Faces, thresholds: Sequence[float], bar: float = RECALL_BAR) -> float | None:
    """The lowest threshold with no woman 10+ called child and child recall at `bar` or more, both with two
    votes. None when no threshold does."""
    if len(faces.views) < 2:
        return None
    women = group(faces, ADULT_AGES, "female")
    children = group(faces, CHILD_AGES)
    if not children.any():
        return None
    for t in sorted(thresholds):
        called = called_child(faces, t, 2)
        if not np.any(called & women) and np.mean(called[children]) >= bar:
            return t
    return None


def group_table(faces: Faces, thresholds: Sequence[float]) -> list[str]:
    two = len(faces.views) >= 2
    lines = [
        "| Age | Gender | People | Faces found | " + " | ".join(f">= {t}" for t in thresholds) + " |",
        "|" + " --- |" * (4 + len(thresholds)),
    ]
    found = ~np.isnan(faces.child[:, 0])
    for age in AGES:
        for gender in GENDERS:
            mask = group(faces, (age,), gender)
            people = int(mask.sum())
            if not people:
                continue
            cells = []
            for t in thresholds:
                rates = [float(np.mean(called_child(faces, t, votes)[mask])) for votes in ((1, 2) if two else (1,))]
                cells.append(" / ".join(_rate(r) for r in rates))
            lines.append(f"| {age} | {gender} | {people} | {int(found[mask].sum())} | " + " | ".join(cells) + " |")
    return lines


def section(doc: Mapping, report: Mapping, thresholds: Sequence[float] = THRESHOLDS) -> list[str]:
    """The report section. `report` is child.json from export.child_head."""
    faces = parse(doc)
    train, timing, size = report["train"], report["latencyMs"], report["headBytes"]
    chosen = meets_bar(faces, thresholds)
    recall = f"recall of children 0-9 at {RECALL_BAR:.0%} or more"
    bar = (
        f"**Threshold {chosen}** meets the bar with two votes: no woman 10+ called child, {recall}."
        if chosen is not None
        else f"**No threshold** meets the bar with two votes: no woman 10+ called child, {recall}."
    )
    per_face = timing["faceDetector"] + timing["encoder"] + report["headMicroseconds"] / 1000
    return [
        "",
        f"## {TITLE}",
        "",
        "How to read this:",
        "",
        "- A linear head on the shipped face encoder gives P(child) for each face. Child: FairFace ages 0-2 and 3-9.",
        "- If the shield showed faces the head calls a child, every adult called a child would be a wrong reveal.",
        "- So rows (a) and (b) must stay near 0. (b) matters for the Men target.",
        "- Row (c) is the gain: children the shield would stop covering.",
        "- One vote: the face as cut. Two votes: the face found again in the image trimmed 5% per side, too.",
        "- Cells are rate (count/people). A face BlazeFace misses counts as not called a child.",
        "",
        f"Safety numbers, on {len(faces.age)} FairFace validation people (at most {report['testPerCell']} per age "
        "group and gender):",
        "",
        *safety_table(faces, thresholds),
        "",
        bar,
        "",
        "Per age group and gender. Cells: one vote / two votes.",
        "",
        *group_table(faces, thresholds),
        "",
        f"- **Train:** {train['children']} children and {train['adults']} adults ({train['teens']} of them 10-19) "
        f"from one FairFace train shard. Half the images shrunk to 15-60%. l2 {report['l2']}.",
        f"- **Encoder:** the shipped `{report['encoder']['file']}` ({report['encoder']['name']}), the one the face "
        "gender head runs on. Faces cut as the face path cuts them: shipped BlazeFace, box grown 25% per side.",
        f"- **Time per face on CI CPU:** {per_face:.1f} ms: BlazeFace {timing['faceDetector']:.1f} ms, encoder "
        f"{timing['encoder']:.1f} ms, head {report['headMicroseconds']:.0f} µs. The face path already runs the "
        "encoder for gender, so the head adds only its own time.",
        f"- **Head size:** {size['float32'] / 1024:.1f} KB as float32 ({report['embeddingDim']} weights and a bias), "
        f"{size['json'] / 1024:.1f} KB as JSON in the models.json head format.",
        f"- **Accuracy at 0.5, one vote:** {_rate(report['accuracy'])} on faces found.",
    ]
