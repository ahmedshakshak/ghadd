from __future__ import annotations

import copy
from typing import Any

import pytest

DOCUMENT: dict[str, Any] = {
    "version": 1,
    "detector": {
        "name": "yolo11n",
        "file": "detector.tflite",
        "sha256": "0" * 64,
        "size": 1,
        "license": "AGPL-3.0",
        "source": "https://github.com/ultralytics/assets/releases/download/v8.3.0/yolo11n.pt",
        "precision": "int8",
        "inputSize": 32,
        "inputType": "float32",
        "layout": "NCHW",
        "resize": {"mode": "letterbox", "padColor": [114, 114, 114]},
        "normalize": {"mean": [0, 0, 0], "std": [1, 1, 1]},
        "output": {
            "format": "yolo",
            "shape": [1, 6, 4],
            "personClass": 0,
            "boxFormat": "cxcywh",
            "coordinates": "normalized",
        },
        "scoreThreshold": 0.25,
        "iouThreshold": 0.7,
    },
    "genderClassifier": {
        "name": "tiny",
        "file": "gender.tflite",
        "sha256": "1" * 64,
        "size": 1,
        "license": "MIT",
        "source": "https://huggingface.co/example/tiny",
        "precision": "w8a32",
        "inputSize": 8,
        "inputType": "float32",
        "layout": "NCHW",
        "resize": {"mode": "letterbox", "padColor": [0, 0, 0]},
        "normalize": {"mean": [0.5, 0.5, 0.5], "std": [0.25, 0.25, 0.25]},
        "crop": {"expand": 0.0},
        "output": {"format": "embedding", "dim": 2},
        "prompts": {"female": [[1.0, 0.0]], "male": [[0.0, 1.0]]},
        "logitScale": 100.0,
    },
}


@pytest.fixture
def document() -> dict[str, Any]:
    return copy.deepcopy(DOCUMENT)


# Optional face path sections (decision 0043): a 16 px detector with one 4-px-stride group (16 anchors).
FACES: dict[str, Any] = {
    "faceDetector": {
        "name": "blazeface-tiny",
        "file": "face_detector.tflite",
        "sha256": "2" * 64,
        "size": 1,
        "license": "Apache-2.0",
        "source": "https://storage.googleapis.com/mediapipe-models/face_detector/x.tflite",
        "precision": "fp16",
        "inputSize": 16,
        "inputType": "float32",
        "layout": "NHWC",
        "resize": {"mode": "letterbox", "padColor": [0, 0, 0]},
        "normalize": {"mean": [0.5, 0.5, 0.5], "std": [0.5, 0.5, 0.5]},
        "region": {"mode": "topSquare"},
        "output": {
            "format": "blazeface",
            "boxesShape": [1, 16, 16],
            "scoresShape": [1, 16, 1],
            "anchors": [{"stride": 4, "perCell": 1}],
            "anchorOffset": 0.5,
        },
        "scoreThreshold": 0.5,
        "iouThreshold": 0.3,
    },
    "faceGender": {
        "name": "tiny-face",
        "file": "face_gender.tflite",
        "sha256": "3" * 64,
        "size": 1,
        "license": "MIT",
        "source": "https://huggingface.co/example/tiny",
        "precision": "w8a32",
        "inputSize": 8,
        "inputType": "float32",
        "layout": "NHWC",
        "resize": {"mode": "letterbox", "padColor": [114, 114, 114]},
        "normalize": {"mean": [0.5, 0.5, 0.5], "std": [0.25, 0.25, 0.25]},
        "crop": {"expand": 0.25},
        "output": {"format": "logits", "labels": ["female", "male"]},
        "fusion": {"minFaceScore": 0.6, "minFaceSize": 4, "faceSure": 0.9, "bodySure": 0.8},
    },
}


@pytest.fixture
def with_faces() -> dict[str, Any]:
    return {**copy.deepcopy(DOCUMENT), **copy.deepcopy(FACES)}
