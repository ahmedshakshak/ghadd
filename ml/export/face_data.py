"""Downloads the face data and builds the face crops. Runs in CI only; never in unit tests.

    python -m export.face_data --out data-faces

Needs numpy, pillow, pyarrow and ai-edge-litert (no PyTorch).

- The MediaPipe BlazeFace models (Apache-2.0), pinned by sha256: `models/<name>.tflite`.
- FairFace (CC BY 4.0, Kärkkäinen and Joo), images with padding 1.25, from the Hugging Face mirror pinned by
  revision. The shipped face detector finds the face in each image, as the phone would, and the face crop is saved.
  Ages 0-9 are left out: the shield's targets are teenagers and adults.
  - `fairface/train`: crops from one train shard. Half of them come from the image shrunk to 15-60%, so the head
    also learns small, blurry faces.
  - `fairface/test`: crops from the validation split.
  - `fairface/test-small`: the same validation images shrunk to a quarter (faces of about 30 px), like faces in
    a feed.
- `fairface/detection.json`: how often each face detector finds a face in these images.
- `portraits/`: other validation images, whole and shrunk to at most 384 px like the Open Images person crops,
  labeled with the person's gender. They stand for close-ups and selfies in a feed: the person box is the image.
- `parity/`: a few validation images for the check against MediaPipe's own decoder (export/face_parity.py).
"""

from __future__ import annotations

import argparse
import io
import json
from collections import defaultdict
from collections.abc import Iterator
from pathlib import Path

import numpy as np
from PIL import Image

from export import config
from export.datasets import fetch
from ghadd_ml.boxes import crop
from ghadd_ml.contract import sha256_file
from ghadd_ml.faces import FaceDetector

# Changing anything in this file or the face detector settings in config.py changes the cache key in models.yml.
FAIRFACE_REVISION = "54d573cdb8b5af490ba8da9da2799628f6e5c496"
FAIRFACE_URL = "https://huggingface.co/datasets/HuggingFaceM4/FairFace/resolve/{}/1.25/{}"
FAIRFACE_FILES = {
    "train": "train-00000-of-00004-e715178553977907.parquet",
    "validation": "validation-00000-of-00001-09e3e67bb00ab4ec.parquet",
}
FAIRFACE_LICENSE = "https://creativecommons.org/licenses/by/4.0/"
AGES = ("0-2", "3-9", "10-19", "20-29", "30-39", "40-49", "50-59", "60-69", "70+")
GENDERS = ("male", "female")  # FairFace label order
RACES = ("East Asian", "Indian", "Black", "White", "Middle Eastern", "Latino Hispanic", "Southeast Asian")
MIN_AGE = 2  # index into AGES: 10-19 and older
TRAIN_PER_CLASS = 4000
TEST_PER_CLASS = 1000
SMALL_SCALE = 0.25
TRAIN_SHRINK = (0.15, 0.6)
PARITY_IMAGES = 40
PORTRAITS_PER_CLASS = 500
PORTRAIT_MAX_SIDE = 384
CROP_MAX_SIDE = 224
SEED = 20261216


def fetch_detectors(out: Path) -> dict[str, Path]:
    paths = {}
    for name, model in config.FACE_DETECTORS.items():
        path = fetch(model.url, out / "models" / f"{name}.tflite")
        if sha256_file(path) != model.sha256 or path.stat().st_size != model.size:
            raise RuntimeError(f"{name}: downloaded file does not match the pinned sha256 and size")
        paths[name] = path
    return paths


def detectors(paths: dict[str, Path]) -> dict[str, FaceDetector]:
    from ghadd_ml.shield import tflite_outputs_runner

    return {
        name: FaceDetector(config.face_detector_fragment(name), tflite_outputs_runner(path))
        for name, path in paths.items()
    }


def rows(path: Path) -> Iterator[dict]:
    import pyarrow.parquet as pq

    for batch in pq.ParquetFile(path).iter_batches(batch_size=256, columns=["image", "age", "gender", "race"]):
        yield from batch.to_pylist()


def sample(path: Path, per_class: int, rng: np.random.Generator) -> list[dict]:
    """Random rows, at most per_class per gender, ages 10 and up."""
    pool: dict[str, list[dict]] = defaultdict(list)
    for row in rows(path):
        if row["age"] >= MIN_AGE:
            pool[GENDERS[row["gender"]]].append(row)
    chosen = []
    for gender in GENDERS:
        picks = rng.permutation(len(pool[gender]))[: int(per_class * 1.1)]  # spare rows for missed faces
        chosen += [pool[gender][i] for i in sorted(picks)]
    return chosen


def split_rows(rows: list[dict], first_per_class: int) -> tuple[list[dict], list[dict]]:
    """Splits sampled rows into two image sets with no image in both: about 1.1 x first_per_class rows of
    each gender go to the first (spares for missed faces), the rest to the second."""
    first, second = [], []
    seen: dict[int, int] = defaultdict(int)
    for row in rows:
        seen[row["gender"]] += 1
        (first if seen[row["gender"]] <= int(first_per_class * 1.1) else second).append(row)
    return first, second


def shrink(image: Image.Image, scale: float) -> Image.Image:
    size = (max(1, round(image.width * scale)), max(1, round(image.height * scale)))
    return image.resize(size, Image.Resampling.BILINEAR)


def build_set(
    name: str,
    chosen: list[dict],
    per_class: int,
    out: Path,
    found: dict[str, FaceDetector],
    rng: np.random.Generator,
    scale: float | tuple[float, float] | None = None,
) -> dict[str, dict[str, int]]:
    """Saves one face crop per image, found by the shipped detector. Returns detection counts per detector."""
    folder = out / "fairface" / name
    folder.mkdir(parents=True, exist_ok=True)
    counts: dict[str, int] = defaultdict(int)
    detection = {d: {"images": 0, "found": 0} for d in found}
    entries = []
    for k, row in enumerate(chosen):
        gender = GENDERS[row["gender"]]
        if counts[gender] >= per_class:
            continue
        image = Image.open(io.BytesIO(row["image"]["bytes"])).convert("RGB")
        if isinstance(scale, tuple):
            # Half the train images stay as they are; the other half are shrunk.
            image = shrink(image, rng.uniform(*scale)) if rng.random() < 0.5 else image
        elif scale is not None:
            image = shrink(image, scale)
        region = [0, 0, image.width, image.height]
        best = {d: detector.best(image, region) for d, detector in found.items()}
        for d, face in best.items():
            detection[d]["images"] += 1
            detection[d]["found"] += face is not None
        if best[config.SHIP_FACE_DETECTOR] is None:
            continue
        box, score = best[config.SHIP_FACE_DETECTOR]
        face = crop(image, box, config.FACE_CROP_EXPAND)
        face.thumbnail((CROP_MAX_SIDE, CROP_MAX_SIDE), Image.Resampling.BILINEAR)
        file = f"{name}-{k:05d}.jpg"
        face.save(folder / file, quality=92)
        counts[gender] += 1
        entries.append(
            {
                "file": file,
                "gender": gender,
                "race": RACES[row["race"]],
                "age": AGES[row["age"]],
                "faceScore": round(score, 4),
                "faceSize": round(float(min(box[2] - box[0], box[3] - box[1])), 1),
                "tags": ["small"] if min(box[2] - box[0], box[3] - box[1]) < 40 else [],
                "license": FAIRFACE_LICENSE,
            }
        )
    (folder / "crops.json").write_text(json.dumps(entries, indent=1))
    print(f"fairface {name}: {dict(counts)}; detection {detection}", flush=True)
    return detection


def save_portraits(chosen: list[dict], out: Path) -> None:
    """Whole images as person crops, in the Open Images crops.json format."""
    folder = out / "portraits"
    folder.mkdir(parents=True, exist_ok=True)
    counts: dict[str, int] = defaultdict(int)
    entries = []
    for k, row in enumerate(chosen):
        gender = GENDERS[row["gender"]]
        if counts[gender] >= PORTRAITS_PER_CLASS:
            continue
        image = Image.open(io.BytesIO(row["image"]["bytes"])).convert("RGB")
        image.thumbnail((PORTRAIT_MAX_SIDE, PORTRAIT_MAX_SIDE), Image.Resampling.BILINEAR)
        file = f"portrait-{k:05d}.jpg"
        image.save(folder / file, quality=92)
        counts[gender] += 1
        entries.append(
            {
                "file": file,
                "gender": gender,
                "race": RACES[row["race"]],
                "age": AGES[row["age"]],
                "tags": [],
                "license": FAIRFACE_LICENSE,
            }
        )
    (folder / "crops.json").write_text(json.dumps(entries, indent=1))
    print(f"portraits: {dict(counts)}", flush=True)


def save_parity(chosen: list[dict], out: Path, rng: np.random.Generator) -> None:
    folder = out / "parity"
    folder.mkdir(parents=True, exist_ok=True)
    for k in rng.permutation(len(chosen))[:PARITY_IMAGES]:
        Image.open(io.BytesIO(chosen[k]["image"]["bytes"])).convert("RGB").save(folder / f"{k:05d}.jpg", quality=95)


def main() -> None:
    parser = argparse.ArgumentParser()
    parser.add_argument("--out", type=Path, default=Path("data-faces"))
    parser.add_argument("--raw", type=Path, default=Path("build/raw-faces"))
    args = parser.parse_args()
    rng = np.random.default_rng(SEED)
    found = detectors(fetch_detectors(args.out))
    parquet = {
        split: fetch(FAIRFACE_URL.format(FAIRFACE_REVISION, file), args.raw / file)
        for split, file in FAIRFACE_FILES.items()
    }
    train = sample(parquet["train"], TRAIN_PER_CLASS, rng)
    validation = sample(parquet["validation"], TEST_PER_CLASS + PORTRAITS_PER_CLASS, rng)
    # Each gender's rows come in a block: the first rows of each block test faces, the rest are portraits.
    test, portraits = split_rows(validation, TEST_PER_CLASS)
    detection = {
        "train": build_set("train", train, TRAIN_PER_CLASS, args.out, found, rng, TRAIN_SHRINK),
        "test": build_set("test", test, TEST_PER_CLASS, args.out, found, rng),
        "test-small": build_set("test-small", test, TEST_PER_CLASS, args.out, found, rng, SMALL_SCALE),
    }
    (args.out / "fairface" / "detection.json").write_text(json.dumps(detection, indent=1) + "\n")
    save_parity(test, args.out, rng)
    save_portraits(portraits, args.out)


if __name__ == "__main__":
    main()
