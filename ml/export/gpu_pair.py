"""The GPU pair (decision 0056): a second encoder file that phone GPUs run, with its own body and face heads.

Used by export.package. export.classifier, export.face_gender and export.variants write the logits it reads.

- Calibration: each GPU head trains with the default head's L2 strength (export.variants). Then its logits are
  multiplied by a factor of 1 or less, chosen on validation answers.
- Gate: on the test sets, the calibrated pair may not make more sure errors than the default pair.
- The `gpu` section of models.json and its part of report.md.

Needs numpy only.
"""

from __future__ import annotations

import json
from dataclasses import dataclass, field
from pathlib import Path

import numpy as np

from export import config
from export.variants_report import SET_TITLES, SETS, answer_stats, pct
from ghadd_ml.linear import sigmoid

HEAD_OF_SET = {"body": "body", "face": "face", "face_small": "face"}
SURE_LINE = {"body": "bodySure", "face": "faceSure"}  # each head's own line in `fusion`
LOGITS = "logits.npz"


@dataclass(frozen=True)
class HeadAnswers:
    """One head on one set of crops: its logit of "female", the true label and the crop id, per crop."""

    logits: np.ndarray
    women: np.ndarray
    ids: np.ndarray


def crop_ids(prefix: str, entries: list[dict]) -> list[str]:
    return [f"{prefix}/{entry['file']}" for entry in entries]


def save_logits(path: Path, **sets: HeadAnswers) -> None:
    arrays: dict[str, np.ndarray] = {}
    for name, found in sets.items():
        arrays[name] = np.asarray(found.logits, dtype=np.float64)
        arrays[f"{name}_women"] = np.asarray(found.women, dtype=bool)
        arrays[f"{name}_ids"] = np.asarray(found.ids, dtype=str)
    np.savez_compressed(path, **arrays)


def load_logits(path: Path) -> dict[str, HeadAnswers]:
    with np.load(path) as stored:
        names = [key for key in stored.files if not key.endswith(("_women", "_ids"))]
        return {name: HeadAnswers(stored[name], stored[f"{name}_women"], stored[f"{name}_ids"]) for name in names}


def load_default(classifier: Path, face: Path | None) -> dict[str, HeadAnswers]:
    """The default pair's logits: the body head's from the classifier job, the face head's from the face job."""
    found: dict[str, HeadAnswers] = {}
    for folder in (classifier, face):
        if folder is not None and (folder / LOGITS).is_file():
            found.update(load_logits(folder / LOGITS))
    return found


def sure_errors(logits: np.ndarray, women: np.ndarray, line: float) -> np.ndarray:
    """True where the answer gives the opposite label at `line` or more."""
    female = sigmoid(logits)
    return np.where(women, 1.0 - female >= line, female >= line)


def paired(own: HeadAnswers, default: HeadAnswers) -> tuple[np.ndarray, np.ndarray, np.ndarray]:
    """Both heads' logits on the crops both answered, and those crops' labels."""
    position = {crop: i for i, crop in enumerate(np.asarray(default.ids).tolist())}
    found = [(i, position[crop]) for i, crop in enumerate(np.asarray(own.ids).tolist()) if crop in position]
    mine, theirs = [i for i, _ in found], [j for _, j in found]
    women = np.asarray(own.women)[mine]
    if not found or not np.array_equal(women, np.asarray(default.women)[theirs]):
        raise ValueError("the two pairs' validation answers do not match")
    return np.asarray(own.logits)[mine], np.asarray(default.logits)[theirs], women


def choose_scale(
    own: np.ndarray, default: np.ndarray, women: np.ndarray, lines: tuple[float, ...], draw: int, seed: int = 0
) -> tuple[float | None, list[dict]]:
    """The largest factor in config.GPU_SCALES that passes on validation answers, and every factor tried.

    A factor passes when the scaled head makes no more sure errors than the default head, at each line, in at
    least config.GPU_CONFIDENCE of config.GPU_DRAWS random draws of `draw` crops (the size of the test set).
    None when no factor passes.
    """
    picks = np.random.default_rng(seed).integers(0, len(women), size=(config.GPU_DRAWS, draw))
    limits = [sure_errors(default, women, line)[picks].sum(axis=1) for line in lines]
    tried = []
    for scale in config.GPU_SCALES:
        errors = [sure_errors(scale * own, women, line) for line in lines]
        within = [found[picks].sum(axis=1) <= limit for found, limit in zip(errors, limits, strict=True)]
        passed = float(np.all(within, axis=0).mean())
        tried.append({"scale": scale, "errors": [int(found.sum()) for found in errors], "passed": passed})
        if passed >= config.GPU_CONFIDENCE:
            return scale, tried
    return None, tried


def scaled_head(head: dict, scale: float) -> dict:
    """The models.json head with its logits multiplied by `scale`."""
    return {"weights": [round(w * scale, 7) for w in head["weights"]], "bias": round(head["bias"] * scale, 7)}


def head_lines(fusion: dict) -> dict[str, tuple[float, ...]]:
    """The lines each head is checked at: the shield's vote line and the head's own sure line."""
    return {head: tuple(dict.fromkeys((config.SHIELD_VOTE, fusion[key]))) for head, key in SURE_LINE.items()}


def gate_rows(
    default: dict[str, HeadAnswers], gpu: dict[str, HeadAnswers], scales: dict[str, float], fusion: dict
) -> list[dict]:
    """Sure errors per test set and line: the default pair, the GPU pair before and after calibration."""
    lines = head_lines(fusion)
    rows = []
    for name in SETS:
        head = HEAD_OF_SET[name]
        base, own = default[name], gpu[name]
        for line in lines[head]:
            rows.append(
                {
                    "set": name,
                    "line": line,
                    "default": int(sure_errors(base.logits, base.women, line).sum()),
                    "before": int(sure_errors(own.logits, own.women, line).sum()),
                    "after": int(sure_errors(scales[head] * own.logits, own.women, line).sum()),
                }
            )
    return rows


def gate_failures(rows: list[dict]) -> list[str]:
    return [
        f"{SET_TITLES[row['set']].lower()} set at {row['line']}: {row['after']} sure errors, default {row['default']}"
        for row in rows
        if row["after"] > row["default"]
    ]


def fragment(default: dict, variant: dict, head: dict, scale: float) -> dict:
    """A `gpu` entry without file, sha256 and size: the default entry's fields, the GPU file's input and its
    calibrated head."""
    note = f"GPU file: plain ops, float16 weights; head logits scaled by {scale} (decision 0056)"
    return {
        **default,
        **variant["spec"],
        "name": f"{default['name']}-{variant['variant']}",
        "weights": "; ".join(part for part in (default.get("weights"), note) if part),
        "precision": variant["precision"],
        "inputType": variant["io"]["input"],
        "head": scaled_head(head, scale),
    }


@dataclass
class Result:
    section: dict | None = None  # the `gpu` entries without file, sha256 and size; None: not shipped
    file: Path | None = None  # the encoder file to ship
    reason: str = ""  # why the pair does not ship
    numbers: dict = field(default_factory=dict)
    lines: list[str] = field(default_factory=list)  # the report.md section


def build(folder: Path, body: dict, face: dict, default: dict[str, HeadAnswers], default_size: int) -> Result:
    """The GPU pair from the export.variants folder of config.SHIP_GPU_VARIANT.

    body, face: the default pair's models.json entries; `face` carries the shipped fusion, which the GPU pair
    takes over. default: the default pair's logits. default_size: bytes of gender.tflite.
    """
    result = Result()
    numbers = result.numbers
    try:
        variant, gpu = _load(folder, body, default)
        path = folder / variant["file"]
        numbers.update(file=path.name, size=path.stat().st_size, defaultSize=default_size)
        fusion = face["fusion"]
        lines = head_lines(fusion)
        scales: dict[str, float | None] = {}
        numbers["calibration"] = {}
        for head in SURE_LINE:
            own, base, women = paired(gpu[f"{head}_validation"], default[f"{head}_validation"])
            scale, tried = choose_scale(own, base, women, lines[head], draw=len(default[head].women))
            numbers["calibration"][head] = {
                "lines": list(lines[head]),
                "crops": len(women),
                "default": [int(sure_errors(base, women, line).sum()) for line in lines[head]],
                "scale": scale,
                "tried": tried,
            }
            scales[head] = scale
        missing = [head for head, scale in scales.items() if scale is None]
        if missing:
            heads = " and ".join(missing)
            raise ValueError(f"no factor down to {config.GPU_SCALES[-1]} passes on the {heads} validation answers")
        numbers["sets"] = {
            name: {
                "default": answer_stats(sigmoid(default[name].logits), default[name].women),
                "before": answer_stats(sigmoid(gpu[name].logits), gpu[name].women),
                "after": answer_stats(sigmoid(scales[HEAD_OF_SET[name]] * gpu[name].logits), gpu[name].women),
            }
            for name in SETS
        }
        numbers["gate"] = gate_rows(default, gpu, scales, fusion)
        failed = gate_failures(numbers["gate"])
        if failed:
            raise ValueError("the gate fails on the " + "; the ".join(failed))
        result.file = path
        result.section = {
            "genderClassifier": fragment(body, variant, variant["heads"]["body"], scales["body"]),
            "faceGender": fragment(face, variant, variant["heads"]["face"], scales["face"]),
        }
    except (OSError, KeyError, ValueError) as error:
        result.reason = str(error) if isinstance(error, ValueError) else f"{type(error).__name__}: {error}"
    result.lines = section_lines(result)
    return result


def _load(folder: Path, body: dict, default: dict[str, HeadAnswers]) -> tuple[dict, dict[str, HeadAnswers]]:
    name = config.SHIP_GPU_VARIANT
    if not (folder / "variant.json").is_file():
        raise ValueError(f"this run has no export of {name}")
    variant = json.loads((folder / "variant.json").read_text())
    if variant.get("error"):
        raise ValueError(f"the export of {name} failed: {variant['error']}")
    if not (folder / LOGITS).is_file() or not (folder / variant["file"]).is_file():
        raise ValueError(f"the export of {name} is incomplete")
    gpu = load_logits(folder / LOGITS)
    needed = {*SETS, *(f"{head}_validation" for head in SURE_LINE)}
    if not needed <= set(default) or not needed <= set(gpu):
        raise ValueError("logits of the default pair or the GPU pair are missing")
    io = variant["io"]
    if io["input"] != "float32" or io["outputShape"] != [1, body["output"]["dim"]]:
        raise ValueError(f"{variant['file']} does not take float32 input or give the default embedding size")
    return variant, gpu


def section_lines(result: Result) -> list[str]:
    numbers = result.numbers
    lines = [
        "",
        "## GPU pair (decision 0056)",
        "",
        f"`{config.GPU_CLASSIFIER_FILE}` is the shipped encoder with plain ops and float16 weights. Phone GPUs run "
        "it. They refuse the int8 weights of `gender.tflite`. models.json lists it under `gpu`, with its own body "
        "and face heads. The app uses it only where it is faster.",
        "",
    ]
    if result.section is None:
        lines += [f"**Not shipped:** {result.reason}. models.json has no `gpu` section.", ""]
    else:
        lines += [
            f"**Shipped.** {numbers['size'] / 1e6:.1f} MB; `gender.tflite` is {numbers['defaultSize'] / 1e6:.1f} MB. "
            "The pair uses the default pair's fusion values.",
            "",
        ]
    if "calibration" in numbers:
        lines += [
            "Calibration: each GPU head trains with the default head's L2 strength, on the GPU file's own "
            "embeddings. Then its logits are multiplied by a factor of 1 or less. The factor comes from "
            "validation answers: answers on train crops from heads that did not train on them. It is the largest "
            f"factor where the GPU head makes no more sure errors than the default head in {config.GPU_CONFIDENCE:.0%} "
            f"of {config.GPU_DRAWS:,} random draws of validation crops, each the size of the test set. Sure error: "
            "the opposite label at the line or more.",
            "",
            *calibration_table(numbers["calibration"]),
            "",
        ]
    if "sets" in numbers:
        lines += [
            f"Test sets. Harmful error: a woman called a man at {config.SHIELD_VOTE} or more, or the other way "
            "round (decision 0042). Sure line: the head's own line in `fusion`.",
            "",
            *sets_table(numbers["sets"], numbers["gate"]),
            "",
            "Gate: on each set, the calibrated GPU pair may not have more harmful errors, or more wrong answers at "
            "the sure line, than the default pair. " + ("Passed." if not gate_failures(numbers["gate"]) else "Failed."),
        ]
    return lines


def calibration_table(calibration: dict) -> list[str]:
    lines = [
        "| Head | Factor | Validation crops | Lines | Default sure errors | GPU before | GPU after | Draws passed |",
        "|" + " --- |" * 8,
    ]
    for head, found in calibration.items():
        before, last = found["tried"][0], found["tried"][-1]
        chosen = found["scale"] is not None
        lines.append(
            f"| {head} | {found['scale'] if chosen else 'none'} | {found['crops']:,} | {_cell(found['lines'])} | "
            f"{_cell(found['default'])} | {_cell(before['errors'])} | {_cell(last['errors']) if chosen else '-'} | "
            f"{pct(last['passed'])} |"
        )
    return lines


def _cell(values: list) -> str:
    return " / ".join(str(value) for value in values)


def sets_table(sets: dict, gate: list[dict]) -> list[str]:
    vote = config.SHIELD_VOTE
    lines = [
        f"| Set | Pair | Accuracy | Sure (≥ {vote}) | Women called men (≥ {vote}) | Men called women (≥ {vote}) | "
        "Wrong at the sure line |",
        "|" + " --- |" * 7,
    ]
    pairs = (("default", "default"), ("before", "GPU, before"), ("after", "GPU, calibrated"))
    for name in SETS:
        sure = [row for row in gate if row["set"] == name][-1]
        for key, title in pairs:
            stats = sets[name][key]
            lines.append(
                f"| {SET_TITLES[name]} | {title} | {pct(stats['accuracy'])} | {pct(stats['sure92'])} | "
                f"{stats['womenCalledMen']} of {stats['womenCount']} | {stats['menCalledWomen']} of "
                f"{stats['menCount']} | {sure[key]} (≥ {sure['line']}) |"
            )
    return lines
