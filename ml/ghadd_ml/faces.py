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
from ghadd_ml.boxes import Letterbox, as_boxes, crop, crop_bounds, letterbox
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


def combine(body: float, face: float | None, *, face_sure: float, body_sure: float) -> float | None:
    """P(female) of one person from the body answer and a usable face answer (both P(female)).

    - No usable face: the body answer.
    - Both agree on the label: the surer of the two.
    - They disagree: the face answer when the face is sure (at least `face_sure`) and the body is not (below
      `body_sure`). Otherwise no answer (None): no vote, so the person stays covered.
    """
    if face is None:
        return body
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


class FacePath:
    def __init__(self, models: Mapping[str, Any], detect: MultiRunner, classify: Runner):
        self.detector = models["faceDetector"]
        self.classifier = models["faceGender"]
        self.fusion = self.classifier["fusion"]
        out = self.detector["output"]
        self._anchors = anchor_centers(self.detector["inputSize"], out["anchors"], out["anchorOffset"])
        self._detect = detect
        self._classify = classify

    def faces(self, image: Image.Image, region: np.ndarray) -> tuple[np.ndarray, np.ndarray]:
        """Face boxes (source pixels) and scores in one region of the image, best first."""
        spec = self.detector
        left, top, right, bottom = crop_bounds(image.width, image.height, region)
        part = image.convert("RGB").crop((left, top, right, bottom))
        box = Letterbox.fit(part.width, part.height, spec["inputSize"])
        square = box.apply(part, tuple(spec["resize"]["padColor"]))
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
        return boxes, scores

    def find(self, image: Image.Image, person: np.ndarray | Sequence[float]) -> Face | None:
        """The best face in the person's search region, with its gender, or None."""
        region = search_region(person, self.detector["region"]["mode"])
        boxes, scores = self.faces(image, region)
        if not len(scores):
            return None
        face_box = boxes[0]
        return Face(face_box, float(scores[0]), self.female(crop(image, face_box, self.classifier["crop"]["expand"])))

    def female(self, face: Image.Image) -> float:
        spec = self.classifier
        square, _ = letterbox(face.convert("RGB"), spec["inputSize"], tuple(spec["resize"]["padColor"]))
        tensor = to_input(square, spec["normalize"]["mean"], spec["normalize"]["std"], spec["layout"])
        return float(female_probability(self._classify(tensor), spec)[0])

    def combined(self, body: float, face: Face | None) -> float | None:
        """The person's P(female) after the fusion rule, or None for no answer."""
        fusion = self.fusion
        face_female = face.female if usable(face, fusion) else None
        return combine(body, face_female, face_sure=fusion["faceSure"], body_sure=fusion["bodySure"])
