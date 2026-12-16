"""Shield metrics: recall of target-gender people per subgroup, and over-hiding.

A person counts as hidden when hidden boxes cover at least `cover` of the person's box (the largest single
overlap). This measures what the user sees, not box accuracy.
"""

from __future__ import annotations

from collections.abc import Iterable, Sequence
from dataclasses import dataclass, field
from typing import Protocol

import numpy as np
from PIL import Image

from eval.labels import TAGS, LabeledPerson
from ghadd_ml.boxes import as_boxes, coverage, iou

TARGETS = ("female", "male", "both")
FALSE_HIDE_IOU = 0.1


class Prediction(Protocol):
    box: np.ndarray
    female: float


class ShieldModel(Protocol):
    def people(self, image: Image.Image) -> Sequence[Prediction]: ...


@dataclass
class Rate:
    hidden: int = 0
    total: int = 0

    def add(self, hidden: bool) -> None:
        self.total += 1
        self.hidden += int(hidden)

    @property
    def value(self) -> float:
        return self.hidden / self.total if self.total else float("nan")


@dataclass
class Report:
    target: str
    hide_threshold: float
    images: int = 0
    recall: dict[str, Rate] = field(default_factory=lambda: {g: Rate() for g in ("all", *TAGS, "untagged")})
    over_hiding: Rate = field(default_factory=Rate)
    false_hides: int = 0

    def to_dict(self) -> dict:
        return {
            "target": self.target,
            "hideThreshold": self.hide_threshold,
            "images": self.images,
            "recall": {k: _rate_dict(r) for k, r in self.recall.items()},
            "overHiding": _rate_dict(self.over_hiding),
            "falseHides": self.false_hides,
        }


def _rate_dict(rate: Rate) -> dict:
    return {"hidden": rate.hidden, "total": rate.total, "rate": rate.value}


def should_hide(female: float, target: str, hide_threshold: float) -> bool:
    if target == "both":
        return True
    probability = female if target == "female" else 1.0 - female
    return probability >= hide_threshold


def is_target(gender: str, target: str) -> bool | None:
    """True for target people, False for non-target people, None when the gender does not count."""
    if target == "both":
        return True
    if gender == "unknown":
        return None
    return gender == target


def score_image(
    report: Report, labeled: Sequence[LabeledPerson], predictions: Sequence[Prediction], cover: float
) -> None:
    hidden = as_boxes([p.box for p in predictions if should_hide(p.female, report.target, report.hide_threshold)])
    truth = as_boxes([p.box for p in labeled])
    covered = coverage(truth, hidden).max(axis=1) >= cover if hidden.size else np.zeros(len(labeled), dtype=bool)
    for person, is_hidden in zip(labeled, covered, strict=True):
        role = is_target(person.gender, report.target)
        if role is None:
            continue
        if not role:
            report.over_hiding.add(bool(is_hidden))
            continue
        report.recall["all"].add(bool(is_hidden))
        for tag in person.tags:
            report.recall[tag].add(bool(is_hidden))
        if not person.tags:
            report.recall["untagged"].add(bool(is_hidden))
    if hidden.size:
        best = iou(hidden, truth).max(axis=1) if truth.size else np.zeros(len(hidden))
        report.false_hides += int(np.sum(best < FALSE_HIDE_IOU))
    report.images += 1


def evaluate(
    samples: Iterable[tuple[Image.Image, Sequence[LabeledPerson]]],
    model: ShieldModel,
    targets: Sequence[str] = TARGETS,
    hide_threshold: float = 0.5,
    cover: float = 0.5,
) -> dict[str, Report]:
    reports = {t: Report(t, hide_threshold) for t in targets}
    for image, labeled in samples:
        predictions = model.people(image)
        for report in reports.values():
            score_image(report, labeled, predictions, cover)
    return reports


def format_table(reports: dict[str, Report]) -> str:
    groups = ("all", *TAGS, "untagged")
    lines = ["| Target | " + " | ".join(f"recall {g}" for g in groups) + " | over-hiding | false hides |"]
    lines.append("|" + " --- |" * (len(groups) + 3))
    for target, report in reports.items():
        cells = [_cell(report.recall[g]) for g in groups]
        over = "n/a" if target == "both" else _cell(report.over_hiding)
        lines.append(f"| {target} | " + " | ".join(cells) + f" | {over} | {report.false_hides} |")
    return "\n".join(lines)


def _cell(rate: Rate) -> str:
    return "-" if rate.total == 0 else f"{rate.value:.1%} ({rate.hidden}/{rate.total})"
