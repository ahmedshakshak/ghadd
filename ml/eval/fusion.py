"""Reveal-rule rates with the face path (decision 0043): body answers combined with face answers.

`answers.json` (export.classifier) has the body classifier's P(female) per person crop and view.
`face-answers-<detector>.json` (export.face_gender) has, in the same crop order, the best face found in the top
of each crop and its P(female), or null:

    {"version": 1, "views": ["crop", "inset"],
     "crops": [{"file": "a.jpg", "gender": "female", "tags": [], "faces": [{"score": 0.9, "size": 31.0,
                "female": 0.97}, null]}]}

The fusion rule (ghadd_ml.faces.combine) turns both into one answer per view, or no answer. No answer carries
no vote, as in the app.
"""

from __future__ import annotations

from collections.abc import Mapping

import numpy as np

from eval.reveal import Answers
from ghadd_ml.faces import Face, combine, usable


def _face(answer: Mapping | None) -> Face | None:
    if answer is None:
        return None
    side = float(answer["size"])
    return Face(np.array([0.0, 0.0, side, side]), float(answer["score"]), float(answer["female"]))


def face_matrix(body: Answers, faces: Mapping) -> list[list[Face | None]]:
    """Faces per crop and view, checked against the body answers' crops and views."""
    if faces.get("version") != 1:
        raise ValueError("face answers version must be 1")
    if tuple(faces["views"]) != body.views or len(faces["crops"]) != len(body.gender):
        raise ValueError("face answers do not match the body answers' crops and views")
    if [c["gender"] for c in faces["crops"]] != body.gender.tolist():
        raise ValueError("face answers list the crops in another order")
    return [[_face(answer) for answer in crop["faces"]] for crop in faces["crops"]]


def fused(body: Answers, faces: Mapping, fusion: Mapping[str, float]) -> Answers:
    """The answers after the fusion rule. No answer is NaN."""
    matrix = face_matrix(body, faces)
    female = np.full(body.female.shape, np.nan)
    for i, row in enumerate(matrix):
        for v, face in enumerate(row):
            face_female = face.female if usable(face, fusion) else None
            value = combine(body.female[i, v], face_female, face_sure=fusion["faceSure"], body_sure=fusion["bodySure"])
            female[i, v] = np.nan if value is None else value
    return Answers(body.views, body.gender, female)


def face_coverage(body: Answers, faces: Mapping, fusion: Mapping[str, float]) -> dict[str, float]:
    """On view 0: share of crops with a usable face, and face and body accuracy on those crops."""
    matrix = face_matrix(body, faces)
    women = body.gender == "female"
    use = np.array([usable(row[0], fusion) for row in matrix])
    face_female = np.array([row[0].female if row[0] is not None else np.nan for row in matrix])
    body_right = (body.female[:, 0] >= 0.5) == women
    face_right = (face_female >= 0.5) == women
    return {
        "crops": len(use),
        "withFace": int(use.sum()),
        "faceAccuracy": float(face_right[use].mean()) if use.any() else float("nan"),
        "bodyAccuracySameCrops": float(body_right[use].mean()) if use.any() else float("nan"),
        "bodyAccuracyAll": float(body_right.mean()) if len(use) else float("nan"),
    }
