"""Downloads the evaluation data. Runs in CI only; never in unit tests.

    python -m export.datasets --out data

- COCO val2017 (annotations CC BY 4.0; images under their Flickr licenses): person boxes for detector
  accuracy, and calibration images with permissive licenses for int8 quantization.
- Open Images V7 (annotations CC BY 4.0; images listed as CC BY 2.0): Man and Woman boxes. Crops from the
  validation split train the linear head; crops from the test split measure accuracy.
"""

from __future__ import annotations

import argparse
import csv
import json
import shutil
import time
import urllib.request
import zipfile
from collections import defaultdict
from collections.abc import Iterable
from concurrent.futures import ThreadPoolExecutor
from pathlib import Path

import numpy as np
from PIL import Image

# Changing anything in this file changes the dataset cache key in models.yml.
COCO_EVAL_PERSON_IMAGES = 500
COCO_EVAL_EMPTY_IMAGES = 100
COCO_CALIBRATION_IMAGES = 300
OPENIMAGES_TRAIN_PER_CLASS = 1000
OPENIMAGES_TEST_PER_CLASS = 500
SMOKE_IMAGES = 4
SEED = 20261215
USER_AGENT = "ghadd-ml-dataset/1.0"
COCO_ANNOTATIONS = "http://images.cocodataset.org/annotations/annotations_trainval2017.zip"
COCO_IMAGE = "http://images.cocodataset.org/val2017/{}"
OI_BOXES = {
    "validation": "https://storage.googleapis.com/openimages/v5/validation-annotations-bbox.csv",
    "test": "https://storage.googleapis.com/openimages/v5/test-annotations-bbox.csv",
}
OI_IMAGES = {
    "validation": "https://storage.googleapis.com/openimages/2018_04/validation/validation-images-with-rotation.csv",
    "test": "https://storage.googleapis.com/openimages/2018_04/test/test-images-with-rotation.csv",
}
OI_IMAGE = "https://s3.amazonaws.com/open-images-dataset/{}/{}.jpg"
OI_GENDERS = {"/m/03bt1vf": "female", "/m/04yx4": "male"}
CC_BY_2 = "https://creativecommons.org/licenses/by/2.0/"
MAX_PER_IMAGE = 3
MIN_CROP_HEIGHT = 48
CROP_MAX_SIDE = 384


def fetch(url: str, path: Path, attempts: int = 4) -> Path:
    path.parent.mkdir(parents=True, exist_ok=True)
    for attempt in range(attempts):
        try:
            request = urllib.request.Request(url, headers={"User-Agent": USER_AGENT})
            with urllib.request.urlopen(request, timeout=60) as response, path.with_suffix(".part").open("wb") as out:
                shutil.copyfileobj(response, out)
            path.with_suffix(".part").rename(path)
            return path
        except OSError:
            if attempt == attempts - 1:
                raise
            time.sleep(2**attempt)
    return path


def fetch_many(jobs: Iterable[tuple[str, Path]], workers: int = 32) -> dict[Path, bool]:
    def run(job: tuple[str, Path]) -> tuple[Path, bool]:
        url, path = job
        if path.exists():
            return path, True
        try:
            fetch(url, path)
            return path, True
        except OSError:
            return path, False

    with ThreadPoolExecutor(workers) as pool:
        return dict(pool.map(run, list(jobs)))


def permissive_licenses(licenses: list[dict]) -> set[int]:
    return {
        entry["id"] for entry in licenses if "NonCommercial" not in entry["name"] and "NoDerivs" not in entry["name"]
    }


def build_coco(out: Path, raw: Path, rng: np.random.Generator) -> None:
    archive = fetch(COCO_ANNOTATIONS, raw / "annotations_trainval2017.zip")
    with zipfile.ZipFile(archive) as zf:
        data = json.loads(zf.read("annotations/instances_val2017.json"))
    categories = sorted(c["id"] for c in data["categories"])
    names = {c["id"]: c["name"] for c in data["categories"]}
    person = next(c["id"] for c in data["categories"] if c["name"] == "person")
    by_image: dict[int, list[dict]] = defaultdict(list)
    for annotation in data["annotations"]:
        by_image[annotation["image_id"]].append(annotation)
    images = {image["id"]: image for image in data["images"]}

    def has_person(image_id: int, crowd: bool) -> bool:
        return any(a["category_id"] == person and bool(a["iscrowd"]) == crowd for a in by_image[image_id])

    ids = sorted(images)
    with_people = [i for i in ids if has_person(i, False) and not has_person(i, True)]
    without_people = [i for i in ids if not any(a["category_id"] == person for a in by_image[i])]
    eval_ids = list(rng.choice(with_people, COCO_EVAL_PERSON_IMAGES, replace=False))
    eval_ids += list(rng.choice(without_people, COCO_EVAL_EMPTY_IMAGES, replace=False))
    allowed = permissive_licenses(data["licenses"])
    taken = set(eval_ids)
    rest = [i for i in ids if i not in taken and images[i]["license"] in allowed]
    calib_ids = list(rng.choice(rest, COCO_CALIBRATION_IMAGES, replace=False))

    eval_dir, calib_dir = out / "coco" / "eval", out / "coco" / "calib"
    jobs = [(COCO_IMAGE.format(images[i]["file_name"]), eval_dir / "images" / images[i]["file_name"]) for i in eval_ids]
    jobs += [
        (COCO_IMAGE.format(images[i]["file_name"]), calib_dir / "images" / images[i]["file_name"]) for i in calib_ids
    ]
    results = fetch_many(jobs)
    if not all(results.values()):
        raise RuntimeError(f"{sum(not ok for ok in results.values())} COCO images failed to download")

    entries = []
    for i in sorted(eval_ids):
        boxes = [
            [a["bbox"][0], a["bbox"][1], a["bbox"][0] + a["bbox"][2], a["bbox"][1] + a["bbox"][3]]
            for a in by_image[i]
            if a["category_id"] == person and not a["iscrowd"]
        ]
        image = images[i]
        entries.append({"file": image["file_name"], "width": image["width"], "height": image["height"], "boxes": boxes})
    (eval_dir / "people.json").write_text(json.dumps({"images": entries}))

    labels = calib_dir / "labels"
    labels.mkdir(parents=True, exist_ok=True)
    for i in calib_ids:
        image = images[i]
        lines = []
        for a in by_image[i]:
            if a["iscrowd"]:
                continue
            x, y, w, h = a["bbox"]
            width, height = image["width"], image["height"]
            cx, cy = (x + w / 2) / width, (y + h / 2) / height
            lines.append(f"{categories.index(a['category_id'])} {cx:.6f} {cy:.6f} {w / width:.6f} {h / height:.6f}")
        (labels / Path(image["file_name"]).with_suffix(".txt").name).write_text(
            "\n".join(lines) + "\n" if lines else ""
        )
    (calib_dir / "names.json").write_text(json.dumps([names[c] for c in categories]))


def _read_csv(path: Path) -> Iterable[dict[str, str]]:
    with path.open(newline="", encoding="utf-8") as handle:
        yield from csv.DictReader(handle)


def tags_for(row: dict[str, str]) -> list[str]:
    tags = []
    if float(row["YMax"]) - float(row["YMin"]) < 0.15:
        tags.append("small")
    if row["IsOccluded"] == "1" or row["IsTruncated"] == "1":
        tags.append("partial")
    return tags


def choose_boxes(rows: list[dict[str, str]], per_class: int, rng: np.random.Generator) -> list[dict[str, str]]:
    """Picks up to per_class boxes per gender in random order, at most MAX_PER_IMAGE per image."""
    chosen: list[dict[str, str]] = []
    per_image: dict[str, int] = defaultdict(int)
    for gender in ("female", "male"):
        pool = [r for r in rows if OI_GENDERS[r["LabelName"]] == gender]
        taken = 0
        for index in rng.permutation(len(pool)):
            row = pool[index]
            if per_image[row["ImageID"]] >= MAX_PER_IMAGE:
                continue
            per_image[row["ImageID"]] += 1
            chosen.append(row)
            taken += 1
            if taken >= per_class:
                break
    return chosen


def build_openimages(split: str, name: str, per_class: int, out: Path, raw: Path, rng: np.random.Generator) -> None:
    boxes_csv = fetch(OI_BOXES[split], raw / f"oi-{split}-boxes.csv")
    images_csv = fetch(OI_IMAGES[split], raw / f"oi-{split}-images.csv")
    licensed = {
        row["ImageID"]: row
        for row in _read_csv(images_csv)
        if row["License"] == CC_BY_2 and row["Rotation"] in ("", "0", "0.0")
    }
    rows = [
        row
        for row in _read_csv(boxes_csv)
        if row["LabelName"] in OI_GENDERS
        and row["IsGroupOf"] == "0"
        and row["IsDepiction"] == "0"
        and row["ImageID"] in licensed
        and float(row["YMax"]) - float(row["YMin"]) >= 0.1
        and float(row["XMax"]) - float(row["XMin"]) >= 0.03
    ]
    chosen = choose_boxes(rows, int(per_class * 1.15), rng)
    image_dir = raw / f"oi-{split}"
    results = fetch_many(
        (OI_IMAGE.format(split, i), image_dir / f"{i}.jpg") for i in sorted({r["ImageID"] for r in chosen})
    )

    crop_dir = out / "openimages" / name
    crop_dir.mkdir(parents=True, exist_ok=True)
    counts: dict[str, int] = defaultdict(int)
    entries = []
    by_image: dict[str, list[dict[str, str]]] = defaultdict(list)
    for row in chosen:
        by_image[row["ImageID"]].append(row)
    for image_id in sorted(by_image):
        path = image_dir / f"{image_id}.jpg"
        if not results.get(path):
            continue
        try:
            with Image.open(path) as opened:
                image = opened.convert("RGB")
        except OSError:
            continue
        for k, row in enumerate(by_image[image_id]):
            gender = OI_GENDERS[row["LabelName"]]
            if counts[gender] >= per_class:
                continue
            box = (
                float(row["XMin"]) * image.width,
                float(row["YMin"]) * image.height,
                float(row["XMax"]) * image.width,
                float(row["YMax"]) * image.height,
            )
            if box[3] - box[1] < MIN_CROP_HEIGHT:
                continue
            person = image.crop(tuple(round(v) for v in box))
            person.thumbnail((CROP_MAX_SIDE, CROP_MAX_SIDE), Image.Resampling.BILINEAR)
            file = f"{image_id}_{k}.jpg"
            person.save(crop_dir / file, quality=92)
            counts[gender] += 1
            source = licensed[image_id]
            entries.append(
                {
                    "file": file,
                    "gender": gender,
                    "tags": tags_for(row),
                    "author": source["Author"],
                    "url": source["OriginalLandingURL"],
                    "license": CC_BY_2,
                }
            )
    (crop_dir / "crops.json").write_text(json.dumps(entries, indent=1))
    print(f"openimages {name}: {dict(counts)}")
    if name == "test":
        save_smoke_images(by_image, image_dir, licensed, out / "smoke", rng)


def save_smoke_images(
    by_image: dict[str, list[dict[str, str]]], image_dir: Path, licensed: dict, out: Path, rng: np.random.Generator
) -> None:
    """Keeps a few test images with one large person for the LiteRT smoke test."""
    out.mkdir(parents=True, exist_ok=True)
    candidates = [
        i
        for i, rows in sorted(by_image.items())
        if len(rows) == 1
        and float(rows[0]["YMax"]) - float(rows[0]["YMin"]) >= 0.5
        and (image_dir / f"{i}.jpg").exists()
    ]
    picked = rng.choice(candidates, min(SMOKE_IMAGES, len(candidates)), replace=False)
    entries, labels = [], []
    for image_id in sorted(picked):
        with Image.open(image_dir / f"{image_id}.jpg") as opened:
            image = opened.convert("RGB")
        image.thumbnail((1024, 1024), Image.Resampling.BILINEAR)
        image.save(out / f"{image_id}.jpg", quality=92)
        row = by_image[image_id][0]
        box = [float(row[k]) * (image.width if k[0] == "X" else image.height) for k in ("XMin", "YMin", "XMax", "YMax")]
        labels.append(
            {
                "file": f"{image_id}.jpg",
                "people": [{"box": box, "gender": OI_GENDERS[row["LabelName"]], "tags": tags_for(row)}],
            }
        )
        source = licensed[image_id]
        entries.append(
            {
                "file": f"{image_id}.jpg",
                "gender": OI_GENDERS[by_image[image_id][0]["LabelName"]],
                "author": source["Author"],
                "url": source["OriginalLandingURL"],
                "license": CC_BY_2,
            }
        )
    (out / "images.json").write_text(json.dumps(entries, indent=1))
    # Labels in the eval harness format. Other people in these images are not labeled.
    (out / "labels.json").write_text(json.dumps({"version": 1, "images": labels}, indent=1))


def load_crops(directory: Path) -> list[dict]:
    return json.loads((directory / "crops.json").read_text())


def main() -> None:
    parser = argparse.ArgumentParser()
    parser.add_argument("--out", type=Path, default=Path("data"))
    parser.add_argument("--raw", type=Path, default=Path("build/raw"))
    args = parser.parse_args()
    rng = np.random.default_rng(SEED)
    build_coco(args.out, args.raw, rng)
    build_openimages("validation", "train", OPENIMAGES_TRAIN_PER_CLASS, args.out, args.raw, rng)
    build_openimages("test", "test", OPENIMAGES_TEST_PER_CLASS, args.out, args.raw, rng)
    shutil.rmtree(args.raw, ignore_errors=True)


if __name__ == "__main__":
    main()
