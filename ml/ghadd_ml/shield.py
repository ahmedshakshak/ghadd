"""Reference pipeline for models.json: detect people, then score each crop's gender.

android/core/detection must give the same results. The model runners are injected, so tests can use fakes.
"""

from __future__ import annotations

from collections.abc import Callable, Mapping
from dataclasses import dataclass
from pathlib import Path
from typing import Any

import numpy as np
from PIL import Image

from ghadd_ml import contract
from ghadd_ml.boxes import area, crop, letterbox
from ghadd_ml.gender import female_probability
from ghadd_ml.tensors import to_input
from ghadd_ml.yolo import decode_people

Runner = Callable[[np.ndarray], np.ndarray]


@dataclass(frozen=True)
class Person:
    box: np.ndarray
    score: float
    female: float


def _prepare(image: Image.Image, spec: Mapping[str, Any]):
    square, box = letterbox(image, spec["inputSize"], tuple(spec["resize"]["padColor"]))
    tensor = to_input(square, spec["normalize"]["mean"], spec["normalize"]["std"], spec["layout"])
    return tensor, box


class Shield:
    def __init__(self, models: Mapping[str, Any], detect: Runner, classify: Runner):
        self.models = models
        self._detect = detect
        self._classify = classify

    def people(self, image: Image.Image) -> list[Person]:
        spec = self.models["detector"]
        image = image.convert("RGB")
        tensor, box = _prepare(image, spec)
        boxes, scores = decode_people(
            self._detect(tensor),
            person_class=spec["output"]["personClass"],
            score_threshold=spec["scoreThreshold"],
            iou_threshold=spec["iouThreshold"],
            input_size=spec["inputSize"],
            coordinates=spec["output"]["coordinates"],
        )
        boxes = box.to_source(boxes, image.width, image.height)
        expand = self.models["genderClassifier"]["crop"]["expand"]
        found = []
        for person_box, score in zip(boxes, scores, strict=True):
            if area(person_box)[0] < 1:
                continue
            female = self.female(crop(image, person_box, expand))
            found.append(Person(person_box, float(score), female))
        return found

    def female(self, person: Image.Image) -> float:
        spec = self.models["genderClassifier"]
        tensor, _ = _prepare(person.convert("RGB"), spec)
        return float(female_probability(self._classify(tensor), spec)[0])


def tflite_runner(path: Path, threads: int = 4) -> Runner:
    from ai_edge_litert.interpreter import Interpreter

    interpreter = Interpreter(model_path=str(path), num_threads=threads)
    interpreter.allocate_tensors()
    input_index = interpreter.get_input_details()[0]["index"]
    output_index = interpreter.get_output_details()[0]["index"]

    def run(tensor: np.ndarray) -> np.ndarray:
        interpreter.set_tensor(input_index, tensor)
        interpreter.invoke()
        return np.array(interpreter.get_tensor(output_index))

    return run


def tflite_outputs_runner(path: Path, threads: int = 4) -> Callable[[np.ndarray], list[np.ndarray]]:
    """Like tflite_runner, but returns every output tensor, in the model's order."""
    from ai_edge_litert.interpreter import Interpreter

    interpreter = Interpreter(model_path=str(path), num_threads=threads)
    interpreter.allocate_tensors()
    input_index = interpreter.get_input_details()[0]["index"]
    output_indices = [detail["index"] for detail in interpreter.get_output_details()]

    def run(tensor: np.ndarray) -> list[np.ndarray]:
        interpreter.set_tensor(input_index, tensor)
        interpreter.invoke()
        return [np.array(interpreter.get_tensor(i)) for i in output_indices]

    return run


def load_face_path(directory: Path, models: Mapping[str, Any] | None = None, threads: int = 4):
    """The face path of a model folder (decision 0043), or None when models.json has no face sections."""
    from ghadd_ml.faces import FacePath

    models = models or contract.load(directory)
    if "faceDetector" not in models:
        return None
    return FacePath(
        models,
        tflite_outputs_runner(directory / models["faceDetector"]["file"], threads),
        tflite_runner(directory / models["faceGender"]["file"], threads),
    )


def load_tflite(directory: Path, threads: int = 4) -> Shield:
    models = contract.load(directory)
    return Shield(
        models,
        tflite_runner(directory / models["detector"]["file"], threads),
        tflite_runner(directory / models["genderClassifier"]["file"], threads),
    )
