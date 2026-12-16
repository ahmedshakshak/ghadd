"""Wrong-reveal and over-hide rates of the shield's reveal rules (decisions 0021, 0042).

    python -m eval.reveal --answers answers.json [--old 0.85] [--vote 0.92 --vote 0.95]

`answers.json` comes from `python -m export.classifier`: the shipped classifier's P(female) on each test crop,
for one or more views of the crop.

    {"version": 1, "views": ["crop", "inset"], "crops": [{"gender": "female", "female": [0.12, 0.2]}]}

View 0 is the crop as cut. Other views stand for later captures of the same person: the detector's box
differs a little from frame to frame.

For each target (women, men):

- wrong reveal: share of people in the target whom the rule shows. This is the harmful error (decision 0006).
- over-hide: share of people outside the target whom the rule keeps hidden.

Rules:

- old (decision 0021): shown when one answer gives the non-target label at least `--old`.
- votes (decision 0042): shown when two answers give the non-target label at least `--vote` each, and no
  answer gives the target label 0.5 or more. "same answer twice" counts view 0 twice: the worst case for
  wrong reveals, as if every capture gave the same answer. "views" uses one answer per view.
"""

from __future__ import annotations

import argparse
import json
from collections.abc import Sequence
from dataclasses import dataclass
from pathlib import Path

import numpy as np

TARGETS = {"women": "female", "men": "male"}
TARGET_VOTE = 0.5
REVEAL_VOTES = 2
OLD_THRESHOLD = 0.85
VOTE_THRESHOLDS = (0.92,)


@dataclass(frozen=True)
class Answers:
    views: tuple[str, ...]
    gender: np.ndarray  # "female" or "male" per crop
    female: np.ndarray  # P(female), shape (crops, views)


def document(genders: Sequence[str], female: Sequence[np.ndarray], views: Sequence[str]) -> dict:
    """The answers.json document: one P(female) array per view, in crop order."""
    columns = np.stack([np.asarray(f, dtype=np.float64) for f in female], axis=1)
    return {
        "version": 1,
        "views": list(views),
        "crops": [
            {"gender": g, "female": [round(float(p), 6) for p in row]} for g, row in zip(genders, columns, strict=True)
        ],
    }


def parse(doc: dict) -> Answers:
    if doc.get("version") != 1:
        raise ValueError("answers version must be 1")
    views = tuple(doc["views"])
    crops = doc["crops"]
    gender = np.array([c["gender"] for c in crops])
    if not set(gender.tolist()) <= set(TARGETS.values()):
        raise ValueError(f"unknown genders {sorted(set(gender.tolist()) - set(TARGETS.values()))}")
    female = np.array([c["female"] for c in crops], dtype=np.float64).reshape(len(crops), len(views))
    if female.size and (female.min() < 0 or female.max() > 1):
        raise ValueError("P(female) must be in [0, 1]")
    return Answers(views, gender, female)


def target_probability(answers: Answers, target: str) -> np.ndarray:
    """P(target label) per crop and view."""
    return answers.female if TARGETS[target] == "female" else 1.0 - answers.female


def shown_old(p_target: np.ndarray, threshold: float = OLD_THRESHOLD) -> np.ndarray:
    """Decision 0021: one answer (view 0) gives the non-target label at least `threshold`."""
    return 1.0 - p_target[:, 0] >= threshold


def shown_votes(
    p_target: np.ndarray, threshold: float, same_answer_twice: bool = False, target_vote: float = TARGET_VOTE
) -> np.ndarray:
    """Decision 0042: two sure answers for the non-target label, and none for the target at `target_vote` or more
    (0.5 in 0042; the user's sensitivity, default 0.7, since 0044)."""
    answers = np.repeat(p_target[:, :1], REVEAL_VOTES, axis=1) if same_answer_twice else p_target
    sure = np.sum(1.0 - answers >= threshold, axis=1)
    return (sure >= REVEAL_VOTES) & ~np.any(answers >= target_vote, axis=1)


@dataclass(frozen=True)
class Rates:
    wrong_reveals: int
    target_people: int
    over_hides: int
    other_people: int

    @property
    def wrong_reveal(self) -> float:
        return self.wrong_reveals / self.target_people if self.target_people else float("nan")

    @property
    def over_hide(self) -> float:
        return self.over_hides / self.other_people if self.other_people else float("nan")


def rates(answers: Answers, target: str, shown: np.ndarray) -> Rates:
    in_target = answers.gender == TARGETS[target]
    return Rates(
        wrong_reveals=int(np.sum(shown & in_target)),
        target_people=int(np.sum(in_target)),
        over_hides=int(np.sum(~shown & ~in_target)),
        other_people=int(np.sum(~in_target)),
    )


def rows(
    answers: Answers,
    old: float = OLD_THRESHOLD,
    votes: Sequence[float] = VOTE_THRESHOLDS,
    target_vote: float = TARGET_VOTE,
) -> list[tuple[str, str, Rates]]:
    result = []
    for target in TARGETS:
        p = target_probability(answers, target)
        result.append((target, f"old: one answer >= {old}", rates(answers, target, shown_old(p, old))))
        for t in votes:
            worst = shown_votes(p, t, same_answer_twice=True, target_vote=target_vote)
            result.append((target, f"votes >= {t}, same answer twice", rates(answers, target, worst)))
            if len(answers.views) >= REVEAL_VOTES:
                rule = f"votes >= {t}, views {' + '.join(answers.views)}"
                result.append((target, rule, rates(answers, target, shown_votes(p, t, target_vote=target_vote))))
    return result


def format_table(table: list[tuple[str, str, Rates]]) -> str:
    lines = ["| Target | Rule | Wrong reveal | Over-hide |", "| --- | --- | --- | --- |"]
    for target, rule, r in table:
        wrong = _cell(r.wrong_reveals, r.target_people)
        lines.append(f"| {target} | {rule} | {wrong} | {_cell(r.over_hides, r.other_people)} |")
    return "\n".join(lines)


def _cell(count: int, total: int) -> str:
    return "-" if total == 0 else f"{count / total:.1%} ({count}/{total})"


def main(argv: list[str] | None = None) -> None:
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("--answers", type=Path, required=True)
    parser.add_argument("--old", type=float, default=OLD_THRESHOLD)
    parser.add_argument("--vote", type=float, action="append")
    args = parser.parse_args(argv)
    answers = parse(json.loads(args.answers.read_text()))
    print(format_table(rows(answers, args.old, args.vote or VOTE_THRESHOLDS)))


if __name__ == "__main__":
    main()
