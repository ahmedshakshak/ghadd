"""Smoke-tests the packaged models with the LiteRT interpreter.

    python -m export.smoke --models dist/models --images data/smoke

Checks models.json (schema, sizes, hashes), the tensor shapes and types it promises, and that each test image
(one clearly visible person) gives at least one person with a valid gender probability. With the face path
(decision 0043), it also runs the face detector and face gender model on each person found. With the GPU pair
(decision 0056), it also runs that encoder with its two heads on the same person and face.
"""

from __future__ import annotations

import argparse
import json
from pathlib import Path

import numpy as np
from PIL import Image

from export.litert import tensor_details
from ghadd_ml import contract
from ghadd_ml.boxes import crop
from ghadd_ml.faces import FaceGender
from ghadd_ml.shield import Shield, load_face_path, load_tflite, tflite_runner
from ghadd_ml.tensors import input_shape


def check_face_detector(directory: Path, spec: dict) -> list[str]:
    """The face detector has one input and two outputs: boxes and scores, in any order."""
    from ai_edge_litert.interpreter import Interpreter

    interpreter = Interpreter(model_path=str(directory / spec["file"]))
    source = interpreter.get_input_details()[0]
    problems = []
    expected_input = input_shape(spec["inputSize"], spec["layout"])
    if list(source["shape"]) != expected_input:
        problems.append(f"faceDetector: input shape {list(source['shape'])} != {expected_input}")
    if np.dtype(source["dtype"]) != np.dtype(spec["inputType"]):
        problems.append(f"faceDetector: input type {np.dtype(source['dtype'])} != {spec['inputType']}")
    shapes = sorted(list(map(int, o["shape"])) for o in interpreter.get_output_details())
    expected = sorted([spec["output"]["boxesShape"], spec["output"]["scoresShape"]])
    if shapes != expected:
        problems.append(f"faceDetector: output shapes {shapes} != {expected}")
    return problems


def check_tensors(directory: Path, models: dict) -> list[str]:
    problems = []
    if "faceDetector" in models:
        problems += check_face_detector(directory, models["faceDetector"])
    for section, spec in contract.entries(models):
        if section == "faceDetector":
            continue
        source, output = tensor_details(directory / spec["file"])
        expected_input = input_shape(spec["inputSize"], spec["layout"])
        if list(source["shape"]) != expected_input:
            problems.append(f"{section}: input shape {list(source['shape'])} != {expected_input}")
        if np.dtype(source["dtype"]) != np.dtype(spec["inputType"]):
            problems.append(f"{section}: input type {np.dtype(source['dtype'])} != {spec['inputType']}")
        out = spec["output"]
        if out["format"] == "yolo":
            expected_output = out["shape"]
        elif out["format"] == "embedding":
            expected_output = [1, out["dim"]]
        else:
            expected_output = [1, len(out["labels"])]
        if list(output["shape"]) != expected_output:
            problems.append(f"{section}: output shape {list(output['shape'])} != {expected_output}")
    return problems


def main() -> None:
    parser = argparse.ArgumentParser()
    parser.add_argument("--models", type=Path, default=Path("dist/models"))
    parser.add_argument("--images", type=Path, default=Path("data/smoke"))
    args = parser.parse_args()

    models = contract.load(args.models)
    problems = check_tensors(args.models, models)
    shield = load_tflite(args.models)
    faces = load_face_path(args.models, models)
    gpu = models.get(contract.GPU)
    if gpu:
        encoder = tflite_runner(args.models / gpu["genderClassifier"]["file"])
        gpu_body = Shield({"genderClassifier": gpu["genderClassifier"]}, detect=None, classify=encoder)
        gpu_face = FaceGender(gpu["faceGender"], encoder)
    results = []
    for entry in json.loads((args.images / "images.json").read_text()):
        with Image.open(args.images / entry["file"]) as opened:
            image = opened.convert("RGB")
        people = shield.people(image)
        if not people:
            problems.append(f"{entry['file']}: no person found")
        if any(not 0.0 <= p.female <= 1.0 for p in people):
            problems.append(f"{entry['file']}: gender probability out of range")
        top = max(people, key=lambda p: p.score) if people else None
        face = faces.find(image, top.box) if faces and top else None
        if face is not None and not (0.0 <= face.female <= 1.0 and 0.0 <= face.score <= 1.0):
            problems.append(f"{entry['file']}: face score or probability out of range")
        gpu_answers = None
        if gpu and top:
            expand = gpu["genderClassifier"]["crop"]["expand"]
            gpu_answers = {"body": gpu_body.female(crop(image, top.box, expand))}
            if face is not None:
                gpu_answers["face"] = gpu_face.female(image, face.box)
            if any(not 0.0 <= p <= 1.0 for p in gpu_answers.values()):
                problems.append(f"{entry['file']}: GPU pair probability out of range")
        results.append(
            {
                "file": entry["file"],
                "label": entry["gender"],
                "people": len(people),
                "topScore": top.score if top else None,
                "topFemale": top.female if top else None,
                "face": None if face is None else {"box": face.box.tolist(), "score": face.score, "p": face.female},
                "combined": faces.combined(top.female, face) if faces and top else None,
                "gpu": gpu_answers,
            }
        )
    blank = shield.people(Image.new("RGB", (720, 1600), (128, 128, 128)))
    results.append({"file": "blank 720x1600", "people": len(blank)})
    print(json.dumps({"results": results, "problems": problems}, indent=1))
    if problems:
        raise SystemExit("smoke test failed:\n" + "\n".join(problems))


if __name__ == "__main__":
    main()
