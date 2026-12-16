"""Reference face path for models.json (decision 0043): find a face inside a person box, judge its gender, and
combine that with the body answer.

android/core/detection must give the same results. The model runners are injected, so tests can use fakes.
"""

from __future__ import annotations

from collections.abc import Callable, Mapping, Sequence
from dataclasses import dataclass
from typing import Any

import numpy as np
from PIL import Image

from ghadd_ml.blazeface import anchor_centers, decode_faces
from ghadd_ml.boxes import as_boxes, crop, crop_bounds, letterbox
from ghadd_ml.gender import female_probability
from ghadd_ml.tensors import to_input

Runner = Callable[[np.ndarray], np.ndarray]
MultiRunner = Callable[[np.ndarray], Sequence[np.ndarray]]


@dataclass(frozen=True)
class Face:
    box: np.ndarray  # x1, y1, x2, y2 in source pixels
    score: float  # face detector confidence, 0 to 1
    female: float  # P(female) from the face gender model

    @property
    def size(self) -> float:
        """Shorter side of the face box, in source pixels."""
        return float(min(self.box[2] - self.box[0], self.box[3] - self.box[1]))


def search_region(person: np.ndarray | Sequence[float], mode: str = "topSquare") -> np.ndarray:
    """Where to look for the face of a person box. `topSquare`: the top of the box, as tall as the box is wide;
    the whole box when it is wider than tall."""
    if mode != "topSquare":
        raise ValueError(f"unknown face region mode {mode!r}")
    x1, y1, x2, y2 = (float(v) for v in as_boxes(person)[0])
    return np.array([x1, y1, x2, min(y2, y1 + (x2 - x1))])


def usable(face: Face | None, fusion: Mapping[str, float]) -> bool:
    return face is not None and face.score >= fusion["minFaceScore"] and face.size >= fusion["minFaceSize"]


def combine(body: float | None, face: float | None, *, face_sure: float, body_sure: float) -> float | None:
    """P(female) of one person from the body answer and a usable face answer (both P(female)).

    - No usable face: the body answer.
    - No body answer (None): the face answer if it is sure (at least `face_sure`), else no answer.
    - Both agree on the label: the surer of the two.
    - They disagree: the face answer when the face is sure (at least `face_sure`) and the body is not (below
      `body_sure`). Otherwise no answer (None): no vote, so the person stays covered.
    """
    if face is None:
        return body
    if body is None:
        return face if max(face, 1.0 - face) >= face_sure else None
    if (body >= 0.5) == (face >= 0.5):
        return max(body, face) if face >= 0.5 else min(body, face)
    if max(face, 1.0 - face) >= face_sure and max(body, 1.0 - body) < body_sure:
        return face
    return None


def _outputs(outputs: Sequence[np.ndarray], spec: Mapping[str, Any]) -> tuple[np.ndarray, np.ndarray]:
    """Picks the boxes and scores outputs by shape. The model's output order is not part of the contract."""
    out = spec["output"]
    boxes = next((o for o in outputs if list(np.shape(o)) == out["boxesShape"]), None)
    scores = next((o for o in outputs if list(np.shape(o)) == out["scoresShape"]), None)
    if boxes is None or scores is None:
        raise ValueError(f"face detector outputs {[np.shape(o) for o in outputs]} do not match models.json")
    return boxes, scores


class FaceDetector:
    """Runs the `faceDetector` model on one region of an image."""

    def __init__(self, spec: Mapping[str, Any], detect: MultiRunner):
        self.spec = spec
        out = spec["output"]
        self._anchors = anchor_centers(spec["inputSize"], out["anchors"], out["anchorOffset"])
        self._detect = detect

    def faces(self, image: Image.Image, region: np.ndarray | Sequence[float]) -> tuple[np.ndarray, np.ndarray]:
        """Face boxes (source pixels) and scores in one region of the image, best first."""
        spec = self.spec
        left, top, right, bottom = crop_bounds(image.width, image.height, region)
        part = image.convert("RGB").crop((left, top, right, bottom))
        square, box = letterbox(part, spec["inputSize"], tuple(spec["resize"]["padColor"]))
        tensor = to_input(square, spec["normalize"]["mean"], spec["normalize"]["std"], spec["layout"])
        boxes, scores = decode_faces(
            *_outputs(self._detect(tensor), spec),
            self._anchors,
            score_threshold=spec["scoreThreshold"],
            iou_threshold=spec["iouThreshold"],
        )
        boxes = box.to_source(boxes, part.width, part.height)
        boxes[:, [0, 2]] += left
        boxes[:, [1, 3]] += top
        # A box wholly in the letterbox padding is empty after clipping.
        keep = (boxes[:, 2] > boxes[:, 0]) & (boxes[:, 3] > boxes[:, 1])
        return boxes[keep], scores[keep]

    def best(self, image: Image.Image, region: np.ndarray | Sequence[float]) -> tuple[np.ndarray, float] | None:
        boxes, scores = self.faces(image, region)
        return (boxes[0], float(scores[0])) if len(scores) else None


class FaceGender:
    """Runs the `faceGender` model on a face box: grows it by `crop.expand`, crops, letterboxes."""

    def __init__(self, spec: Mapping[str, Any], classify: Runner):
        self.spec = spec
        self._classify = classify

    def female(self, image: Image.Image, face: np.ndarray | Sequence[float]) -> float:
        spec = self.spec
        part = crop(image.convert("RGB"), face, spec["crop"]["expand"])
        square, _ = letterbox(part, spec["inputSize"], tuple(spec["resize"]["padColor"]))
        tensor = to_input(square, spec["normalize"]["mean"], spec["normalize"]["std"], spec["layout"])
        return float(female_probability(self._classify(tensor), spec)[0])


class FacePath:
    def __init__(self, models: Mapping[str, Any], detect: MultiRunner, classify: Runner):
        self.detector = FaceDetector(models["faceDetector"], detect)
        self.gender = FaceGender(models["faceGender"], classify)
        self.fusion = models["faceGender"]["fusion"]

    def find(self, image: Image.Image, person: np.ndarray | Sequence[float]) -> Face | None:
        """The best face in the person's search region, with its gender, or None."""
        found = self.detector.best(image, search_region(person, self.detector.spec["region"]["mode"]))
        if found is None:
            return None
        box, score = found
        return Face(box, score, self.gender.female(image, box))

    def combined(self, body: float, face: Face | None) -> float | None:
        """The person's P(female) after the fusion rule, or None for no answer."""
        fusion = self.fusion
        face_female = face.female if usable(face, fusion) else None
        return combine(body, face_female, face_sure=fusion["faceSure"], body_sure=fusion["bodySure"])
