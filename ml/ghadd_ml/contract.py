"""models.json: the contract between ml/ and android/core/detection."""

from __future__ import annotations

import hashlib
import json
from importlib import resources
from pathlib import Path
from typing import Any

from ghadd_ml.blazeface import anchor_centers

MODELS_JSON = "models.json"
SECTIONS = ("detector", "genderClassifier")
# Optional: the face path (decision 0043). Both or neither. Old apps ignore them.
FACE_SECTIONS = ("faceDetector", "faceGender")
# Optional: the GPU pair (decision 0056). A body and a face entry on one more encoder file. Old apps ignore it.
GPU = "gpu"
CLASSIFIERS = ("genderClassifier", "faceGender")
# Fields that must match when two sections name the same file.
SHARED_FIELDS = ("sha256", "size", "inputSize", "inputType", "layout", "resize", "normalize", "quantization", "output")


def schema() -> dict[str, Any]:
    return json.loads(resources.files("ghadd_ml").joinpath("models.schema.json").read_text())


def validate(document: dict[str, Any]) -> None:
    """Raises jsonschema.ValidationError if the document breaks the schema, ValueError on cross-field errors."""
    import jsonschema

    jsonschema.validate(document, schema(), format_checker=jsonschema.FormatChecker())
    for section, classifier in entries(document):
        if section.endswith(CLASSIFIERS) and classifier["output"]["format"] == "embedding":
            dim = classifier["output"]["dim"]
            for label, vectors in classifier.get("prompts", {}).items():
                if any(len(v) != dim for v in vectors):
                    raise ValueError(f"{section} prompt vectors for {label} must have {dim} values")
            if "head" in classifier and len(classifier["head"]["weights"]) != dim:
                raise ValueError(f"{section} head must have {dim} weights")
    detector = document["detector"]
    if detector["output"]["shape"][1] <= 4 + detector["output"]["personClass"]:
        raise ValueError("detector personClass is outside the output rows")
    faces = document.get("faceDetector")
    if faces:
        out = faces["output"]
        anchors = len(anchor_centers(faces["inputSize"], out["anchors"], out["anchorOffset"]))
        if not anchors == out["boxesShape"][1] == out["scoresShape"][1]:
            raise ValueError(f"faceDetector has {anchors} anchors; output shapes say {out['boxesShape'][1]}")
    # Two sections may share one file (the body and face classifiers share an encoder, decision 0043), but then
    # they must describe it the same way.
    by_file: dict[str, dict[str, Any]] = {}
    for section, entry in entries(document):
        other = by_file.setdefault(entry["file"], entry)
        if other is not entry and any(other.get(k) != entry.get(k) for k in SHARED_FIELDS):
            raise ValueError(f"{section} shares {entry['file']} but describes it differently")
    pair = document.get(GPU)
    if pair:
        # The app takes the GPU pair only like this (decisions 0056, 0057).
        if len({pair[section]["file"] for section in CLASSIFIERS}) != 1:
            raise ValueError("the gpu entries must name one file")
        if any(pair[section]["inputType"] != "float32" for section in CLASSIFIERS):
            raise ValueError("the gpu entries must take float32 input")
        if pair[CLASSIFIERS[0]]["file"] in {document[section]["file"] for section in sections(document)}:
            raise ValueError("the gpu file must not be another model's file")


def sections(document: dict[str, Any]) -> tuple[str, ...]:
    """The model sections present in the document."""
    return SECTIONS + tuple(s for s in FACE_SECTIONS if s in document)


def entries(document: dict[str, Any]) -> list[tuple[str, dict[str, Any]]]:
    """Every model entry with its name: the sections, then the GPU pair's as `gpu.<section>`."""
    found = [(section, document[section]) for section in sections(document)]
    return found + [(f"{GPU}.{section}", document[GPU][section]) for section in CLASSIFIERS if GPU in document]


def sha256_file(path: Path) -> str:
    digest = hashlib.sha256()
    with path.open("rb") as handle:
        for block in iter(lambda: handle.read(1 << 20), b""):
            digest.update(block)
    return digest.hexdigest()


def load(directory: Path) -> dict[str, Any]:
    """Loads and validates models.json, and checks every model file's size and sha256."""
    document = json.loads((directory / MODELS_JSON).read_text())
    validate(document)
    files = {entry["file"]: entry for _, entry in entries(document)}
    for entry in files.values():
        path = directory / entry["file"]
        if path.stat().st_size != entry["size"]:
            raise ValueError(f"{entry['file']}: size {path.stat().st_size} != {entry['size']}")
        if sha256_file(path) != entry["sha256"]:
            raise ValueError(f"{entry['file']}: sha256 mismatch")
    return document


def write(directory: Path, document: dict[str, Any]) -> Path:
    validate(document)
    path = directory / MODELS_JSON
    path.write_text(json.dumps(document, indent=2) + "\n")
    return path
