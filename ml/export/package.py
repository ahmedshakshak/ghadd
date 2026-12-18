"""Assembles models.json, the chosen .tflite files, a NOTICE and a report.

python -m export.package --detector build/detector --classifiers build/classifier --out dist/models
"""

from __future__ import annotations

import argparse
import datetime as dt
import json
import os
import shutil
import traceback
from collections.abc import Callable
from pathlib import Path

from eval import child, early_reveal, reveal
from export import config, datasets, face_report
from ghadd_ml import contract

# The last run with every candidate (compare_candidates), kept for runs that measure only the shipped models.
EARLIER = Path(__file__).parent / "earlier-comparison.md"

NOTICE = """Ghadd detection models

detector.tflite: Ultralytics YOLO11n, exported to LiteRT.
  License: AGPL-3.0. Source: {detector_source}
  Copyright Ultralytics. https://github.com/ultralytics/ultralytics

gender.tflite: {classifier_name} image encoder, exported to LiteRT.
  License: {classifier_license}. Source: {classifier_source}
{classifier_notice}
Evaluation and head-training data:
  Open Images V7 by Google LLC. Annotations CC BY 4.0. Images listed as CC BY 2.0 by their Flickr authors.
  https://storage.googleapis.com/openimages/web/index.html
  COCO 2017 by the COCO Consortium. Annotations CC BY 4.0. Used for detector calibration and evaluation only.
"""


def entry(fragment: dict, path: Path) -> dict:
    return {**fragment, "file": path.name, "sha256": contract.sha256_file(path), "size": path.stat().st_size}


def pct(value: float) -> str:
    return "-" if value != value else f"{value:.1%}"


def detector_table(report: dict) -> list[str]:
    thresholds = config.REPORT_SCORE_THRESHOLDS
    lines = [
        "| Size | Precision | MB | AP50 | AP50-95 | "
        + " | ".join(f"P/R @{t}" for t in thresholds)
        + " | Recall S/M/L @"
        + f"{config.SCORE_THRESHOLD} | CPU ms |",
        "|" + " --- |" * (7 + len(thresholds)),
    ]
    for v in report["variants"]:
        pr = " | ".join(
            f"{pct(v['atThreshold'][str(t)]['precision'])} / {pct(v['atThreshold'][str(t)]['recall'])}"
            for t in thresholds
        )
        sizes = " / ".join(pct(v["recallBySize"][k]) for k in ("small", "medium", "large"))
        lines.append(
            f"| {v['size']} | {v['precision']} | {v['bytes'] / 1e6:.1f} | {pct(v['ap50'])} | {pct(v['ap50_95'])} | "
            f"{pr} | {sizes} | {v['latencyMs']:.1f} |"
        )
    return lines


def classifier_table(reports: list[dict]) -> list[str]:
    lines = [
        "| Candidate | License | Params (M) | Input | Zero-shot acc | Linear acc | Shipped file acc | "
        "Linear small / partial | MB | CPU ms |",
        "|" + " --- |" * 10,
    ]
    for r in sorted(reports, key=lambda r: r["imageParameters"]):
        torch_metrics = r["metrics"]["torch"]
        linear = torch_metrics["linear"]
        lines.append(
            f"| {r['candidate']} | {r['license']} | {r['imageParameters'] / 1e6:.1f} | {r['inputSize']} | "
            f"{pct(torch_metrics['zeroShot']['accuracy'])} | {pct(linear['accuracy'])} | "
            f"{pct(r['metrics']['ship']['accuracy'])} | {pct(linear['small'])} / {pct(linear['partial'])} | "
            f"{r['sizes']['gender'] / 1e6:.1f} | {r['latencyMs']['gender']:.1f} |"
        )
    return lines


def reveal_section(answers_file: Path) -> list[str]:
    """Wrong-reveal and over-hide rates of the reveal rules on the shipped classifier's answers (decision 0042)."""
    if not answers_file.is_file():
        return []
    answers = reveal.parse(json.loads(answers_file.read_text()))
    rows = reveal.rows(
        answers, config.REVEAL_OLD_THRESHOLD, config.REVEAL_VOTE_THRESHOLDS, target_vote=config.SHIELD_STICKY
    )
    return [
        "",
        f"## Reveal rule: {config.SHIP_CLASSIFIER} on the test crops (decisions 0042, 0044)",
        "",
        "Wrong reveal: people in the target whom the rule shows. Over-hide: other people it keeps hidden. "
        "Each crop is classified as cut and in more views: "
        + ", ".join(f"{name} ({-expand:.0%} trimmed per side)" for name, expand in config.REVEAL_VIEWS)
        + ". A trimmed view stands for a box a little off on the next capture. "
        + f"A target vote of {config.SHIELD_STICKY} or more hides for good (the default sensitivity, 0044).",
        "",
        *reveal.format_table(rows).splitlines(),
        "",
        f"Sensitivity (sticky-hide threshold, 0044), votes >= {config.SHIELD_VOTE} over the views. With "
        f"{len(answers.views)} views per person, two sure votes leave no view for a target vote, so the "
        "sensitivity cannot change these rates; it needs tracks with more captures.",
        "",
        *sticky_table(answers),
    ]


def sticky_table(answers: reveal.Answers) -> list[str]:
    lines = ["| Sensitivity | Target | Wrong reveal | Over-hide |", "| --- | --- | --- | --- |"]
    rule = f"votes >= {config.SHIELD_VOTE}, views {' + '.join(answers.views)}"
    for sticky in config.REVEAL_STICKY_THRESHOLDS:
        for target, name, rates in reveal.rows(answers, votes=(config.SHIELD_VOTE,), target_vote=sticky):
            if name == rule:
                lines.append(
                    f"| {sticky} | {target} | {pct(rates.wrong_reveal)} ({rates.wrong_reveals}/{rates.target_people}) "
                    f"| {pct(rates.over_hide)} ({rates.over_hides}/{rates.other_people}) |"
                )
    return lines


def guarded(title: str, build: Callable[[], list[str]]) -> list[str]:
    """A benchmark section, or a short note when it fails. Benchmarks must never block the models."""
    try:
        return build()
    except Exception as error:
        traceback.print_exc()
        return ["", f"## {title}", "", f"Not measured: `{type(error).__name__}: {error}`. See the package job log."]


def early_reveal_section(pairs: dict[str, tuple[reveal.Answers, dict]], settings: dict) -> list[str]:
    """Agreeing heads (candidate amendment of 0042) on each person-crop set with face answers."""
    if not pairs:
        return ["", f"## {early_reveal.TITLE}", "", "Not measured: no face answers in this run."]
    return early_reveal.section(
        {face_report.TITLES[name]: pair for name, pair in pairs.items()},
        settings,
        config.EARLY_REVEAL_THRESHOLDS,
        config.SHIELD_VOTE,
        config.APP_SENSITIVITY,
    )


def child_section(folder: Path) -> list[str]:
    """The child head benchmark from the child job (child.md), or a note when the job gave none."""
    path = folder / "child.md"
    if not path.is_file():
        return ["", f"## {child.TITLE}", "", "No result: the child job failed or did not run. See its log."]
    return ["", *path.read_text().strip("\n").splitlines()]


def retime(detector_dir: Path, detector_report: dict, classifiers: dict[Path, dict]) -> None:
    """Times every model again on this one machine, so rows compare fairly. Jobs on other runners vary a lot."""
    from export.litert import latency_ms

    for variant in detector_report["variants"]:
        variant["latencyMs"] = latency_ms(detector_dir / "variants" / variant["file"], runs=50)
    for folder, report in classifiers.items():
        report["latencyMs"]["gender"] = latency_ms(folder / "gender.tflite", runs=50)


def main() -> None:
    parser = argparse.ArgumentParser()
    parser.add_argument("--detector", type=Path, default=Path("build/detector"))
    parser.add_argument("--classifiers", type=Path, default=Path("build/classifier"))
    parser.add_argument("--out", type=Path, default=Path("dist/models"))
    parser.add_argument("--report", type=Path, default=Path("dist/models/report.md"))
    parser.add_argument("--faces", type=Path, default=Path("build/face"), help="face gender candidate folders")
    parser.add_argument("--face-data", type=Path, default=Path("data-faces"), help="face detectors and counts")
    parser.add_argument("--face-parity", type=Path, default=Path("build/face-parity.json"))
    parser.add_argument("--child", type=Path, default=Path("build/child"), help="child job output (benchmark only)")
    parser.add_argument("--time", action="store_true", help="time all models here (needs ai-edge-litert)")
    args = parser.parse_args()
    args.out.mkdir(parents=True, exist_ok=True)

    detector_report = json.loads((args.detector / "detector.json").read_text())
    detector = shutil.copyfile(args.detector / "detector.tflite", args.out / "detector.tflite")
    found = {path.parent: json.loads(path.read_text()) for path in sorted(args.classifiers.rglob("classifier.json"))}
    reports = list(found.values())
    faces = {path.parent: json.loads(path.read_text()) for path in sorted(args.faces.rglob("face.json"))}
    face_detectors = {
        name: args.face_data / "models" / f"{name}.tflite"
        for name in config.FACE_DETECTORS
        if (args.face_data / "models" / f"{name}.tflite").is_file()
    }
    face_ms: dict[str, float] = {}
    if args.time:
        retime(args.detector, detector_report, found)
        face_ms = face_report.retime(faces, face_detectors)
    folder, chosen = next((d, r) for d, r in found.items() if r["candidate"] == config.SHIP_CLASSIFIER)
    gender = shutil.copyfile(folder / "gender.tflite", args.out / "gender.tflite")

    document = {
        "version": 1,
        "created": dt.datetime.now(dt.UTC).strftime("%Y-%m-%dT%H:%M:%SZ"),
        "detector": entry(detector_report["contract"], Path(detector)),
        "genderClassifier": entry(chosen["contract"], Path(gender)),
    }
    face_folder, face_choice = next(
        ((d, r) for d, r in faces.items() if r["candidate"] == config.SHIP_FACE_GENDER), (None, None)
    )
    body_sets = face_report.body_sets(
        folder / "answers.json", chosen["contract"], folder / "gender.tflite", args.face_data / "portraits"
    )
    pairs = face_report.paired(body_sets, face_folder) if face_folder is not None else {}
    settings, reason = face_report.choose_fusion(pairs)
    ship_detector = face_detectors.get(config.SHIP_FACE_DETECTOR)
    shared_note = ""
    if face_choice is not None and ship_detector is not None:
        face_detector = shutil.copyfile(ship_detector, args.out / "face_detector.tflite")
        detector_fragment = config.face_detector_fragment(config.SHIP_FACE_DETECTOR)
        document["faceDetector"] = entry(detector_fragment, Path(face_detector))
        face_fragment = {**face_choice["contract"], "fusion": settings}
        if config.SHIP_FACE_GENDER == config.SHIP_CLASSIFIER:
            # One encoder file, two heads (decision 0043).
            document["faceGender"] = entry(face_fragment, Path(gender))
            if face_choice.get("encoderSha256") == document["genderClassifier"]["sha256"]:
                shared_note = "The face job's encoder export is byte-identical to gender.tflite."
            else:
                gap = face_report.encoder_agreement(
                    face_folder / "face_gender.tflite",
                    Path(gender),
                    face_fragment,
                    args.face_data / "fairface" / "test",
                )
                shared_note = (
                    "The face numbers come from the face job's own encoder export, which differs in bytes from "
                    "gender.tflite. On 200 FairFace test faces, the face head's P(female) differs by at most "
                    + ("-" if gap is None else f"{gap:.4f}")
                    + " between the two."
                )
        else:
            face_gender = shutil.copyfile(face_folder / "face_gender.tflite", args.out / "face_gender.tflite")
            document["faceGender"] = entry(face_fragment, Path(face_gender))
    if os.environ.get("GITHUB_SHA"):
        document["commit"] = os.environ["GITHUB_SHA"]
    contract.write(args.out, document)

    candidate = config.CANDIDATES[config.SHIP_CLASSIFIER]
    (args.out / "NOTICE.txt").write_text(
        NOTICE.format(
            detector_source=config.DETECTOR_WEIGHTS,
            classifier_name=config.SHIP_CLASSIFIER,
            classifier_license=candidate.license,
            classifier_source=candidate.source,
            classifier_notice="\n".join("  " + line for line in candidate.notice.splitlines()) + "\n",
        )
        + (face_report.notice() if "faceGender" in document else "")
    )

    lines = ["# Ghadd models", ""]
    lines += [
        f"Shipped: detector `{detector_report['ship']}`, classifier `{config.SHIP_CLASSIFIER}` "
        f"({config.SHIP_CLASSIFIER_HEAD}, {config.CLASSIFIER_PRECISION}).",
    ]
    # Benchmarks for review first, so the run summary shows them at the top. Neither changes models.json.
    lines += guarded(early_reveal.TITLE, lambda: early_reveal_section(pairs, settings))
    lines += guarded(child.TITLE, lambda: child_section(args.child))
    lines += [
        "",
        f"## Detector: persons in {datasets.COCO_EVAL_PERSON_IMAGES} COCO val2017 images, "
        f"plus {datasets.COCO_EVAL_EMPTY_IMAGES} without people",
        "",
        "CPU ms: LiteRT XNNPACK, 4 threads, median of 50 runs, all on one CI runner. "
        "Compare rows; do not quote as phone latency.",
        "",
    ]
    if chosen.get("embeddings") == "shipped file":
        lines += [
            "This run measured only the shipped models (no `compare_candidates`). The classifier's zero-shot and "
            "linear columns use the shipped file's embeddings. The last full comparison is at the end.",
            "",
        ]
    lines += detector_table(detector_report)
    lines += ["", "## Gender classifier: Open Images V7 test crops (Man / Woman)", ""]
    lines += classifier_table(reports)
    lines += ["", f"Train crops: {chosen['trainCrops']}. Test crops: {chosen['testCrops']}."]
    lines += reveal_section(folder / "answers.json")
    lines += face_report.sections(faces, args.face_data, args.face_parity, face_ms, body_sets, settings, reason)
    if shared_note:
        lines += ["", shared_note]
    if len(found) == 1 and EARLIER.is_file():
        lines += ["", EARLIER.read_text().rstrip()]
    lines += [""]
    args.report.write_text("\n".join(lines) + "\n")
    print("\n".join(lines))


if __name__ == "__main__":
    main()
