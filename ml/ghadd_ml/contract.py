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


def schema() -> dict[str, Any]:
    return json.loads(resources.files("ghadd_ml").joinpath("models.schema.json").read_text())


def validate(document: dict[str, Any]) -> None:
    """Raises jsonschema.ValidationError if the document breaks the schema, ValueError on cross-field errors."""
    import jsonschema

    jsonschema.validate(document, schema(), format_checker=jsonschema.FormatChecker())
    for section in ("genderClassifier", "faceGender"):
        classifier = document.get(section)
        if classifier and classifier["output"]["format"] == "embedding":
            dim = classifier["output"]["dim"]
            for label, vectors in classifier["prompts"].items():
                if any(len(v) != dim for v in vectors):
                    raise ValueError(f"{section} prompt vectors for {label} must have {dim} values")
    detector = document["detector"]
    if detector["output"]["shape"][1] <= 4 + detector["output"]["personClass"]:
        raise ValueError("detector personClass is outside the output rows")
    faces = document.get("faceDetector")
    if faces:
        out = faces["output"]
        anchors = len(anchor_centers(faces["inputSize"], out["anchors"], out["anchorOffset"]))
        if not anchors == out["boxesShape"][1] == out["scoresShape"][1]:
            raise ValueError(f"faceDetector has {anchors} anchors; output shapes say {out['boxesShape'][1]}")
    files = [document[s]["file"] for s in sections(document)]
    if len(set(files)) != len(files):
        raise ValueError("two models use the same file")


def sections(document: dict[str, Any]) -> tuple[str, ...]:
    """The model sections present in the document."""
    return SECTIONS + tuple(s for s in FACE_SECTIONS if s in document)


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
    for section in sections(document):
        entry = document[section]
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
