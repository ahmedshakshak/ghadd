import json

import numpy as np
import pytest

from eval import fusion, reveal
from export import config, face_report

FUSION = {"minFaceScore": 0.5, "minFaceSize": 16.0, "faceSure": 0.9, "bodySure": 0.8}


def _face(female: float, score: float = 0.9, size: float = 30.0) -> dict:
    return {"score": score, "size": size, "female": female}


# Body P(female) per view, and the face found per view.
CROPS = [
    ("female", [0.7, 0.75], [_face(0.97), _face(0.98)]),  # agree: surer
    ("female", [0.3, 0.25], [_face(0.95), _face(0.96)]),  # body says man weakly, sure face says woman
    ("female", [0.85, 0.9], [_face(0.04), _face(0.05)]),  # sure face says man, strong body says woman: no answer
    ("male", [0.6, 0.7], [_face(0.02), _face(0.03)]),  # body says woman weakly, sure face says man
    ("male", [0.05, 0.04], [None, _face(0.2, size=10.0)]),  # no face, then a face too small to use
    ("male", [0.05, 0.06], [_face(0.6, score=0.3), None]),  # face too unsure to use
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


def test_fused_answers_follow_the_rule():
    body, faces = _answers()
    combined = fusion.fused(body, faces, FUSION)
    expected = [[0.97, 0.98], [0.95, 0.96], [np.nan, np.nan], [0.02, 0.03], [0.05, 0.04], [0.05, 0.06]]
    np.testing.assert_allclose(combined.female, expected)


def test_no_answer_never_reveals_and_never_hides_for_good():
    body, faces = _answers()
    combined = fusion.fused(body, faces, FUSION)
    women = reveal.target_probability(combined, "women")
    shown = reveal.shown_votes(women, 0.92)
    # The woman with no answer stays covered; both men are shown; the weak-body man is shown thanks to his face.
    assert shown.tolist() == [False, False, False, True, True, True]
    body_shown = reveal.shown_votes(reveal.target_probability(body, "women"), 0.92)
    assert body_shown.tolist() == [False, False, False, False, True, True]


def test_coverage_counts_usable_faces_on_view_zero():
    body, faces = _answers()
    coverage = fusion.face_coverage(body, faces, FUSION)
    assert coverage["crops"] == 6
    assert coverage["withFace"] == 4
    assert coverage["faceAccuracy"] == pytest.approx(3 / 4)
    assert coverage["bodyAccuracySameCrops"] == pytest.approx(2 / 4)


def test_face_answers_must_match_the_body_answers():
    body, faces = _answers()
    faces["crops"].reverse()
    with pytest.raises(ValueError, match="order"):
        fusion.fused(body, faces, FUSION)
    faces["views"] = ["crop"]
    with pytest.raises(ValueError, match="views"):
        fusion.fused(body, faces, FUSION)


def test_face_report_sections_render(tmp_path):
    body, faces = _answers()
    folder = tmp_path / "face" / config.SHIP_FACE_GENDER
    folder.mkdir(parents=True)
    (folder / f"face-answers-{config.SHIP_FACE_DETECTOR}.json").write_text(json.dumps(faces))
    scores = {"accuracy": 0.9, "female": 0.9, "male": 0.9, "race:Middle Eastern": 0.88, "age:10-19": 0.8}
    scores |= {"sureShare": 0.8, "sureAccuracy": 0.97}
    report = {
        "candidate": config.SHIP_FACE_GENDER,
        "license": "MIT",
        "imageParameters": 8_000_000,
        "inputSize": 224,
        "crops": {"train": 10, "test": 5, "test-small": 4, "trainPersonFaces": 3},
        "metrics": {
            "torch/test": {"zeroShot": scores, "linear": scores},
            "ship/test": scores,
            "ship/test-small": scores,
        },
        "personCropsWithFace": {config.SHIP_FACE_DETECTOR: 0.5},
        "size": 9_000_000,
        "latencyMs": 7.5,
    }
    sets = {"Open Images": body}
    lines = face_report.sections({folder: report}, tmp_path, tmp_path / "parity.json", {}, sets, FUSION, "test")
    text = "\n".join(lines)
    assert "## Face path (decision 0043)" in text
    assert '"minFaceSize": 16.0' in text
    assert "| Middle Eastern | 88.0% | 88.0% |" in text
    assert "### Open Images person test crops: 4 of 6 have a usable face" in text
    assert "| body only | - | - |" in text
    assert "| 16-24 |" not in text and "| 24-32 | 4 | 75.0% | 50.0% |" in text
    assert f"| {config.SHIP_FACE_GENDER} | Open Images | 4 | 75.0% | 50.0% |" in text
    tables = [line for line in lines if line.startswith("|")]
    assert all(line.count("|") >= 3 for line in tables)


def test_face_notice_carries_the_full_apache_license():
    notice = face_report.notice()
    assert "MediaPipe BlazeFace" in notice
    assert "FairFace" in notice and "CC BY 4.0" in notice
    assert "TERMS AND CONDITIONS FOR USE, REPRODUCTION, AND DISTRIBUTION" in notice
    assert "END OF TERMS AND CONDITIONS" in notice


def test_choose_fusion_picks_the_lowest_cost(monkeypatch):
    body, faces = _answers()
    grid = {"minFaceSize": (16.0, 40.0), "faceSure": (0.9,), "bodySure": (0.8,)}
    monkeypatch.setattr(config, "FACE_FUSION_GRID", grid)
    settings, reason = face_report.choose_fusion({"Open Images": (body, faces)})
    # At 16 px the faces reveal a man and a woman (for the other target) whom the body keeps hidden; no wrong reveal.
    assert settings["minFaceSize"] == 16.0
    assert "lowest cost" in reason
    assert face_report.choose_fusion({})[0] == config.FACE_FUSION


def test_choose_fusion_weighs_a_wrong_reveal_as_ten_over_hides(monkeypatch):
    body, faces = _answers()
    # A sure face reads a woman with a weak body vote as a man, twice: a wrong reveal for the women target.
    faces["crops"][0]["faces"] = [_face(0.01), _face(0.01)]
    grid = {"minFaceSize": (16.0, 40.0), "faceSure": (0.9,), "bodySure": (0.8,)}
    monkeypatch.setattr(config, "FACE_FUSION_GRID", grid)
    settings, _ = face_report.choose_fusion({"Open Images": (body, faces)})
    assert settings["minFaceSize"] == 40.0
    with_faces = face_report.cost(fusion.fused(body, faces, {**FUSION, "minFaceSize": 16.0}))
    without = face_report.cost(body)
    assert with_faces[1] == without[1] + 1
    assert with_faces[0] > without[0]
