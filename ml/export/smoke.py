"""Smoke-tests the packaged models with the LiteRT interpreter.

    python -m export.smoke --models dist/models --images data/smoke

Checks models.json (schema, sizes, hashes), the tensor shapes and types it promises, and that each test image
(one clearly visible person) gives at least one person with a valid gender probability.
"""

from __future__ import annotations

import argparse
import json
from pathlib import Path

import numpy as np
from PIL import Image

from export.litert import tensor_details
from ghadd_ml import contract
from ghadd_ml.shield import load_tflite
from ghadd_ml.tensors import input_shape


def check_tensors(directory: Path, models: dict) -> list[str]:
    problems = []
    for section in contract.SECTIONS:
        spec = models[section]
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
    results = []
    for entry in json.loads((args.images / "images.json").read_text()):
        with Image.open(args.images / entry["file"]) as image:
            people = shield.people(image.convert("RGB"))
        if not people:
            problems.append(f"{entry['file']}: no person found")
        if any(not 0.0 <= p.female <= 1.0 for p in people):
            problems.append(f"{entry['file']}: gender probability out of range")
        top = max(people, key=lambda p: p.score) if people else None
        results.append(
            {
                "file": entry["file"],
                "label": entry["gender"],
                "people": len(people),
                "topScore": top.score if top else None,
                "topFemale": top.female if top else None,
            }
        )
    blank = shield.people(Image.new("RGB", (720, 1600), (128, 128, 128)))
    results.append({"file": "blank 720x1600", "people": len(blank)})
    print(json.dumps({"results": results, "problems": problems}, indent=1))
    if problems:
        raise SystemExit("smoke test failed:\n" + "\n".join(problems))


if __name__ == "__main__":
    main()
