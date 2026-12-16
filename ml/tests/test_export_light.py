import json
import subprocess
import sys
from pathlib import Path

import numpy as np
import pytest

from eval import reveal
from export import config
from export.datasets import MAX_PER_IMAGE, choose_boxes, permissive_licenses, tags_for
from export.package import classifier_table, detector_table, reveal_section

WOMAN, MAN = "/m/03bt1vf", "/m/04yx4"


def _row(image: str, label: str, height: float = 0.5, occluded: str = "0", truncated: str = "0") -> dict:
    return {
        "ImageID": image,
        "LabelName": label,
        "YMin": "0.1",
        "YMax": str(0.1 + height),
        "IsOccluded": occluded,
        "IsTruncated": truncated,
    }


def test_config_choices_are_consistent():
    assert config.SHIP_CLASSIFIER in config.CANDIDATES
    assert config.SHIP_DETECTOR_SIZE in config.DETECTOR_SIZES
    assert config.SHIP_DETECTOR_PRECISION in config.DETECTOR_PRECISIONS
    assert config.SHIP_CLASSIFIER_HEAD in ("linear", "zero-shot", "shared")
    assert config.CLASSIFIER_PRECISION in config.CLASSIFIER_PRECISIONS
    assert config.DETECTOR_PRECISIONS.index("fp32") < config.DETECTOR_PRECISIONS.index("fp16")
    assert config.SCORE_THRESHOLD in config.REPORT_SCORE_THRESHOLDS
    assert all(c.source.startswith("https://") for c in config.CANDIDATES.values())
    assert all(c.notice for c in config.CANDIDATES.values())


def test_permissive_licenses_skip_noncommercial_and_noderivs():
    licenses = [
        {"id": 1, "name": "Attribution-NonCommercial-ShareAlike License"},
        {"id": 4, "name": "Attribution License"},
        {"id": 6, "name": "Attribution-NoDerivs License"},
        {"id": 7, "name": "No known copyright restrictions"},
    ]
    assert permissive_licenses(licenses) == {4, 7}


def test_tags_for_small_and_partial():
    assert tags_for(_row("a", WOMAN)) == []
    assert tags_for(_row("a", WOMAN, height=0.1)) == ["small"]
    assert tags_for(_row("a", WOMAN, truncated="1")) == ["partial"]


def test_choose_boxes_balances_classes_and_caps_per_image():
    rows = [_row("crowd", WOMAN) for _ in range(10)] + [_row(f"m{i}", MAN) for i in range(10)]
    rows += [_row(f"w{i}", WOMAN) for i in range(5)]
    chosen = choose_boxes(rows, per_class=4, rng=np.random.default_rng(0))
    women = [r for r in chosen if r["LabelName"] == WOMAN]
    men = [r for r in chosen if r["LabelName"] == MAN]
    assert len(women) == 4
    assert len(men) == 4
    assert sum(r["ImageID"] == "crowd" for r in chosen) <= MAX_PER_IMAGE


def test_report_tables_render():
    variant = {
        "size": 320,
        "precision": "int8",
        "bytes": 3_000_000,
        "ap50": 0.7,
        "ap50_95": 0.45,
        "atThreshold": {str(t): {"precision": 0.8, "recall": 0.6} for t in config.REPORT_SCORE_THRESHOLDS},
        "recallBySize": {"small": 0.2, "medium": 0.6, "large": float("nan")},
        "latencyMs": 12.3,
    }
    table = detector_table({"variants": [variant]})
    assert "| 320 | int8 | 3.0 | 70.0% |" in table[2]
    assert all(line.count("|") == table[0].count("|") for line in table)
    scores = {"accuracy": 0.8, "small": 0.7, "partial": 0.75}
    report = {
        "candidate": "tiny",
        "license": "MIT",
        "imageParameters": 8_000_000,
        "inputSize": 224,
        "metrics": {"torch": {"zeroShot": scores, "linear": scores}, "ship": scores},
        "sizes": {"gender": 9_000_000},
        "latencyMs": {"gender": 5.0},
    }
    table = classifier_table([report])
    assert "| tiny | MIT | 8.0 | 224 | 80.0% |" in table[2]
    assert all(line.count("|") == table[0].count("|") for line in table)


def test_reveal_section_reads_the_shipped_answers(tmp_path):
    assert reveal_section(tmp_path / "answers.json") == []
    views = [np.array([0.9, 0.05, 0.03]), np.array([0.8, 0.04, 0.02])]
    document = reveal.document(["female", "female", "male"], views, ["crop", "inset"])
    (tmp_path / "answers.json").write_text(json.dumps(document))
    section = reveal_section(tmp_path / "answers.json")
    assert section[1].startswith("## Reveal rule")
    assert "inset (5% trimmed per side)" in section[3]
    # One woman read as a sure man in both views: revealed by every rule.
    assert "| women | old: one answer >= 0.85 | 50.0% (1/2) | 0.0% (0/1) |" in section
    assert len(config.REVEAL_VOTE_THRESHOLDS) == 3
    assert sum(line.startswith("| women |") for line in section) == 1 + 2 * len(config.REVEAL_VOTE_THRESHOLDS)


def test_config_cli_lists_candidates_for_the_workflow_matrix():
    ml = Path(__file__).resolve().parents[1]
    out = subprocess.run(
        [sys.executable, "-m", "export.config", "--candidates"], cwd=ml, capture_output=True, text=True
    )
    assert json.loads(out.stdout) == sorted(config.CANDIDATES)


def test_face_config_choices_are_consistent(with_faces):
    pytest.importorskip("jsonschema")
    from ghadd_ml import contract

    assert config.SHIP_FACE_DETECTOR in config.FACE_DETECTORS
    assert config.SHIP_FACE_GENDER in config.FACE_GENDER_CANDIDATES
    assert set(config.FACE_GENDER_CANDIDATES) <= set(config.CANDIDATES)
    assert set(config.FACE_FUSION_GRID) <= set(config.FACE_FUSION)
    for name, model in config.FACE_DETECTORS.items():
        assert model.url.startswith("https://") and len(model.sha256) == 64
        fragment = config.face_detector_fragment(name)
        with_faces["faceDetector"] = {**fragment, "file": "face_detector.tflite", "sha256": "4" * 64, "size": 1}
        with_faces["faceGender"]["fusion"] = config.FACE_FUSION
        contract.validate(with_faces)


def test_config_cli_lists_face_candidates():
    ml = Path(__file__).resolve().parents[1]
    out = subprocess.run(
        [sys.executable, "-m", "export.config", "--face-candidates"], cwd=ml, capture_output=True, text=True
    )
    assert json.loads(out.stdout) == list(config.FACE_GENDER_CANDIDATES)
