"""What the models workflow exports and ships. Change the choices here, not in the workflow."""

from __future__ import annotations

import json
import math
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

SHIP_CLASSIFIER = "tinyclip-vit-39m-16"  # decision 0043: one encoder for the body and face heads
# "linear": head inside the file, logits output. "zero-shot": embedding output + prompts.
# "shared": embedding output; the linear head goes into models.json (`head`), with the prompts as a fallback for
# readers that do not know `head`. The face head uses the same file (decision 0043).
SHIP_CLASSIFIER_HEAD = "shared"
CLASSIFIER_PRECISION = "w8a32"
CLASSIFIER_PRECISIONS = ("fp32", "fp16", "w8a32")  # measured; CLASSIFIER_PRECISION is shipped
CROP_EXPAND = 0.0

# Reveal-rule check (decision 0042, eval/reveal.py): more views of each test crop, as (name, crop expand). A
# negative expand trims each side, like a detector box that differs a little on the next capture.
REVEAL_VIEWS = (("inset", -0.05),)
REVEAL_OLD_THRESHOLD = 0.85
REVEAL_VOTE_THRESHOLDS = (0.9, 0.92, 0.95)
# Sticky hide (decision 0044): one target vote at the user's sensitivity or more hides for good. Default 0.7.
REVEAL_STICKY_THRESHOLDS = (0.5, 0.7, 0.9)
SHIELD_STICKY = 0.7
SHIELD_VOTE = 0.92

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

# Face path (decision 0043): a face detector on the top of each person box, a face gender classifier on the
# face, and a rule that combines the face answer with the body answer.


@dataclass(frozen=True)
class FaceDetectorModel:
    url: str
    sha256: str
    size: int
    input_size: int
    anchors: tuple[tuple[int, int], ...]  # (stride, anchors per cell) per anchor group, in output order
    model_card: str


MEDIAPIPE_MODELS = "https://storage.googleapis.com/mediapipe-models/face_detector"
FACE_DETECTORS: dict[str, FaceDetectorModel] = {
    "blazeface-short-range": FaceDetectorModel(
        f"{MEDIAPIPE_MODELS}/blaze_face_short_range/float16/1/blaze_face_short_range.tflite",
        "b4578f35940bf5a1a655214a1cce5cab13eba73c1297cd78e1a04c2380b0152f",
        229746,
        128,
        ((8, 2), (16, 6)),
        "https://storage.googleapis.com/mediapipe-assets/MediaPipe%20BlazeFace%20Model%20Card%20(Short%20Range).pdf",
    ),
    "blazeface-full-range": FaceDetectorModel(
        f"{MEDIAPIPE_MODELS}/blaze_face_full_range/float16/1/blaze_face_full_range.tflite",
        "3698b18f063835bc609069ef052228fbe86d9c9a6dc8dcb7c7c2d69aed2b181b",
        1083786,
        192,
        ((4, 1),),
        "https://storage.googleapis.com/mediapipe-assets/MediaPipe%20BlazeFace%20Model%20Card%20(Full%20Range).pdf",
    ),
}
SHIP_FACE_DETECTOR = "blazeface-short-range"
FACE_DETECTOR_LICENSE = "Apache-2.0"
FACE_REGION = "topSquare"
FACE_PAD_COLOR = (0, 0, 0)  # MediaPipe pads its letterbox with black
FACE_NORMALIZE = {"mean": [0.5, 0.5, 0.5], "std": [0.5, 0.5, 0.5]}  # pixels to [-1, 1]
FACE_SCORE_THRESHOLD = 0.5  # MediaPipe's default
FACE_IOU_THRESHOLD = 0.3  # MediaPipe's face detection graphs

# Face gender: a linear head on a CLIP-style image encoder, trained on FairFace face crops.
FACE_GENDER_CANDIDATES = ("tinyclip-vit-8m-16", "pe-core-t16-224", "tinyclip-vit-39m-16")
SHIP_FACE_GENDER = "tinyclip-vit-39m-16"  # the body classifier's encoder: one file, two heads
FACE_CROP_EXPAND = 0.25  # grow the face box by a quarter of its size per side: hair, headscarf, chin
# Also train the face head on faces found in the Open Images person train crops (the body head's crops).
FACE_TRAIN_FROM_PERSON_CROPS = True
FACE_PROMPTS: dict[str, tuple[str, ...]] = {
    "female": (
        "a photo of a woman's face.",
        "a close-up photo of a woman.",
        "a photo of a woman wearing a hijab.",
        "a photo of a girl's face.",
    ),
    "male": (
        "a photo of a man's face.",
        "a close-up photo of a man.",
        "a photo of a man with a beard.",
        "a photo of a boy's face.",
    ),
}

# How face and body answers combine (ghadd_ml/faces.py: usable, combine). export.package picks the shipped values
# from FACE_FUSION_GRID (face_report.choose_fusion); these are the fallback when no grid row qualifies.
FACE_FUSION = {"minFaceScore": 0.5, "minFaceSize": 24.0, "faceSure": 0.95, "bodySure": 0.8}
# Faces from Open Images person train crops join the head's training data from this size, in pixels.
FACE_TRAIN_MIN_SIZE = 16.0
# report.md also shows these settings, so the shipped values can be chosen from data.
FACE_FUSION_GRID = {"minFaceSize": (16.0, 24.0, 32.0, 48.0), "faceSure": (0.9, 0.95), "bodySure": (0.8, 0.9)}
# Choosing the grid row: cost = WRONG_REVEAL_WEIGHT x wrong reveals + over-hides, summed over targets and sets, with
# the shield's vote and sticky thresholds. 10: decision 0042 kept 0.92 over 0.90 (2 fewer wrong reveals for 16 more
# over-hides) and over 0.95 (4 fewer for 60 more), so one wrong reveal weighs between 8 and 15 over-hides.
WRONG_REVEAL_WEIGHT = 10
FACE_SIZE_BUCKETS = (16, 24, 32, 48, 64)  # report face accuracy on person crops by face size, in pixels


def face_detector_fragment(name: str) -> dict:
    """The models.json `faceDetector` section without file, sha256 and size."""
    model = FACE_DETECTORS[name]
    anchors = [{"stride": s, "perCell": n} for s, n in model.anchors]
    count = sum(math.ceil(model.input_size / s) ** 2 * n for s, n in model.anchors)
    return {
        "name": name,
        "license": FACE_DETECTOR_LICENSE,
        "source": model.url,
        "weights": f"MediaPipe BlazeFace, unmodified. Model card: {model.model_card}",
        "precision": "fp16",
        "inputSize": model.input_size,
        "inputType": "float32",
        "layout": LAYOUT,
        "resize": {"mode": "letterbox", "padColor": list(FACE_PAD_COLOR)},
        "normalize": FACE_NORMALIZE,
        "region": {"mode": FACE_REGION},
        "output": {
            "format": "blazeface",
            "boxesShape": [1, count, 16],
            "scoresShape": [1, count, 1],
            "anchors": anchors,
            "anchorOffset": 0.5,
        },
        "scoreThreshold": FACE_SCORE_THRESHOLD,
        "iouThreshold": FACE_IOU_THRESHOLD,
    }


def face_data_key() -> str:
    """Cache key of the face data (export/face_data.py): its code and the face detector settings it uses."""
    import hashlib
    from dataclasses import asdict
    from pathlib import Path

    ml = Path(__file__).resolve().parents[1]
    digest = hashlib.sha256()
    for file in ("export/face_data.py", "ghadd_ml/blazeface.py", "ghadd_ml/faces.py", "ghadd_ml/boxes.py"):
        digest.update((ml / file).read_bytes())
    settings = {
        "detectors": {name: asdict(model) for name, model in FACE_DETECTORS.items()},
        "fragments": {name: face_detector_fragment(name) for name in FACE_DETECTORS},
        "ship": SHIP_FACE_DETECTOR,
        "expand": FACE_CROP_EXPAND,
    }
    digest.update(json.dumps(settings, sort_keys=True).encode())
    return "ml-faces-" + digest.hexdigest()[:16]


# Classifier speed variants (export/variants.py, export/variants_report.py). Benchmark files, except
# SHIP_GPU_VARIANT below. Weak Mali phones (Galaxy A13, M31) run the shipped encoder on the CPU: 1.2-2.9 s per
# person (2026-12-18).


@dataclass(frozen=True)
class SpeedVariant:
    input_size: int
    precision: str  # "fp16", "w8a32" or "int8" (int8 weights and activations, float input and output)
    plain: bool  # plain ops only: LayerNorm written out, tanh-form GELU (export/clip_rewrite.py)
    target: str  # where the variant should run on the phone: "gpu" or "cpu"
    range_method: str = "min_max"  # int8 only: how calibration sets the activation ranges
    note: str = ""


SPEED_VARIANTS: dict[str, SpeedVariant] = {
    "gpu-fp16": SpeedVariant(224, "fp16", True, "gpu", note="plain ops, float16 weights, for the GPU"),
    "gpu-fp16-160": SpeedVariant(160, "fp16", True, "gpu", note="as gpu-fp16 at 160 px"),
    "int8": SpeedVariant(224, "int8", False, "cpu", note="int8 weights and activations, min/max ranges"),
    "int8-mse": SpeedVariant(
        224, "int8", False, "cpu", range_method="histogram_mse", note="as int8, ranges that minimize the error"
    ),
    "w8a32-160": SpeedVariant(160, "w8a32", False, "cpu", note="shipped precision at 160 px"),
}
SPEED_CALIBRATION_CROPS = 150  # int8: train crops per set (body, face) for activation ranges
SPEED_SURE = (0.92, 0.95)  # report the share of answers at least this sure
SPEED_HARMFUL = 0.92  # a wrong label this sure is a vote that can reveal someone (decision 0042)
SPEED_THREADS = (2, 4)  # the app uses 2 CPU threads (DetectionModels.DEFAULT_CPU_THREADS)
SPEED_TIMED_RUNS = 30
SPEED_HALF_CHECK_CROPS = 96  # per set: the plain graph in float16 math on the CPU, like a GPU
# "OK to try on a phone" needs all of these against the shipped file:
SPEED_MAX_ACCURACY_DROP = 0.01  # accuracy on each test set (body, face, small face) may fall at most 1 point
SPEED_MAX_EXTRA_HARMFUL = 2  # at most 2 more harmful errors per set (500 women + 500 men on the body set)
SPEED_MIN_CPU_SPEEDUP = 1.3  # cpu variants: at 2 threads
SPEED_MIN_HALF_AGREEMENT = 0.99  # gpu variants: same label in float16 math
# Seen in the debug reports of the Galaxy A13 and M31 (2026-12-18).
PHONE_ACCELERATORS = {"detector": "gpu", "face-detector": "gpu", "shipped": "cpu"}

# The GPU pair (decision 0056, export/gpu_pair.py): this variant ships as a second encoder file with its own
# heads, under `gpu` in models.json. The app uses it only where it is faster than gender.tflite.
SHIP_GPU_VARIANT = "gpu-fp16"
GPU_CLASSIFIER_FILE = "gender-gpu.tflite"
# Calibration: each GPU head's logits are multiplied by the largest of these factors that passes on validation
# answers. Passing: no more sure errors than the default head in GPU_CONFIDENCE of GPU_DRAWS random draws.
GPU_SCALES = tuple(round(1.0 - 0.01 * step, 2) for step in range(71))  # 1.00 down to 0.30
GPU_DRAWS = 2000
GPU_CONFIDENCE = 0.99


if __name__ == "__main__":
    if sys.argv[1:] == ["--candidates"]:
        print(json.dumps(sorted(CANDIDATES)))
    elif sys.argv[1:] == ["--ship-classifier"]:
        print(SHIP_CLASSIFIER)
    elif sys.argv[1:] == ["--face-candidates"]:
        print(json.dumps(list(FACE_GENDER_CANDIDATES)))
    elif sys.argv[1:] == ["--ship-face-gender"]:
        print(SHIP_FACE_GENDER)
    elif sys.argv[1:] == ["--face-data-key"]:
        print(face_data_key())
    elif sys.argv[1:] == ["--speed-variants"]:
        # The benchmark matrix. The GPU pair's variant has its own job.
        print(json.dumps([name for name in SPEED_VARIANTS if name != SHIP_GPU_VARIANT]))
    elif sys.argv[1:] == ["--ship-gpu-variant"]:
        print(SHIP_GPU_VARIANT)
