import json

import numpy as np
import pytest

from eval import early_reveal, fusion, reveal
from export import package

FUSION = {"minFaceScore": 0.5, "minFaceSize": 16.0, "faceSure": 0.9, "bodySure": 0.8}


def _face(female: float, size: float = 30.0) -> dict:
    return {"score": 0.9, "size": size, "female": female}


# Body P(female) per capture, and the face found per capture (crop as cut, then trimmed).
CROPS = [
    ("male", [0.04, 0.05], [_face(0.03), _face(0.02)]),  # 1: sure man twice
    ("male", [0.06, 0.3], [_face(0.02), _face(0.9)]),  # 2: sure man, then a sure "woman" face: flicker
    ("male", [0.01, 0.02], [None, None]),  # 3: no face
    ("female", [0.05, 0.6], [_face(0.04), None]),  # 4: woman read as a sure man once
    ("female", [0.9, 0.92], [_face(0.95), _face(0.97)]),  # 5: sure woman
    ("male", [0.02, 0.03], [_face(0.01, size=10.0), _face(0.01)]),  # 6: face too small at capture 1
]


def _answers():
    genders = [g for g, _, _ in CROPS]
    views = [np.array([b[i] for _, b, _ in CROPS]) for i in range(2)]
    body = reveal.parse(json.loads(json.dumps(reveal.document(genders, views, ["crop", "inset"]))))
    faces = {
        "version": 1,
        "views": ["crop", "inset"],
        "crops": [{"file": f"{i}.jpg", "gender": g, "tags": [], "faces": f} for i, (g, _, f) in enumerate(CROPS)],
    }
    return body, faces


def _outcomes(target: str) -> dict[str, early_reveal.Outcome]:
    body, faces = _answers()
    return {rule: o for t, rule, o in early_reveal.rows(body, faces, FUSION) if t == target}


def test_current_rule_matches_the_reveal_table():
    body, faces = _answers()
    for target in reveal.TARGETS:
        c = early_reveal.captures(body, faces, FUSION, target)
        state = early_reveal.shown(c)
        assert not state[:, 0].any(), "the current rule never shows anyone after one capture"
        fused = reveal.target_probability(fusion.fused(body, faces, FUSION), target)
        expected = reveal.shown_votes(fused, early_reveal.VOTE, target_vote=early_reveal.SENSITIVITY)
        assert state[:, -1].tolist() == expected.tolist()


def test_agreeing_heads_reveal_after_one_capture_and_a_target_vote_hides_again():
    women = _outcomes("women")
    current = women["current: two votes >= 0.92"]
    assert (current.wrong_first, current.wrong_any, current.others_first, current.others_last) == (0, 0, 0, 3)
    assert (current.target_people, current.other_people, current.hidden_again) == (2, 4, 0)
    # At 0.92: men 1 and 2 and woman 4 show at capture 1. Man 2 and woman 4 are hidden again at capture 2.
    agree = women["agreeing heads >= 0.92"]
    assert (agree.wrong_first, agree.wrong_any, agree.others_first, agree.others_last) == (1, 1, 2, 3)
    assert agree.hidden_again == 2
    # At 0.97 no body answer is sure enough at capture 1; man 6 agrees at capture 2, as the current rule shows him.
    strict = women["agreeing heads >= 0.97"]
    assert (strict.wrong_first, strict.wrong_any, strict.others_first, strict.others_last) == (0, 0, 0, 3)


def test_no_usable_face_falls_back_to_the_current_rule():
    body, faces = _answers()
    c = early_reveal.captures(body, faces, FUSION, "women")
    assert np.isnan(c.face[2]).all(), "no face found"
    assert np.isnan(c.face[5, 0]) and not np.isnan(c.face[5, 1]), "too small at capture 1, usable at capture 2"
    state = early_reveal.shown(c, agree=0.9)
    assert state[2].tolist() == [False, True]
    assert state[5].tolist() == [False, True]


def test_men_target_mirrors_the_labels():
    men = _outcomes("men")
    # Woman 5 agrees at 0.9 on capture 1 (body 0.9, face 0.95); at 0.92 only on capture 2.
    assert men["agreeing heads >= 0.9"].others_first == 1
    assert men["agreeing heads >= 0.92"].others_first == 0
    assert men["agreeing heads >= 0.92"].others_last == 1
    # Woman 4 gave a sure "man" vote first, so she stays hidden for good.
    assert all(o.wrong_any == 0 for o in men.values())


def test_section_renders_one_table_per_set():
    body, faces = _answers()
    lines = early_reveal.section({"Open Images person test crops": (body, faces)}, FUSION, (0.92, 0.95))
    text = "\n".join(lines)
    assert f"## {early_reveal.TITLE}" in text
    assert "### Open Images person test crops: 6 people (2 women, 4 men), 4 with a usable face at capture 1" in text
    assert "| women | agreeing heads >= 0.92 | 50.0% (1/2) | 50.0% (1/2) | 50.0% (2/4) | 75.0% (3/4) |" in text
    tables = [line for line in lines if line.startswith("|")]
    assert len(tables) == 2 + 2 * 3
    assert all(line.count("|") == tables[0].count("|") for line in tables)


def test_cli_prints_the_table(tmp_path, capsys):
    body, faces = _answers()
    answers = reveal.document(body.gender.tolist(), [body.female[:, 0], body.female[:, 1]], list(body.views))
    (tmp_path / "answers.json").write_text(json.dumps(answers))
    (tmp_path / "faces.json").write_text(json.dumps(faces))
    (tmp_path / "fusion.json").write_text(json.dumps(FUSION))
    files = {name: str(tmp_path / f"{name}.json") for name in ("answers", "faces", "fusion")}
    early_reveal.main([*(arg for name, path in files.items() for arg in (f"--{name}", path)), "--agree", "0.95"])
    out = capsys.readouterr().out
    assert "agreeing heads >= 0.95" in out and "capture 2" in out


def test_package_sections_never_raise(tmp_path):
    def broken() -> list[str]:
        raise ValueError("bad answers")

    note = package.guarded("Some benchmark", broken)
    assert note[1] == "## Some benchmark"
    assert "ValueError: bad answers" in note[3]
    assert "child job failed" in "\n".join(package.child_section(tmp_path))
    (tmp_path / "child.md").write_text("## Child head benchmark (not shipped)\n\n| a |\n")
    assert package.child_section(tmp_path) == ["", "## Child head benchmark (not shipped)", "", "| a |"]
    assert "no face answers" in "\n".join(package.early_reveal_section({}, FUSION))


@pytest.mark.parametrize("target", list(reveal.TARGETS))
def test_package_section_uses_the_report_titles(target):
    body, faces = _answers()
    lines = package.early_reveal_section({"portraits": (body, faces)}, FUSION)
    assert any(line.startswith("### FairFace portraits") for line in lines)
    assert any(line.startswith(f"| {target} | current: two votes >= 0.92 |") for line in lines)
