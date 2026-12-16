"""Assembles models.json, the chosen .tflite files, a NOTICE and a report.

python -m export.package --detector build/detector --classifiers build/classifier --out dist/models
"""

from __future__ import annotations

import argparse
import datetime as dt
import json
import os
import shutil
from pathlib import Path

from eval import fusion, reveal
from export import config, datasets
from ghadd_ml import contract

LICENSES = Path(__file__).parent / "licenses"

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

FACE_NOTICE = """
face_detector.tflite: MediaPipe BlazeFace ({detector_name}), unmodified.
  License: Apache-2.0. Source: {detector_source}
  Copyright Google LLC. Model card: {model_card}
  The full text of the Apache License 2.0 is at the end of this file.

face_gender.tflite: {face_name} image encoder with a linear head, exported to LiteRT.
  License: {face_license}. Source: {face_source}
{face_notice}
Face head training and evaluation data:
  FairFace by Kimmo Karkkainen and Jungseock Joo (WACV 2021), https://github.com/joojs/fairface.
  License: CC BY 4.0, https://creativecommons.org/licenses/by/4.0/. Changes: faces found and cropped with
  BlazeFace, some images shrunk. Only the trained head ships; no images do.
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
    rows = reveal.rows(answers, config.REVEAL_OLD_THRESHOLD, config.REVEAL_VOTE_THRESHOLDS)
    return [
        "",
        f"## Reveal rule: {config.SHIP_CLASSIFIER} on the test crops (decision 0042)",
        "",
        "Wrong reveal: people in the target whom the rule shows. Over-hide: other people it keeps hidden. "
        "Each crop is classified as cut and in more views: "
        + ", ".join(f"{name} ({-expand:.0%} trimmed per side)" for name, expand in config.REVEAL_VIEWS)
        + ". A trimmed view stands for a box a little off on the next capture.",
        "",
        *reveal.format_table(rows).splitlines(),
    ]


def retime(detector_dir: Path, detector_report: dict, classifiers: dict[Path, dict]) -> None:
    """Times every model again on this one machine, so rows compare fairly. Jobs on other runners vary a lot."""
    from export.litert import latency_ms

    for variant in detector_report["variants"]:
        variant["latencyMs"] = latency_ms(detector_dir / "variants" / variant["file"], runs=50)
    for folder, report in classifiers.items():
        report["latencyMs"]["gender"] = latency_ms(folder / "gender.tflite", runs=50)


def retime_faces(faces: dict[Path, dict], detectors: dict[str, Path]) -> dict[str, float]:
    """Times the face models on this machine. Returns the face detectors' times."""
    from export.litert import latency_ms

    for folder, report in faces.items():
        report["latencyMs"] = latency_ms(folder / "face_gender.tflite", runs=50)
    return {name: latency_ms(path, runs=50) for name, path in detectors.items()}


def face_notice() -> str:
    model = config.FACE_DETECTORS[config.SHIP_FACE_DETECTOR]
    candidate = config.CANDIDATES[config.SHIP_FACE_GENDER]
    notice = FACE_NOTICE.format(
        detector_name=config.SHIP_FACE_DETECTOR,
        detector_source=model.url,
        model_card=model.model_card,
        face_name=config.SHIP_FACE_GENDER,
        face_license=candidate.license,
        face_source=candidate.source,
        face_notice="\n".join("  " + line for line in candidate.notice.splitlines()) + "\n",
    )
    return notice + "\n" + "=" * 78 + "\n" + (LICENSES / "Apache-2.0.txt").read_text()


def face_detector_table(data: Path, parity_file: Path, latency: dict[str, float], faces: dict[Path, dict]) -> list[str]:
    detection_file = data / "fairface" / "detection.json"
    detection = json.loads(detection_file.read_text()) if detection_file.is_file() else {}
    parity = json.loads(parity_file.read_text()) if parity_file.is_file() else {}
    ship = next((r for r in faces.values() if r["candidate"] == config.SHIP_FACE_GENDER), None)
    lines = [
        "| Detector | Input | MB | FairFace found | FairFace small found | Person crops with a face | "
        "Median IoU with MediaPipe | CPU ms |",
        "|" + " --- |" * 8,
    ]
    for name, model in config.FACE_DETECTORS.items():
        found = []
        for split in ("test", "test-small"):
            counts = detection.get(split, {}).get(name)
            found.append(pct(counts["found"] / counts["images"]) if counts and counts["images"] else "-")
        crops = pct(ship["personCropsWithFace"].get(name, float("nan"))) if ship else "-"
        iou = parity.get(name, {}).get("medianIou")
        ms = latency.get(name)
        lines.append(
            f"| {name} | {model.input_size} | {model.size / 1e6:.2f} | {found[0]} | {found[1]} | {crops} | "
            f"{'-' if iou is None else f'{iou:.2f}'} | {'-' if ms is None else f'{ms:.2f}'} |"
        )
    return lines


def face_gender_table(faces: dict[Path, dict]) -> list[str]:
    lines = [
        "| Candidate | License | Params (M) | Input | Zero-shot | Linear | Shipped file | Small faces | "
        "Women / men | Middle Eastern | Sure answers (share, accuracy) | MB | CPU ms |",
        "|" + " --- |" * 13,
    ]
    for r in sorted(faces.values(), key=lambda r: r["imageParameters"]):
        torch_metrics = r["metrics"]["torch/test"]
        ship, small = r["metrics"]["ship/test"], r["metrics"]["ship/test-small"]
        lines.append(
            f"| {r['candidate']} | {r['license']} | {r['imageParameters'] / 1e6:.1f} | {r['inputSize']} | "
            f"{pct(torch_metrics['zeroShot']['accuracy'])} | {pct(torch_metrics['linear']['accuracy'])} | "
            f"{pct(ship['accuracy'])} | {pct(small['accuracy'])} | {pct(ship['female'])} / {pct(ship['male'])} | "
            f"{pct(ship.get('race:Middle Eastern', float('nan')))} | "
            f"{pct(ship['sureShare'])}, {pct(ship['sureAccuracy'])} | {r['size'] / 1e6:.1f} | {r['latencyMs']:.1f} |"
        )
    return lines


def face_groups_table(report: dict) -> list[str]:
    ship, small = report["metrics"]["ship/test"], report["metrics"]["ship/test-small"]
    groups = [k for k in ship if k.startswith(("race:", "age:"))]
    lines = ["| Group | Faces | Small faces |", "| --- | --- | --- |"]
    for key in groups:
        lines.append(f"| {key.split(':', 1)[1]} | {pct(ship[key])} | {pct(small.get(key, float('nan')))} |")
    return lines


def fusion_tables(body_file: Path, face_file: Path) -> list[str]:
    if not body_file.is_file() or not face_file.is_file():
        return []
    body = reveal.parse(json.loads(body_file.read_text()))
    faces = json.loads(face_file.read_text())
    coverage = fusion.face_coverage(body, faces, config.FACE_FUSION)
    combined = fusion.fused(body, faces, config.FACE_FUSION)
    lines = [
        "",
        f"### Person crops: {coverage['withFace']} of {coverage['crops']} have a usable face",
        "",
        "Usable: face score at least "
        f"{config.FACE_FUSION['minFaceScore']} and face side at least {config.FACE_FUSION['minFaceSize']:.0f} px.",
        "",
        "| Answer | Accuracy |",
        "| --- | --- |",
        f"| Face, on crops with a usable face | {pct(coverage['faceAccuracy'])} |",
        f"| Body, on the same crops | {pct(coverage['bodyAccuracySameCrops'])} |",
        f"| Body, on all crops | {pct(coverage['bodyAccuracyAll'])} |",
        "",
        f"### Reveal rule with the face path: fusion {json.dumps(config.FACE_FUSION)}",
        "",
        "Compare with the body-only table above. No answer (face and body disagree) carries no vote.",
        "",
        *reveal.format_table(
            reveal.rows(combined, config.REVEAL_OLD_THRESHOLD, config.REVEAL_VOTE_THRESHOLDS)
        ).splitlines(),
        "",
        "### Fusion settings, votes >= 0.92 over the views",
        "",
        "| faceSure | bodySure | Women: wrong reveal | Women: over-hide | Men: wrong reveal | Men: over-hide |",
        "| --- | --- | --- | --- | --- | --- |",
    ]
    rule = f"votes >= 0.92, views {' + '.join(body.views)}"
    settings = [(None, None)] + [
        (f, b) for f in config.FACE_FUSION_GRID["faceSure"] for b in config.FACE_FUSION_GRID["bodySure"]
    ]
    for face_sure, body_sure in settings:
        answers = (
            body
            if face_sure is None
            else fusion.fused(body, faces, {**config.FACE_FUSION, "faceSure": face_sure, "bodySure": body_sure})
        )
        table = {(target, r): rates for target, r, rates in reveal.rows(answers, votes=(0.92,))}
        cells = []
        for target in reveal.TARGETS:
            rates = table.get((target, rule))
            cells += ["-", "-"] if rates is None else [pct(rates.wrong_reveal), pct(rates.over_hide)]
        name = "body only" if face_sure is None else f"{face_sure}"
        lines.append(f"| {name} | {'-' if body_sure is None else body_sure} | " + " | ".join(cells) + " |")
    return lines


def face_sections(
    faces: dict[Path, dict], data: Path, parity: Path, latency: dict[str, float], body_answers: Path
) -> list[str]:
    if not faces:
        return []
    ship = next(((d, r) for d, r in faces.items() if r["candidate"] == config.SHIP_FACE_GENDER), None)
    lines = [
        "",
        "## Face path (decision 0043)",
        "",
        f"Shipped: face detector `{config.SHIP_FACE_DETECTOR}`, face gender `{config.SHIP_FACE_GENDER}` "
        f"(linear head, {config.CLASSIFIER_PRECISION}), face crop grown by {config.FACE_CROP_EXPAND:.0%} per side.",
        "",
        "### Face detectors",
        "",
        "FairFace: validation images, ages 10 and up; small: shrunk to a quarter. Person crops: the Open Images "
        "test crops above, face searched in the top square of each crop.",
        "",
        *face_detector_table(data, parity, latency, faces),
        "",
        "### Face gender: FairFace validation faces (cut with the shipped face detector)",
        "",
        *face_gender_table(faces),
    ]
    if ship is not None:
        folder, report = ship
        lines += [
            "",
            f"Train crops: {report['crops']['train']}. Test crops: {report['crops']['test']}, small "
            f"{report['crops']['test-small']}. Sure answers: at least {config.FACE_FUSION['faceSure']} for one label.",
            "",
            f"### {config.SHIP_FACE_GENDER} by group",
            "",
            *face_groups_table(report),
        ]
        lines += fusion_tables(body_answers, folder / f"face-answers-{config.SHIP_FACE_DETECTOR}.json")
    return lines


def main() -> None:
    parser = argparse.ArgumentParser()
    parser.add_argument("--detector", type=Path, default=Path("build/detector"))
    parser.add_argument("--classifiers", type=Path, default=Path("build/classifier"))
    parser.add_argument("--out", type=Path, default=Path("dist/models"))
    parser.add_argument("--report", type=Path, default=Path("dist/models/report.md"))
    parser.add_argument("--faces", type=Path, default=Path("build/face"), help="face gender candidate folders")
    parser.add_argument("--face-data", type=Path, default=Path("data-faces"), help="face detectors and counts")
    parser.add_argument("--face-parity", type=Path, default=Path("build/face-parity.json"))
    parser.add_argument("--time", action="store_true", help="time all models here (needs ai-edge-litert)")
    args = parser.parse_args()
    args.out.mkdir(parents=True, exist_ok=True)

    detector_report = json.loads((args.detector / "detector.json").read_text())
    detector = shutil.copyfile(args.detector / "detector.tflite", args.out / "detector.tflite")
    found = {path.parent: json.loads(path.read_text()) for path in sorted(args.classifiers.glob("*/classifier.json"))}
    reports = list(found.values())
    faces = {path.parent: json.loads(path.read_text()) for path in sorted(args.faces.glob("*/face.json"))}
    face_detectors = {
        name: args.face_data / "models" / f"{name}.tflite"
        for name in config.FACE_DETECTORS
        if (args.face_data / "models" / f"{name}.tflite").is_file()
    }
    face_ms: dict[str, float] = {}
    if args.time:
        retime(args.detector, detector_report, found)
        face_ms = retime_faces(faces, face_detectors)
    folder, chosen = next((d, r) for d, r in found.items() if r["candidate"] == config.SHIP_CLASSIFIER)
    gender = shutil.copyfile(folder / "gender.tflite", args.out / "gender.tflite")

    document = {
        "version": 1,
        "created": dt.datetime.now(dt.UTC).strftime("%Y-%m-%dT%H:%M:%SZ"),
        "detector": entry(detector_report["contract"], Path(detector)),
        "genderClassifier": entry(chosen["contract"], Path(gender)),
    }
    face_folder, face_report = next(
        ((d, r) for d, r in faces.items() if r["candidate"] == config.SHIP_FACE_GENDER), (None, None)
    )
    ship_detector = face_detectors.get(config.SHIP_FACE_DETECTOR)
    if face_report is not None and ship_detector is not None:
        face_detector = shutil.copyfile(ship_detector, args.out / "face_detector.tflite")
        face_gender = shutil.copyfile(face_folder / "face_gender.tflite", args.out / "face_gender.tflite")
        detector_fragment = config.face_detector_fragment(config.SHIP_FACE_DETECTOR)
        document["faceDetector"] = entry(detector_fragment, Path(face_detector))
        document["faceGender"] = entry(face_report["contract"], Path(face_gender))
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
        + (face_notice() if "faceGender" in document else "")
    )

    lines = ["# Ghadd models", ""]
    lines += [
        f"Shipped: detector `{detector_report['ship']}`, classifier `{config.SHIP_CLASSIFIER}` "
        f"({config.SHIP_CLASSIFIER_HEAD}, {config.CLASSIFIER_PRECISION}).",
        "",
        f"## Detector: persons in {datasets.COCO_EVAL_PERSON_IMAGES} COCO val2017 images, "
        f"plus {datasets.COCO_EVAL_EMPTY_IMAGES} without people",
        "",
        "CPU ms: LiteRT XNNPACK, 4 threads, median of 50 runs, all on one CI runner. "
        "Compare rows; do not quote as phone latency.",
        "",
    ]
    lines += detector_table(detector_report)
    lines += ["", "## Gender classifier: Open Images V7 test crops (Man / Woman)", ""]
    lines += classifier_table(reports)
    lines += ["", f"Train crops: {chosen['trainCrops']}. Test crops: {chosen['testCrops']}."]
    lines += reveal_section(folder / "answers.json")
    lines += face_sections(faces, args.face_data, args.face_parity, face_ms, folder / "answers.json")
    lines += [""]
    args.report.write_text("\n".join(lines) + "\n")
    print("\n".join(lines))


if __name__ == "__main__":
    main()
