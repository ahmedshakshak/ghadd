"""Downloads the data for the child head benchmark. Runs in CI only; never in unit tests. Nothing here ships.

    python -m export.child_data --out data-child

Needs numpy, pillow and pyarrow (no PyTorch, no LiteRT).

- FairFace (CC BY 4.0, Karkkainen and Joo), images with padding 1.25, from the Hugging Face mirror and revision
  that export/face_data.py pins. Labels from the age field: child = 0-2 and 3-9; adult = 10-19 and older.
  - `train/`: one train shard. Children and adults in equal numbers, each half girls or women, half boys or men.
    Teenagers (10-19) are TEEN_SHARE of the adults, about three times their natural share: the 3-9 / 10-19
    boundary decides the safety numbers. About 10% spare images for missed faces.
  - `test/`: the validation split, at most TEST_PER_CELL images per age group and gender.
  - Each folder has the original image bytes and `labels.json`.
- `models/`: the shipped face detector (BlazeFace short range), pinned by sha256.

export/child_head.py finds the faces, trains the head and runs the benchmark.
"""

from __future__ import annotations

import argparse
import io
import json
from collections import defaultdict
from collections.abc import Callable, Hashable, Iterable
from pathlib import Path

import numpy as np
from PIL import Image

from export import config, face_data
from export.datasets import fetch
from ghadd_ml.contract import sha256_file

CHILD_AGES = ("0-2", "3-9")
TEEN_AGE = "10-19"
TRAIN_PER_CLASS = 2000
TEEN_SHARE = 0.3
SPARE = 1.1
TEST_PER_CELL = 200
SEED = 20261218


def is_child(age: str) -> bool:
    return age in CHILD_AGES


def labeled(row: dict) -> dict:
    """A FairFace row with readable labels. Keeps the image bytes when the row has them."""
    age = face_data.AGES[row["age"]]
    entry = {
        "age": age,
        "gender": face_data.GENDERS[row["gender"]],
        "race": face_data.RACES[row["race"]],
        "child": is_child(age),
    }
    if "image" in row:
        entry["image"] = row["image"]
    return entry


def pick(
    entries: Iterable[dict], key: Callable[[dict], Hashable], quotas: dict[Hashable, int], rng: np.random.Generator
) -> list[dict]:
    """At most quotas[key] random entries per key, in their original order. Keys without a quota are skipped."""
    pool: dict[Hashable, list[int]] = defaultdict(list)
    listed = list(entries)
    for i, entry in enumerate(listed):
        if key(entry) in quotas:
            pool[key(entry)].append(i)
    chosen: list[int] = []
    for k, quota in quotas.items():
        indices = pool.get(k, [])
        chosen += [indices[j] for j in rng.permutation(len(indices))[:quota]]
    return [listed[i] for i in sorted(chosen)]


def train_group(entry: dict) -> tuple[str, str]:
    group = "child" if entry["child"] else "teen" if entry["age"] == TEEN_AGE else "older"
    return group, entry["gender"]


def train_quotas(per_class: int = TRAIN_PER_CLASS, teen_share: float = TEEN_SHARE, spare: float = SPARE) -> dict:
    """Per (group, gender): children and adults in equal numbers, half of each gender."""
    half = round(per_class * spare) // 2
    teens = round(half * teen_share)
    quotas = {}
    for gender in face_data.GENDERS:
        quotas[("child", gender)] = half
        quotas[("teen", gender)] = teens
        quotas[("older", gender)] = half - teens
    return quotas


def validation_group(entry: dict) -> tuple[str, str]:
    return entry["age"], entry["gender"]


def validation_quotas(per_cell: int = TEST_PER_CELL) -> dict:
    return {(age, gender): per_cell for age in face_data.AGES for gender in face_data.GENDERS}


def save(entries: list[dict], folder: Path, prefix: str) -> None:
    """Writes the original image bytes and labels.json."""
    folder.mkdir(parents=True, exist_ok=True)
    labels = []
    for k, entry in enumerate(entries):
        data = entry["image"]["bytes"]
        with Image.open(io.BytesIO(data)) as image:
            extension = (image.format or "jpeg").lower().replace("jpeg", "jpg")
        file = f"{prefix}-{k:05d}.{extension}"
        (folder / file).write_bytes(data)
        labels.append({"file": file, **{name: value for name, value in entry.items() if name != "image"}})
    (folder / "labels.json").write_text(json.dumps(labels, indent=1) + "\n")
    counts: dict[str, int] = defaultdict(int)
    for entry in labels:
        counts[f"{entry['age']} {entry['gender']}"] += 1
    print(f"{prefix}: {len(labels)} images; {dict(sorted(counts.items()))}", flush=True)


def fetch_detector(out: Path) -> Path:
    model = config.FACE_DETECTORS[config.SHIP_FACE_DETECTOR]
    path = fetch(model.url, out / "models" / f"{config.SHIP_FACE_DETECTOR}.tflite")
    if sha256_file(path) != model.sha256 or path.stat().st_size != model.size:
        raise RuntimeError("downloaded face detector does not match the pinned sha256 and size")
    return path


def main() -> None:
    parser = argparse.ArgumentParser()
    parser.add_argument("--out", type=Path, default=Path("data-child"))
    parser.add_argument("--raw", type=Path, default=Path("build/raw-faces"))
    args = parser.parse_args()
    rng = np.random.default_rng(SEED)
    fetch_detector(args.out)
    parquet = {
        split: fetch(face_data.FAIRFACE_URL.format(face_data.FAIRFACE_REVISION, file), args.raw / file)
        for split, file in face_data.FAIRFACE_FILES.items()
    }
    train = pick(map(labeled, face_data.rows(parquet["train"])), train_group, train_quotas(), rng)
    save(train, args.out / "train", "train")
    test = pick(map(labeled, face_data.rows(parquet["validation"])), validation_group, validation_quotas(), rng)
    save(test, args.out / "test", "test")


if __name__ == "__main__":
    main()
