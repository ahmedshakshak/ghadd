"""Measures one gender classifier candidate and exports it to LiteRT.

    python -m export.classifier --candidate tinyclip-vit-8m-16 --data data --out build/classifier

Writes <out>/<candidate>/gender.tflite and classifier.json (metrics plus the models.json fragment).
Needs the `export` extra.
"""

from __future__ import annotations

import argparse
import json
import shutil
from collections.abc import Callable, Iterator
from pathlib import Path

import numpy as np
import torch
from PIL import Image

from eval import reveal
from export import backbones, config
from export.datasets import load_crops
from export.gpu_pair import LOGITS, HeadAnswers, crop_ids, save_logits
from export.litert import convert, latency_ms
from ghadd_ml.boxes import crop, letterbox
from ghadd_ml.gender import ensemble, female_probability, head_logits, l2_normalize, softmax, zero_shot_logits
from ghadd_ml.linear import LinearHead, fit_with_validation, out_of_fold_logits
from ghadd_ml.metrics import accuracy, balanced_accuracy
from ghadd_ml.shield import tflite_runner
from ghadd_ml.tensors import to_input

BATCH = 32


class Exported(torch.nn.Module):
    """Image encoder, L2-normalized, with an optional linear head giving [female, male] logits."""

    def __init__(self, image: torch.nn.Module, head: LinearHead | None):
        super().__init__()
        self.image = image
        self.head = head is not None
        if head is not None:
            weight = np.stack([head.weight, np.zeros_like(head.weight)], axis=1)
            self.register_buffer("weight", torch.tensor(weight, dtype=torch.float32))
            self.register_buffer("bias", torch.tensor([head.bias, 0.0], dtype=torch.float32))

    def forward(self, pixels: torch.Tensor) -> torch.Tensor:
        embedding = self.image(pixels)
        embedding = embedding / embedding.norm(dim=-1, keepdim=True)
        return embedding @ self.weight + self.bias if self.head else embedding


def tensors(
    directory: Path, entries: list[dict], spec: dict, layout: str | None = None, expand: float = 0.0
) -> Iterator[np.ndarray]:
    for entry in entries:
        with Image.open(directory / entry["file"]) as image:
            rgb = image.convert("RGB")
        if expand:
            rgb = crop(rgb, [0, 0, rgb.width, rgb.height], expand)
        square, _ = letterbox(rgb, spec["inputSize"], tuple(spec["resize"]["padColor"]))
        yield to_input(square, spec["normalize"]["mean"], spec["normalize"]["std"], layout or spec["layout"])


def embed(run: Callable[[np.ndarray], np.ndarray], batches: Iterator[np.ndarray]) -> np.ndarray:
    return np.concatenate([run(batch) for batch in batches], axis=0)


def batched(items: Iterator[np.ndarray], size: int) -> Iterator[np.ndarray]:
    chunk: list[np.ndarray] = []
    for item in items:
        chunk.append(item)
        if len(chunk) == size:
            yield np.concatenate(chunk)
            chunk = []
    if chunk:
        yield np.concatenate(chunk)


def torch_runner(module: torch.nn.Module) -> Callable[[np.ndarray], np.ndarray]:
    @torch.no_grad()
    def run(batch: np.ndarray) -> np.ndarray:
        return module(torch.from_numpy(batch)).numpy()

    return run


def scores(female: np.ndarray, entries: list[dict]) -> dict[str, float]:
    labels = np.array([e["gender"] == "female" for e in entries])
    result = {"accuracy": accuracy(female, labels), "balancedAccuracy": balanced_accuracy(female, labels)}
    for gender in ("female", "male"):
        mask = labels == (gender == "female")
        result[gender] = accuracy(female[mask], labels[mask])
    for tag in ("small", "partial"):
        mask = np.array([tag in e["tags"] for e in entries])
        result[tag] = accuracy(female[mask], labels[mask])
    mask = np.array([not e["tags"] for e in entries])
    result["untagged"] = accuracy(female[mask], labels[mask])
    return result


def both_methods(embeddings: np.ndarray, prompts: dict, logit_scale: float, head: LinearHead, entries: list[dict]):
    zero_shot = softmax(zero_shot_logits(embeddings, prompts, logit_scale))[:, 0]
    linear = head.probability(l2_normalize(embeddings))
    return {"zeroShot": scores(zero_shot, entries), "linear": scores(linear, entries)}


def head_json(head: LinearHead) -> dict:
    """A linear head for models.json: P(female) = sigmoid(weights . e + bias), e the L2-normalized embedding."""
    return {"weights": [round(float(w), 7) for w in head.weight], "bias": round(float(head.bias), 7)}


def main() -> None:
    parser = argparse.ArgumentParser()
    parser.add_argument("--candidate", required=True, choices=sorted(config.CANDIDATES))
    parser.add_argument("--data", type=Path, default=Path("data"))
    parser.add_argument("--out", type=Path, default=Path("build/classifier"))
    parser.add_argument(
        "--ship-only",
        action="store_true",
        help="convert only the shipped precision and embed the crops with that file (no PyTorch pass): faster",
    )
    args = parser.parse_args()
    torch.set_grad_enabled(False)

    candidate = config.CANDIDATES[args.candidate]
    out = args.out / args.candidate
    out.mkdir(parents=True, exist_ok=True)
    backbone = backbones.load(candidate)
    spec = {
        "inputSize": backbone.input_size,
        "layout": config.LAYOUT,
        "resize": {"mode": "letterbox", "padColor": list(config.PAD_COLOR)},
        "normalize": {"mean": [float(m) for m in backbone.mean], "std": [float(s) for s in backbone.std]},
    }
    train_dir, test_dir = args.data / "openimages" / "train", args.data / "openimages" / "test"
    train, test = load_crops(train_dir), load_crops(test_dir)

    sample = torch.zeros(1, 3, backbone.input_size, backbone.input_size)
    channels_last = config.LAYOUT == "NHWC"
    precisions = (config.CLASSIFIER_PRECISION,) if args.ship_only else config.CLASSIFIER_PRECISIONS
    if args.ship_only:
        # The head trains on the shipped file's own embeddings; "torch" metrics below then come from that file.
        path = out / f"embedding-{config.CLASSIFIER_PRECISION}.tflite"
        convert(Exported(backbone.image, None), sample, path, config.CLASSIFIER_PRECISION, channels_last)
        run = tflite_runner(path)
        train_embeddings = embed(run, tensors(train_dir, train, spec))
        test_embeddings = embed(run, tensors(test_dir, test, spec))
    else:
        run = torch_runner(backbone.image)
        train_embeddings = embed(run, batched(tensors(train_dir, train, spec, "NCHW"), BATCH))
        test_embeddings = embed(run, batched(tensors(test_dir, test, spec, "NCHW"), BATCH))
    prompts = {label: [ensemble(backbone.encode_text(list(texts))).tolist()] for label, texts in config.PROMPTS.items()}
    train_women = np.array([e["gender"] == "female" for e in train])
    head, l2 = fit_with_validation(l2_normalize(train_embeddings), train_women)
    metrics = {"torch": both_methods(test_embeddings, prompts, backbone.logit_scale, head, test)}
    print(json.dumps({args.candidate: metrics["torch"]}, indent=1), flush=True)

    sizes, latency = {}, {}
    for precision in precisions:
        path = out / f"embedding-{precision}.tflite"
        if not path.is_file():
            convert(Exported(backbone.image, None), sample, path, precision, channels_last)
        lite = embed(tflite_runner(path), tensors(test_dir, test, spec))
        metrics[f"tflite-{precision}"] = both_methods(lite, prompts, backbone.logit_scale, head, test)
        metrics[f"tflite-{precision}"]["cosineToTorch"] = float(
            np.mean(np.sum(l2_normalize(lite) * l2_normalize(test_embeddings), axis=1))
        )
        sizes[f"embedding-{precision}"] = path.stat().st_size
        latency[f"embedding-{precision}"] = latency_ms(path)

    ship = out / "gender.tflite"
    if config.SHIP_CLASSIFIER_HEAD == "linear":
        convert(Exported(backbone.image, head), sample, ship, config.CLASSIFIER_PRECISION, channels_last)
        output = {"format": "logits", "labels": ["female", "male"]}
        extra: dict = {}
    else:
        shutil.copyfile(out / f"embedding-{config.CLASSIFIER_PRECISION}.tflite", ship)
        output = {"format": "embedding", "dim": int(test_embeddings.shape[1])}
        extra = {
            "prompts": prompts,
            "promptTexts": {k: list(v) for k, v in config.PROMPTS.items()},
            "logitScale": backbone.logit_scale,
        }
        if config.SHIP_CLASSIFIER_HEAD == "shared":
            extra["head"] = head_json(head)
    weights = candidate.model + (f" ({candidate.pretrained})" if candidate.pretrained else "")
    if config.SHIP_CLASSIFIER_HEAD == "linear":
        weights += "; linear head trained on Open Images V7 crops (CC BY 4.0 labels, CC BY 2.0 images)"
    elif config.SHIP_CLASSIFIER_HEAD == "shared":
        weights += "; linear head in models.json, trained on Open Images V7 crops (CC BY 4.0 labels, CC BY 2.0 images)"
    fragment = {
        "name": args.candidate,
        "license": candidate.license,
        "source": candidate.source,
        "weights": weights,
        "precision": config.CLASSIFIER_PRECISION,
        "inputType": "float32",
        **spec,
        "crop": {"expand": config.CROP_EXPAND},
        "output": output,
        **extra,
    }
    shipped = embed(tflite_runner(ship), tensors(test_dir, test, spec))
    metrics["ship"] = scores(female_probability(shipped, fragment), test)
    if "head" in fragment:
        # For the GPU pair (decision 0056): validation answers to calibrate against, test answers for its gate.
        held_out = out_of_fold_logits(l2_normalize(train_embeddings), train_women, l2)
        test_women = np.array([e["gender"] == "female" for e in test])
        save_logits(
            out / LOGITS,
            body_validation=HeadAnswers(held_out, train_women, crop_ids("openimages", train)),
            body=HeadAnswers(head_logits(shipped, fragment["head"]), test_women, crop_ids("openimages", test)),
        )
    # Per-crop answers of the shipped file, for the reveal-rule rates in report.md (decision 0042).
    views = {"crop": female_probability(shipped, fragment)}
    for name, expand in config.REVEAL_VIEWS:
        view = embed(tflite_runner(ship), tensors(test_dir, test, spec, expand=expand))
        views[name] = female_probability(view, fragment)
    answers = reveal.document([e["gender"] for e in test], list(views.values()), list(views))
    (out / "answers.json").write_text(json.dumps(answers) + "\n")
    report = {
        "candidate": args.candidate,
        "license": candidate.license,
        "imageParameters": backbone.parameters(),
        "embeddingDim": int(test_embeddings.shape[1]),
        "inputSize": backbone.input_size,
        "linearL2": l2,
        "trainCrops": len(train),
        "embeddings": "shipped file" if args.ship_only else "torch",
        "testCrops": len(test),
        "metrics": metrics,
        "sizes": {**sizes, "gender": ship.stat().st_size},
        "latencyMs": {**latency, "gender": latency_ms(ship)},
        "contract": fragment,
    }
    (out / "classifier.json").write_text(json.dumps(report, indent=1) + "\n")
    for precision in precisions:
        (out / f"embedding-{precision}.tflite").unlink()
    print(json.dumps({k: v for k, v in report.items() if k != "contract"}, indent=1))


if __name__ == "__main__":
    main()
