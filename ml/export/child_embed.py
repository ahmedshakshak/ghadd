"""Face embeddings for the child head benchmark (second try). Runs in CI only. Nothing here ships.

    python -m export.child_embed --part train-0 --models build/models --out build/embed

- Models: the released face_detector.tflite, gender.tflite and models.json. Faces are cut as the face path cuts them.
- Parts:
  - `train-0` to `train-3`: one FairFace train shard each. Every face aged 0-19 and a share of the older ones, once as
    it is and once shrunk to 15-60%, like small faces in a feed.
  - `validation`, `validation-small`: the whole FairFace validation split, as it is or shrunk to a quarter.
  - `openimages`: person crops from everyday photos. `oi-train` (Man, Woman) trains; `oi-adults` (Man, Woman) and
    `oi-children` (Boy, Girl) test. Open Images gives no ages, and a "Girl" there can be a teenager or older.
  - `gpu-0` to `gpu-3`: the validation split again, on the encoder for phone GPUs (decision 0057). Every face aged
    0-9, and a third of the rest.
- Views: the train sets have one per image. The test sets have config-style trims, which stand for later captures.

Writes <out>/<set>.npz: `embeddings` (images, views, dim), float16, L2-normalized, NaN where no face was found, and
`age` (index into face_data.AGES, -1 when unknown), `female`, `image` (an id: versions of one image share it).
"""

from __future__ import annotations

import argparse
import io
import json
from collections.abc import Callable, Iterable, Mapping
from pathlib import Path

import numpy as np
from PIL import Image

from export import config, datasets, face_data
from ghadd_ml.boxes import crop, letterbox
from ghadd_ml.contract import sha256_file
from ghadd_ml.faces import FaceDetector, search_region
from ghadd_ml.gender import l2_normalize
from ghadd_ml.shield import tflite_outputs_runner, tflite_runner
from ghadd_ml.tensors import to_input

TRAIN_FILES = (
    "train-00000-of-00004-e715178553977907.parquet",
    "train-00001-of-00004-f38b58e3987f3fbf.parquet",
    "train-00002-of-00004-239e931aa9c3b3e6.parquet",
    "train-00003-of-00004-847c279691a19548.parquet",
)
GPU_SPLIT = 4
PARTS = (
    *(f"train-{i}" for i in range(len(TRAIN_FILES))),
    "validation",
    "validation-small",
    "openimages",
    *(f"gpu-{i}" for i in range(GPU_SPLIT)),
)
TEEN = face_data.AGES.index("10-19")
OLDER_SHARE = 0.27  # about 4,500 of each shard's faces aged 20 and up
SMALL_SCALE = 0.25
TEST_VIEWS = (0.0, -0.05, -0.10)
OI_TRAIN_PER_CLASS = 1500
OI_TEST_PER_CLASS = 1500
OI_CHILDREN_PER_CLASS = 500
OI_CHILDREN = {"/m/05r655": "female", "/m/01bl7v": "male"}  # Girl, Boy
SEED = 20261223
Embed = Callable[[Image.Image], "np.ndarray | None"]


def embedder(models: Path, gpu: bool = False) -> tuple[Embed, int]:
    """Finds the best face as the face path does and returns its normalized embedding, or None. `gpu`: with the encoder
    for phone GPUs."""
    spec = json.loads((models / "models.json").read_text())
    if gpu:
        spec["faceGender"] = spec["gpu"]["faceGender"]
    for part in ("faceDetector", "faceGender"):
        if sha256_file(models / spec[part]["file"]) != spec[part]["sha256"]:
            raise RuntimeError(f"{spec[part]['file']} does not match models.json")
    detector = FaceDetector(spec["faceDetector"], tflite_outputs_runner(models / spec["faceDetector"]["file"]))
    encode = tflite_runner(models / spec["faceGender"]["file"])
    return face_embedder(detector, encode, spec["faceGender"]), spec["faceGender"]["output"]["dim"]


def face_embedder(detector: FaceDetector, encode: Callable[[np.ndarray], np.ndarray], spec: Mapping) -> Embed:
    fusion = spec["fusion"]

    def embed(image: Image.Image) -> np.ndarray | None:
        best = detector.best(image, search_region([0, 0, image.width, image.height], config.FACE_REGION))
        if best is None:
            return None
        box, score = best
        if score < fusion["minFaceScore"] or min(box[2] - box[0], box[3] - box[1]) < fusion["minFaceSize"]:
            return None
        face = crop(image, box, spec["crop"]["expand"])
        square, _ = letterbox(face, spec["inputSize"], tuple(spec["resize"]["padColor"]))
        tensor = to_input(square, spec["normalize"]["mean"], spec["normalize"]["std"], spec["layout"])
        return l2_normalize(encode(tensor))[0]

    return embed


def embed_views(images: Iterable[Image.Image], embed: Embed, dim: int) -> np.ndarray:
    answers = [embed(image) for image in images]
    return np.array([np.full(dim, np.nan) if a is None else a for a in answers], dtype=np.float16)


def trims(image: Image.Image, views: Iterable[float] = TEST_VIEWS) -> list[Image.Image]:
    return [crop(image, [0, 0, image.width, image.height], v) if v else image for v in views]


def save(out: Path, name: str, rows: list[tuple[np.ndarray, int, bool, int]]) -> None:
    out.mkdir(parents=True, exist_ok=True)
    embeddings = np.array([row[0] for row in rows], dtype=np.float16)
    np.savez_compressed(
        out / f"{name}.npz",
        embeddings=embeddings,
        age=np.array([row[1] for row in rows], dtype=np.int8),
        female=np.array([row[2] for row in rows], dtype=bool),
        image=np.array([row[3] for row in rows], dtype=np.int64),
    )
    found = float(np.mean(~np.isnan(embeddings[:, 0, 0]))) if rows else 0.0
    print(f"{name}: {len(rows)} rows, face found in {found:.1%}", flush=True)


def decode(row: Mapping) -> Image.Image:
    return Image.open(io.BytesIO(row["image"]["bytes"])).convert("RGB")


def is_female(row: Mapping) -> bool:
    return face_data.GENDERS[row["gender"]] == "female"


def train_rows(rows: Iterable[Mapping], embed: Embed, dim: int, shard: int, rng: np.random.Generator) -> list[tuple]:
    done = []
    for i, row in enumerate(rows):
        if i % 2000 == 0:
            print(f"train-{shard}: image {i}", flush=True)
        if row["age"] > TEEN and rng.random() >= OLDER_SHARE:
            continue
        image = decode(row)
        for version in (image, face_data.shrink(image, rng.uniform(*face_data.TRAIN_SHRINK))):
            answer = embed_views([version], embed, dim)
            if not np.isnan(answer).any():
                done.append((answer, row["age"], is_female(row), shard * 1_000_000 + i))
    return done


def in_gpu_part(i: int, age: int, part: int) -> bool:
    return i % GPU_SPLIT == part and (age < TEEN or i // GPU_SPLIT % 3 == 0)


def test_rows(
    rows: Iterable[Mapping], embed: Embed, dim: int, scale: float | None, gpu_part: int | None = None
) -> list[tuple]:
    done = []
    for i, row in enumerate(rows):
        if gpu_part is not None and not in_gpu_part(i, row["age"], gpu_part):
            continue
        if i % 1000 == 0:
            print(f"validation: image {i}", flush=True)
        image = decode(row)
        image = face_data.shrink(image, scale) if scale else image
        done.append((embed_views(trims(image), embed, dim), row["age"], is_female(row), i))
    return done


def crop_rows(folder: Path, embed: Embed, dim: int, views: Iterable[float]) -> list[tuple]:
    done = []
    for i, entry in enumerate(datasets.load_crops(folder)):
        with Image.open(folder / entry["file"]) as opened:
            image = opened.convert("RGB")
        done.append((embed_views(trims(image, views), embed, dim), -1, entry["gender"] == "female", i))
    return done


def openimages(out: Path, raw: Path, embed: Embed, dim: int, rng: np.random.Generator) -> None:
    data = raw / "data"
    datasets.build_openimages("validation", "oi-train", OI_TRAIN_PER_CLASS, data, raw, rng)
    datasets.build_openimages("test", "oi-adults", OI_TEST_PER_CLASS, data, raw, rng)
    adults = datasets.OI_GENDERS
    datasets.OI_GENDERS = OI_CHILDREN
    try:
        datasets.build_openimages("test", "oi-children", OI_CHILDREN_PER_CLASS, data, raw, rng)
    finally:
        datasets.OI_GENDERS = adults
    for name, views in (("oi-train", (0.0,)), ("oi-adults", TEST_VIEWS), ("oi-children", TEST_VIEWS)):
        save(out, name, crop_rows(data / "openimages" / name, embed, dim, views))


def main() -> None:
    parser = argparse.ArgumentParser()
    parser.add_argument("--part", choices=PARTS, required=True)
    parser.add_argument("--models", type=Path, default=Path("build/models"))
    parser.add_argument("--out", type=Path, default=Path("build/embed"))
    parser.add_argument("--raw", type=Path, default=Path("build/raw-child"))
    args = parser.parse_args()
    rng = np.random.default_rng([SEED, PARTS.index(args.part)])
    gpu_part = int(args.part.removeprefix("gpu-")) if args.part.startswith("gpu-") else None
    embed, dim = embedder(args.models, gpu=gpu_part is not None)
    if args.part == "openimages":
        openimages(args.out, args.raw, embed, dim, rng)
        return
    shard = int(args.part.removeprefix("train-")) if args.part.startswith("train-") else None
    file = face_data.FAIRFACE_FILES["validation"] if shard is None else TRAIN_FILES[shard]
    path = datasets.fetch(face_data.FAIRFACE_URL.format(face_data.FAIRFACE_REVISION, file), args.raw / file)
    rows = face_data.rows(path)
    if shard is None:
        done = test_rows(rows, embed, dim, SMALL_SCALE if args.part == "validation-small" else None, gpu_part)
    else:
        done = train_rows(rows, embed, dim, shard, rng)
    save(args.out, args.part, done)


if __name__ == "__main__":
    main()
