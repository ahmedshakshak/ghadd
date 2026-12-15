"""What the models workflow exports and ships. Change the choices here, not in the workflow."""

from __future__ import annotations

import json
import sys
from dataclasses import dataclass

# Detector: Ultralytics YOLO11n (AGPL-3.0), pinned weights.
DETECTOR_NAME = "yolo11n"
DETECTOR_WEIGHTS = "https://github.com/ultralytics/assets/releases/download/v8.3.0/yolo11n.pt"
DETECTOR_LICENSE = "AGPL-3.0"
DETECTOR_SIZES = (320, 384)
DETECTOR_PRECISIONS = ("fp32", "w8a32", "int8")
SHIP_DETECTOR_SIZE = 320
SHIP_DETECTOR_PRECISION = "int8"
SCORE_THRESHOLD = 0.25
IOU_THRESHOLD = 0.7
REPORT_SCORE_THRESHOLDS = (0.15, 0.25, 0.35)


@dataclass(frozen=True)
class Candidate:
    loader: str  # "transformers" (CLIPModel) or "open_clip"
    model: str
    license: str
    source: str
    pretrained: str | None = None


CANDIDATES: dict[str, Candidate] = {
    "tinyclip-vit-8m-16": Candidate(
        "transformers",
        "wkcn/TinyCLIP-ViT-8M-16-Text-3M-YFCC15M",
        "MIT",
        "https://huggingface.co/wkcn/TinyCLIP-ViT-8M-16-Text-3M-YFCC15M",
    ),
    "tinyclip-vit-40m-32": Candidate(
        "transformers",
        "wkcn/TinyCLIP-ViT-40M-32-Text-19M-LAION400M",
        "MIT",
        "https://huggingface.co/wkcn/TinyCLIP-ViT-40M-32-Text-19M-LAION400M",
    ),
    "tinyclip-vit-39m-16": Candidate(
        "transformers",
        "wkcn/TinyCLIP-ViT-39M-16-Text-19M-YFCC15M",
        "MIT",
        "https://huggingface.co/wkcn/TinyCLIP-ViT-39M-16-Text-19M-YFCC15M",
    ),
    "pe-core-t16-384": Candidate(
        "open_clip",
        "hf-hub:timm/PE-Core-T-16-384",
        "Apache-2.0",
        "https://huggingface.co/facebook/PE-Core-T16-384",
    ),
    "pe-core-s16-384": Candidate(
        "open_clip",
        "hf-hub:timm/PE-Core-S-16-384",
        "Apache-2.0",
        "https://huggingface.co/facebook/PE-Core-S16-384",
    ),
    "openclip-vit-b-32": Candidate(
        "open_clip",
        "ViT-B-32",
        "MIT",
        "https://huggingface.co/laion/CLIP-ViT-B-32-laion2B-s34B-b79K",
        pretrained="laion2b_s34b_b79k",
    ),
}

SHIP_CLASSIFIER = "tinyclip-vit-8m-16"
SHIP_CLASSIFIER_HEAD = "linear"  # "linear" (logits output) or "zero-shot" (embedding output + prompts)
CLASSIFIER_PRECISION = "w8a32"
CROP_EXPAND = 0.0

PROMPTS: dict[str, tuple[str, ...]] = {
    "female": (
        "a photo of a woman.",
        "a photo of a woman seen from behind.",
        "a photo of a woman wearing a hijab.",
        "a photo of a woman's body.",
        "a photo of a girl.",
    ),
    "male": (
        "a photo of a man.",
        "a photo of a man seen from behind.",
        "a photo of a man with a beard.",
        "a photo of a man's body.",
        "a photo of a boy.",
    ),
}

# Evaluation data, downloaded in CI only.
COCO_EVAL_PERSON_IMAGES = 500
COCO_EVAL_EMPTY_IMAGES = 100
COCO_CALIBRATION_IMAGES = 300
OPENIMAGES_TRAIN_PER_CLASS = 1000
OPENIMAGES_TEST_PER_CLASS = 500
SMOKE_IMAGES = 4
SEED = 20261215

if __name__ == "__main__":
    if sys.argv[1:] == ["--candidates"]:
        print(json.dumps(sorted(CANDIDATES)))
    elif sys.argv[1:] == ["--ship-classifier"]:
        print(SHIP_CLASSIFIER)
