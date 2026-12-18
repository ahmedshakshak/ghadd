"""Early reveal with agreeing heads: a candidate amendment of decision 0042, measured only.

    python -m eval.early_reveal --answers answers.json --faces face-answers.json --fusion fusion.json

Current rule (0042, 0043, 0044): a person is shown after two captures. Each capture's vote is the combined face and
body answer. Both votes must give the non-target label at 0.92 or more. No vote may give the target label at the
sensitivity or more.

Candidate ("agreeing heads"): one capture may also reveal. The face head and the body head must both give the
non-target label at T or more, and no target vote may exist so far. With no usable face, only the current rule
applies. A later target vote still hides the person for good.

Captures are the views of each person crop, in order: the crop as cut, then the crop trimmed 5% per side. The
trimmed view stands for the next screenshot, where the detector's box is a little off (0042, "Measuring").
"""

from __future__ import annotations

import argparse
import json
from collections.abc import Mapping, Sequence
from dataclasses import dataclass
from pathlib import Path

import numpy as np

from eval import fusion, reveal
from eval.reveal import REVEAL_VOTES, TARGETS, Answers
from ghadd_ml.faces import usable

TITLE = "Early reveal with agreeing heads (candidate, not shipped)"
THRESHOLDS = (0.9, 0.92, 0.95, 0.97)
VOTE = 0.92
SENSITIVITY = 0.6


@dataclass(frozen=True)
class Captures:
    """One target's view of each person, per capture."""

    in_target: np.ndarray  # bool per person
    vote: np.ndarray  # combined P(target) per person and capture; NaN: no answer
    body: np.ndarray  # body head P(non-target)
    face: np.ndarray  # face head P(non-target); NaN: no usable face


def captures(body: Answers, faces: Mapping, settings: Mapping[str, float], target: str) -> Captures:
    matrix = fusion.face_matrix(body, faces)
    face_female = np.full(body.female.shape, np.nan)
    for i, row in enumerate(matrix):
        for v, face in enumerate(row):
            if usable(face, settings):
                face_female[i, v] = face.female
    combined = fusion.fused(body, faces, settings).female
    women = TARGETS[target] == "female"
    return Captures(
        in_target=body.gender == TARGETS[target],
        vote=combined if women else 1.0 - combined,
        body=1.0 - body.female if women else body.female,
        face=1.0 - face_female if women else face_female,
    )


def _at_least(values: np.ndarray, threshold: float) -> np.ndarray:
    """values >= threshold; NaN (no answer) never reaches it."""
    return np.where(np.isnan(values), -np.inf, values) >= threshold


def shown(
    c: Captures,
    agree: float | None = None,
    vote: float = VOTE,
    sensitivity: float = SENSITIVITY,
) -> np.ndarray:
    """Whether each person is shown after each capture, shape (people, captures).

    agree None: the current rule. Else the candidate: the current rule, plus one capture whose face and body
    heads both give the non-target label at `agree` or more."""
    hidden = np.logical_or.accumulate(_at_least(c.vote, sensitivity), axis=1)
    result = np.cumsum(_at_least(1.0 - c.vote, vote), axis=1) >= REVEAL_VOTES
    if agree is not None:
        early = _at_least(c.body, agree) & _at_least(c.face, agree)
        result |= np.logical_or.accumulate(early, axis=1)
    return result & ~hidden


@dataclass(frozen=True)
class Outcome:
    target_people: int
    other_people: int
    wrong_first: int  # people in the target shown after capture 1
    wrong_any: int  # people in the target shown after any capture: a flash counts
    others_first: int  # other people shown after capture 1
    others_last: int  # other people shown after the last capture
    hidden_again: int  # people shown, then hidden again by a later target vote: a flicker


def outcome(c: Captures, state: np.ndarray) -> Outcome:
    target, other = c.in_target, ~c.in_target
    first, last, ever = state[:, 0], state[:, -1], state.any(axis=1)
    return Outcome(
        target_people=int(target.sum()),
        other_people=int(other.sum()),
        wrong_first=int((first & target).sum()),
        wrong_any=int((ever & target).sum()),
        others_first=int((first & other).sum()),
        others_last=int((last & other).sum()),
        hidden_again=int((ever & ~last).sum()),
    )


def rows(
    body: Answers,
    faces: Mapping,
    settings: Mapping[str, float],
    thresholds: Sequence[float] = THRESHOLDS,
    vote: float = VOTE,
    sensitivity: float = SENSITIVITY,
) -> list[tuple[str, str, Outcome]]:
    result = []
    for target in TARGETS:
        c = captures(body, faces, settings, target)
        result.append((target, f"current: two votes >= {vote}", outcome(c, shown(c, None, vote, sensitivity))))
        for t in thresholds:
            result.append((target, f"agreeing heads >= {t}", outcome(c, shown(c, t, vote, sensitivity))))
    return result


def _cell(count: int, total: int) -> str:
    return "-" if total == 0 else f"{count / total:.1%} ({count}/{total})"


def format_table(table: list[tuple[str, str, Outcome]], captures_count: int) -> str:
    last = f"capture {captures_count}"
    lines = [
        "| Target | Rule | Wrong reveal at capture 1 | Wrong reveal, any capture | Others shown at capture 1 | "
        f"Others shown at {last} | Shown, then hidden again |",
        "|" + " --- |" * 7,
    ]
    for target, rule, o in table:
        people = o.target_people + o.other_people
        lines.append(
            f"| {target} | {rule} | {_cell(o.wrong_first, o.target_people)} | "
            f"{_cell(o.wrong_any, o.target_people)} | {_cell(o.others_first, o.other_people)} | "
            f"{_cell(o.others_last, o.other_people)} | {_cell(o.hidden_again, people)} |"
        )
    return "\n".join(lines)


def usable_first(body: Answers, faces: Mapping, settings: Mapping[str, float]) -> int:
    """People with a usable face at capture 1."""
    return sum(usable(row[0], settings) for row in fusion.face_matrix(body, faces))


def section(
    sets: Mapping[str, tuple[Answers, Mapping]],
    settings: Mapping[str, float],
    thresholds: Sequence[float] = THRESHOLDS,
    vote: float = VOTE,
    sensitivity: float = SENSITIVITY,
) -> list[str]:
    """The report section: one table per person-crop set (title: (body answers, face answers))."""
    lines = [
        "",
        f"## {TITLE}",
        "",
        "How to read this:",
        "",
        f"- **Current rule:** a person is shown after two captures. Each must vote for the other label at {vote} "
        "or more.",
        "- **Agreeing heads at T:** one capture may also reveal, the first or a later one. The face head and the "
        "body head must both give the other label at T or more.",
        "- It applies only with a usable face and only before any target vote. A later target vote still hides "
        "the person.",
        "- Capture 1 is the crop as cut. Capture 2 is the crop trimmed 5% per side, like the next screenshot.",
        "- **Wrong reveal:** people in the target who are shown at least once. This is the harmful error.",
        "- **Others shown:** people outside the target who are shown. Capture 1 shows what the candidate gains.",
        "- **Shown, then hidden again:** a later target vote covers the person again. This is a flicker.",
        f"- Votes are the combined face and body answers (0043), fusion `{json.dumps(dict(settings))}`. "
        f"Sensitivity {sensitivity}, the app default (0044).",
        "- Cells are rate (count/people). One person in 500 is 0.2%.",
    ]
    for title, (body, faces) in sets.items():
        women = int(np.sum(body.gender == "female"))
        with_face = usable_first(body, faces, settings)
        lines += [
            "",
            f"### {title}: {len(body.gender)} people ({women} women, {len(body.gender) - women} men), "
            f"{with_face} with a usable face at capture 1",
            "",
            *format_table(rows(body, faces, settings, thresholds, vote, sensitivity), len(body.views)).splitlines(),
        ]
    return lines


def main(argv: list[str] | None = None) -> None:
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("--answers", type=Path, required=True, help="body answers (export.classifier)")
    parser.add_argument("--faces", type=Path, required=True, help="face answers (export.face_gender)")
    parser.add_argument("--fusion", type=Path, required=True, help="JSON file with the fusion settings")
    parser.add_argument("--agree", type=float, action="append")
    parser.add_argument("--sensitivity", type=float, default=SENSITIVITY)
    args = parser.parse_args(argv)
    body = reveal.parse(json.loads(args.answers.read_text()))
    faces = json.loads(args.faces.read_text())
    settings = json.loads(args.fusion.read_text())
    table = rows(body, faces, settings, args.agree or THRESHOLDS, sensitivity=args.sensitivity)
    print(format_table(table, len(body.views)))


if __name__ == "__main__":
    main()
