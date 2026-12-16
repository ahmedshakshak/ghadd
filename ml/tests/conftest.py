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
