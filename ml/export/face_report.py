"""The face path parts of report.md and NOTICE.txt (decision 0043). Used by export.package."""

from __future__ import annotations

import json
from pathlib import Path

import numpy as np
from PIL import Image

from eval import fusion, reveal
from export import config
from export.datasets import load_crops
from ghadd_ml.boxes import crop, letterbox

LICENSES = Path(__file__).parent / "licenses"
VOTE = config.SHIELD_VOTE

NOTICE = """
face_detector.tflite: MediaPipe BlazeFace ({detector_name}), unmodified.
  License: Apache-2.0. Source: {detector_source}
  Copyright Google LLC. Model card: {model_card}
  The full text of the Apache License 2.0 is at the end of this file.

{face_model}
Face head training and evaluation data:
  FairFace by Kimmo Karkkainen and Jungseock Joo (WACV 2021), https://github.com/joojs/fairface.
  License: CC BY 4.0, https://creativecommons.org/licenses/by/4.0/. Changes: faces found and cropped with
  BlazeFace, some images shrunk. Only the trained head ships; no images do.
  Open Images V7 person crops (see above) also train the face head.
"""


def pct(value: float) -> str:
    return "-" if value != value else f"{value:.1%}"


def notice() -> str:
    model = config.FACE_DETECTORS[config.SHIP_FACE_DETECTOR]
    candidate = config.CANDIDATES[config.SHIP_FACE_GENDER]
    if config.SHIP_FACE_GENDER == config.SHIP_CLASSIFIER:
        face_model = (
            "Face gender: gender.tflite (above) again, with a second linear head in models.json (faceGender.head).\n"
        )
    else:
        face_model = (
            f"face_gender.tflite: {config.SHIP_FACE_GENDER} image encoder, exported to LiteRT; linear head in "
            f"models.json.\n  License: {candidate.license}. Source: {candidate.source}\n"
            + "\n".join("  " + line for line in candidate.notice.splitlines())
            + "\n"
        )
    text = NOTICE.format(
        detector_name=config.SHIP_FACE_DETECTOR,
        detector_source=model.url,
        model_card=model.model_card,
        face_model=face_model,
    )
    return text + "\n" + "=" * 78 + "\n" + (LICENSES / "Apache-2.0.txt").read_text()


def retime(faces: dict[Path, dict], detectors: dict[str, Path]) -> dict[str, float]:
    """Times the face models on this machine. Returns the face detectors' times."""
    from export.litert import latency_ms

    for folder, report in faces.items():
        report["latencyMs"] = latency_ms(folder / "face_gender.tflite", runs=50)
    return {name: latency_ms(path, runs=50) for name, path in detectors.items()}


def detector_table(data: Path, parity_file: Path, latency: dict[str, float], ship: dict | None) -> list[str]:
    detection_file = data / "fairface" / "detection.json"
    detection = json.loads(detection_file.read_text()) if detection_file.is_file() else {}
    parity = json.loads(parity_file.read_text()) if parity_file.is_file() else {}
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


def gender_table(faces: dict[Path, dict]) -> list[str]:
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


def groups_table(report: dict) -> list[str]:
    ship, small = report["metrics"]["ship/test"], report["metrics"]["ship/test-small"]
    groups = [k for k in ship if k.startswith(("race:", "age:"))]
    lines = ["| Group | Faces | Small faces |", "| --- | --- | --- |"]
    for key in groups:
        lines.append(f"| {key.split(':', 1)[1]} | {pct(ship[key])} | {pct(small.get(key, float('nan')))} |")
    return lines


def size_table(body: reveal.Answers, faces: dict, settings: dict) -> list[str]:
    """Face and body accuracy on view 0 by face size, for faces at or above the minimum score."""
    matrix = fusion.face_matrix(body, faces)
    women = body.gender == "female"
    edges = (*config.FACE_SIZE_BUCKETS, float("inf"))
    lines = ["| Face side (px) | Crops | Face accuracy | Body accuracy |", "| --- | --- | --- | --- |"]
    for low, high in zip((0, *edges[:-1]), edges, strict=True):
        rows = [
            i
            for i, row in enumerate(matrix)
            if row[0] is not None and row[0].score >= settings["minFaceScore"] and low <= row[0].size < high
        ]
        if not rows:
            continue
        face = np.mean([(matrix[i][0].female >= 0.5) == women[i] for i in rows])
        body_right = np.mean([(body.female[i, 0] >= 0.5) == women[i] for i in rows])
        label = f"{low}+" if high == float("inf") else f"{low}-{high}"
        lines.append(f"| {label} | {len(rows)} | {pct(float(face))} | {pct(float(body_right))} |")
    return lines


def _votes(answers: reveal.Answers) -> dict[str, reveal.Rates]:
    """Rates per target for the shield's rule: votes >= VOTE over the views, sticky hide at SHIELD_STICKY."""
    rule = f"votes >= {VOTE}, views {' + '.join(answers.views)}"
    found = reveal.rows(answers, votes=(VOTE,), target_vote=config.SHIELD_STICKY)
    return {target: rates for target, r, rates in found if r == rule}


def _rates(answers: reveal.Answers) -> list[str]:
    votes = _votes(answers)
    cells = []
    for target in reveal.TARGETS:
        rates = votes.get(target)
        cells += ["-", "-"] if rates is None else [pct(rates.wrong_reveal), pct(rates.over_hide)]
    return cells


def grid_settings(base: dict) -> list[dict]:
    grid = config.FACE_FUSION_GRID
    return [
        {**base, "minFaceSize": size, "faceSure": face_sure, "bodySure": body_sure}
        for size in grid["minFaceSize"]
        for face_sure in grid["faceSure"]
        for body_sure in grid["bodySure"]
    ]


def cost(answers: reveal.Answers) -> tuple[int, int, int]:
    """(cost, wrong reveals, over-hides) of the shield's rule, summed over both targets."""
    votes = _votes(answers).values()
    wrong = sum(r.wrong_reveals for r in votes)
    over = sum(r.over_hides for r in votes)
    return config.WRONG_REVEAL_WEIGHT * wrong + over, wrong, over


def choose_fusion(sets: dict[str, tuple[reveal.Answers, dict]]) -> tuple[dict, str]:
    """The shipped fusion settings: the grid row with the lowest cost (config.WRONG_REVEAL_WEIGHT x wrong reveals
    + over-hides, both targets, all sets). Ties go to the stricter row (larger faces, surer faces, a lower bar for
    a strong body). No sets: config.FACE_FUSION."""
    if not sets:
        return dict(config.FACE_FUSION), "no evaluation sets; config default"
    body = [cost(b) for b, _ in sets.values()]
    best, best_key, best_cost = None, None, None
    for settings in grid_settings(config.FACE_FUSION):
        totals = [cost(fusion.fused(b, faces, settings)) for b, faces in sets.values()]
        total = tuple(sum(c[k] for c in totals) for k in range(3))
        key = (total[0], -settings["minFaceSize"], -settings["faceSure"], settings["bodySure"])
        if best_key is None or key < best_key:
            best, best_key, best_cost = settings, key, total
    base = tuple(sum(c[k] for c in body) for k in range(3))
    reason = (
        f"lowest cost {config.WRONG_REVEAL_WEIGHT} x wrong reveals + over-hides over both sets and targets: "
        f"{best_cost[0]} ({best_cost[1]} wrong reveals, {best_cost[2]} over-hides) against {base[0]} for the body "
        f"alone ({base[1]}, {base[2]})"
    )
    return best, reason


def grid_table(body: reveal.Answers, faces: dict) -> list[str]:
    lines = [
        "| minFaceSize | faceSure | bodySure | Women: wrong reveal | Women: over-hide | Men: wrong reveal | "
        "Men: over-hide | Cost |",
        "|" + " --- |" * 8,
        "| body only | - | - | " + " | ".join(_rates(body)) + f" | {cost(body)[0]} |",
    ]
    for settings in grid_settings(config.FACE_FUSION):
        combined = fusion.fused(body, faces, settings)
        lines.append(
            f"| {settings['minFaceSize']:.0f} | {settings['faceSure']} | {settings['bodySure']} | "
            + " | ".join(_rates(combined))
            + f" | {cost(combined)[0]} |"
        )
    return lines


def fusion_section(title: str, body: reveal.Answers, faces: dict, settings: dict) -> list[str]:
    coverage = fusion.face_coverage(body, faces, settings)
    combined = fusion.fused(body, faces, settings)
    return [
        "",
        f"### {title}: {coverage['withFace']} of {coverage['crops']} have a usable face",
        "",
        f"Usable: face score at least {settings['minFaceScore']} and face side at least "
        f"{settings['minFaceSize']:.0f} px.",
        "",
        "| Answer | Accuracy |",
        "| --- | --- |",
        f"| Face, on crops with a usable face | {pct(coverage['faceAccuracy'])} |",
        f"| Body, on the same crops | {pct(coverage['bodyAccuracySameCrops'])} |",
        f"| Body, on all crops | {pct(coverage['bodyAccuracyAll'])} |",
        "",
        *size_table(body, faces, settings),
        "",
        f"Reveal rule with the face path, fusion {json.dumps(settings)}, sensitivity {config.SHIELD_STICKY}. "
        "No answer (face and body disagree) carries no vote.",
        "",
        *reveal.format_table(
            reveal.rows(
                combined,
                config.REVEAL_OLD_THRESHOLD,
                config.REVEAL_VOTE_THRESHOLDS,
                target_vote=config.SHIELD_STICKY,
            )
        ).splitlines(),
        "",
        f"Fusion settings, votes >= {VOTE} over the views, sensitivity {config.SHIELD_STICKY}. Cost: "
        f"{config.WRONG_REVEAL_WEIGHT} x wrong reveals + over-hides, both targets:",
        "",
        *grid_table(body, faces),
    ]


def candidate_table(faces: dict[Path, dict], sets: dict[str, reveal.Answers], settings: dict) -> list[str]:
    """Each face gender candidate with the shipped fusion settings, per person-crop set."""
    lines = [
        "| Candidate | Crops | Usable faces | Face accuracy | Body accuracy, same crops | Women: wrong reveal | "
        "Women: over-hide | Men: wrong reveal | Men: over-hide |",
        "|" + " --- |" * 9,
    ]
    for folder, report in sorted(faces.items(), key=lambda item: item[1]["imageParameters"]):
        for name, body in sets.items():
            path = folder / answers_file(name)
            if not path.is_file():
                continue
            doc = json.loads(path.read_text())
            coverage = fusion.face_coverage(body, doc, settings)
            cells = _rates(fusion.fused(body, doc, settings))
            lines.append(
                f"| {report['candidate']} | {name} | {coverage['withFace']} | {pct(coverage['faceAccuracy'])} | "
                f"{pct(coverage['bodyAccuracySameCrops'])} | " + " | ".join(cells) + " |"
            )
    for name, body in sets.items():
        lines.append(f"| body only | {name} | - | - | - | " + " | ".join(_rates(body)) + " |")
    return lines


def answers_file(name: str) -> str:
    return "face-answers-portraits.json" if name == "portraits" else f"face-answers-{config.SHIP_FACE_DETECTOR}.json"


def portrait_body_answers(classifier: dict, encoder: Path, portraits: Path) -> reveal.Answers | None:
    """The shipped body classifier's P(female) on the portraits, in the views of answers.json."""
    from ghadd_ml.shield import Shield, tflite_runner

    if not (portraits / "crops.json").is_file() or not encoder.is_file():
        return None
    shield = Shield({"genderClassifier": classifier}, detect=None, classify=tflite_runner(encoder))
    views = [("crop", 0.0), *config.REVEAL_VIEWS]
    entries = load_crops(portraits)
    columns: list[list[float]] = [[] for _ in views]
    for entry in entries:
        with Image.open(portraits / entry["file"]) as opened:
            image = opened.convert("RGB")
        for k, (_, expand) in enumerate(views):
            view = crop(image, [0, 0, image.width, image.height], expand) if expand else image
            columns[k].append(shield.female(view))
    document = reveal.document([e["gender"] for e in entries], [np.array(c) for c in columns], [n for n, _ in views])
    return reveal.parse(document)


def encoder_agreement(face_encoder: Path, shipped: Path, spec: dict, faces: Path, limit: int = 200) -> float | None:
    """Largest P(female) difference, with the face head, between the face job's encoder export and the shipped
    gender.tflite on FairFace test faces. The two exports may differ in bytes; this checks they agree in use."""
    from ghadd_ml.gender import female_probability
    from ghadd_ml.shield import tflite_runner
    from ghadd_ml.tensors import to_input

    if not face_encoder.is_file() or not shipped.is_file() or not (faces / "crops.json").is_file():
        return None
    first, second = tflite_runner(face_encoder), tflite_runner(shipped)
    gap = 0.0
    for entry in load_crops(faces)[:limit]:
        with Image.open(faces / entry["file"]) as opened:
            square, _ = letterbox(opened.convert("RGB"), spec["inputSize"], tuple(spec["resize"]["padColor"]))
        tensor = to_input(square, spec["normalize"]["mean"], spec["normalize"]["std"], spec["layout"])
        a = female_probability(first(tensor), spec)[0]
        b = female_probability(second(tensor), spec)[0]
        gap = max(gap, abs(float(a) - float(b)))
    return gap


def body_sets(answers: Path, classifier: dict, encoder: Path, portraits: Path) -> dict[str, reveal.Answers]:
    """Body answers per person-crop set: Open Images (from export.classifier) and the portraits."""
    sets: dict[str, reveal.Answers] = {}
    if answers.is_file():
        sets["Open Images"] = reveal.parse(json.loads(answers.read_text()))
    found = portrait_body_answers(classifier, encoder, portraits)
    if found is not None:
        sets["portraits"] = found
    return sets


def paired(sets: dict[str, reveal.Answers], folder: Path) -> dict[str, tuple[reveal.Answers, dict]]:
    """Body answers with the face answers of one candidate folder, per set."""
    pairs = {}
    for name, body in sets.items():
        path = folder / answers_file(name)
        if path.is_file():
            pairs[name] = (body, json.loads(path.read_text()))
    return pairs


TITLES = {
    "Open Images": "Open Images person test crops",
    "portraits": "FairFace portraits (whole image as the person box)",
}


def sections(
    faces: dict[Path, dict],
    data: Path,
    parity: Path,
    latency: dict[str, float],
    sets: dict[str, reveal.Answers],
    settings: dict,
    reason: str,
) -> list[str]:
    if not faces:
        return []
    ship = next(((d, r) for d, r in faces.items() if r["candidate"] == config.SHIP_FACE_GENDER), None)
    shared = config.SHIP_FACE_GENDER == config.SHIP_CLASSIFIER
    lines = [
        "",
        "## Face path (decision 0043)",
        "",
        f"Shipped: face detector `{config.SHIP_FACE_DETECTOR}`, face gender `{config.SHIP_FACE_GENDER}` "
        f"(linear head in models.json, {config.CLASSIFIER_PRECISION}"
        + ("; the same encoder file as the body classifier" if shared else "")
        + f"), face crop grown by {config.FACE_CROP_EXPAND:.0%} per side.",
        "",
        f"Fusion shipped in models.json: `{json.dumps(settings)}` ({reason}).",
        "",
        "### Face detectors",
        "",
        "FairFace: validation images, ages 10 and up; small: shrunk to a quarter. Person crops: the Open Images "
        "test crops above, face searched in the top square of each crop.",
        "",
        *detector_table(data, parity, latency, ship[1] if ship else None),
        "",
        "### Face gender: FairFace validation faces (cut with the shipped face detector)",
        "",
        "MB and CPU ms are the encoder's, per face crop.",
        "",
        *gender_table(faces),
    ]
    if ship is None:
        return lines
    folder, report = ship
    crops = report["crops"]
    lines += [
        "",
        f"Train: {crops['train']} FairFace faces and {crops.get('trainPersonFaces', 0)} faces from Open Images "
        f"person train crops. Test: {crops['test']} faces, small {crops['test-small']}. Sure answers: at least "
        "0.9 for one label.",
        "",
        f"### {config.SHIP_FACE_GENDER} by group",
        "",
        *groups_table(report),
    ]
    for name, (body, doc) in paired(sets, folder).items():
        lines += fusion_section(TITLES[name], body, doc, settings)
    if sets:
        lines += [
            "",
            "### Face gender candidates with the shipped fusion settings",
            "",
            *candidate_table(faces, sets, settings),
        ]
    return lines
