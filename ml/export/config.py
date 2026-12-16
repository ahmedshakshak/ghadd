"""What the models workflow exports and ships. Change the choices here, not in the workflow."""

from __future__ import annotations

import json
import sys
from dataclasses import dataclass

# Both models: input layout and letterbox padding. core:detection fills NHWC and pads with gray 114.
LAYOUT = "NHWC"
PAD_COLOR = (114, 114, 114)

# Detector: Ultralytics YOLO11n (AGPL-3.0), pinned weights.
DETECTOR_NAME = "yolo11n"
DETECTOR_WEIGHTS = "https://github.com/ultralytics/assets/releases/download/v8.3.0/yolo11n.pt"
DETECTOR_LICENSE = "AGPL-3.0"
DETECTOR_SIZES = (320, 384)
DETECTOR_PRECISIONS = ("fp32", "fp16", "w8a32", "int8")  # fp32 first: fp16 is cast from it
SHIP_DETECTOR_SIZE = 384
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
    notice: str = ""  # copyright and license text for NOTICE.txt
    image_size: int | None = None  # open_clip only: resample position embeddings to this input size


MIT_MICROSOFT = """MIT License. Copyright (c) Microsoft Corporation.
Permission is hereby granted, free of charge, to any person obtaining a copy of this software and associated
documentation files (the "Software"), to deal in the Software without restriction, including without limitation the
rights to use, copy, modify, merge, publish, distribute, sublicense, and/or sell copies of the Software, and to permit
persons to whom the Software is furnished to do so, subject to the following conditions: The above copyright notice
and this permission notice shall be included in all copies or substantial portions of the Software.
THE SOFTWARE IS PROVIDED "AS IS", WITHOUT WARRANTY OF ANY KIND, EXPRESS OR IMPLIED, INCLUDING BUT NOT LIMITED TO
THE WARRANTIES OF MERCHANTABILITY, FITNESS FOR A PARTICULAR PURPOSE AND NONINFRINGEMENT. IN NO EVENT SHALL THE
AUTHORS OR COPYRIGHT HOLDERS BE LIABLE FOR ANY CLAIM, DAMAGES OR OTHER LIABILITY, WHETHER IN AN ACTION OF CONTRACT,
TORT OR OTHERWISE, ARISING FROM, OUT OF OR IN CONNECTION WITH THE SOFTWARE OR THE USE OR OTHER DEALINGS IN THE
SOFTWARE."""

APACHE_META = """Perception Encoder. Copyright (c) Meta Platforms, Inc. and affiliates.
Licensed under the Apache License, Version 2.0 (https://www.apache.org/licenses/LICENSE-2.0).
Distributed on an "AS IS" BASIS, WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND.
Changes: converted to LiteRT, input size and weight precision changed, linear gender head added."""

MIT_OPENCLIP = """MIT License. OpenCLIP weights by LAION and the OpenCLIP authors.
See https://github.com/mlfoundations/open_clip/blob/main/LICENSE."""

CANDIDATES: dict[str, Candidate] = {
    "tinyclip-vit-8m-16": Candidate(
        "transformers",
        "wkcn/TinyCLIP-ViT-8M-16-Text-3M-YFCC15M",
        "MIT",
        "https://huggingface.co/wkcn/TinyCLIP-ViT-8M-16-Text-3M-YFCC15M",
        notice=MIT_MICROSOFT,
    ),
    "tinyclip-vit-40m-32": Candidate(
        "transformers",
        "wkcn/TinyCLIP-ViT-40M-32-Text-19M-LAION400M",
        "MIT",
        "https://huggingface.co/wkcn/TinyCLIP-ViT-40M-32-Text-19M-LAION400M",
        notice=MIT_MICROSOFT,
    ),
    "tinyclip-vit-39m-16": Candidate(
        "transformers",
        "wkcn/TinyCLIP-ViT-39M-16-Text-19M-YFCC15M",
        "MIT",
        "https://huggingface.co/wkcn/TinyCLIP-ViT-39M-16-Text-19M-YFCC15M",
        notice=MIT_MICROSOFT,
    ),
    "pe-core-t16-384": Candidate(
        "open_clip",
        "hf-hub:timm/PE-Core-T-16-384",
        "Apache-2.0",
        "https://huggingface.co/facebook/PE-Core-T16-384",
        notice=APACHE_META,
    ),
    "pe-core-t16-224": Candidate(
        "open_clip",
        "hf-hub:timm/PE-Core-T-16-384",
        "Apache-2.0",
        "https://huggingface.co/facebook/PE-Core-T16-384",
        notice=APACHE_META,
        image_size=224,
    ),
    "pe-core-s16-224": Candidate(
        "open_clip",
        "hf-hub:timm/PE-Core-S-16-384",
        "Apache-2.0",
        "https://huggingface.co/facebook/PE-Core-S16-384",
        notice=APACHE_META,
        image_size=224,
    ),
    "pe-core-s16-384": Candidate(
        "open_clip",
        "hf-hub:timm/PE-Core-S-16-384",
        "Apache-2.0",
        "https://huggingface.co/facebook/PE-Core-S16-384",
        notice=APACHE_META,
    ),
    "openclip-vit-b-32": Candidate(
        "open_clip",
        "ViT-B-32",
        "MIT",
        "https://huggingface.co/laion/CLIP-ViT-B-32-laion2B-s34B-b79K",
        pretrained="laion2b_s34b_b79k",
        notice=MIT_OPENCLIP,
    ),
}

SHIP_CLASSIFIER = "tinyclip-vit-8m-16"
SHIP_CLASSIFIER_HEAD = "linear"  # "linear" (logits output) or "zero-shot" (embedding output + prompts)
CLASSIFIER_PRECISION = "w8a32"
CLASSIFIER_PRECISIONS = ("fp32", "fp16", "w8a32")  # measured; CLASSIFIER_PRECISION is shipped
CROP_EXPAND = 0.0

# Reveal-rule check (decision 0042, eval/reveal.py): more views of each test crop, as (name, crop expand). A
# negative expand trims each side, like a detector box that differs a little on the next capture.
REVEAL_VIEWS = (("inset", -0.05),)
REVEAL_OLD_THRESHOLD = 0.85
REVEAL_VOTE_THRESHOLDS = (0.9, 0.92, 0.95)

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

if __name__ == "__main__":
    if sys.argv[1:] == ["--candidates"]:
        print(json.dumps(sorted(CANDIDATES)))
    elif sys.argv[1:] == ["--ship-classifier"]:
        print(SHIP_CLASSIFIER)
