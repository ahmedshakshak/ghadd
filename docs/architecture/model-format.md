# Model format: `models.json`

This is a contract. `ml/` writes it (`.github/workflows/models.yml`). `android/core/detection` reads it. Change it only with a decision record and matching changes on both sides (see `AGENTS.md`).

- JSON Schema: [`ml/ghadd_ml/models.schema.json`](../../ml/ghadd_ml/models.schema.json).
- Reference code: [`ml/ghadd_ml/shield.py`](../../ml/ghadd_ml/shield.py) and the modules it imports. The Android code must give the same boxes and probabilities, within float rounding.
- Model choice and measurements: decisions [0025](../decisions/0025-detection-models.md), [0043](../decisions/0043-face-path.md) (face path) and [0056](../decisions/0056-gpu-gender-encoder.md) (GPU pair).

## Where the files are

The models workflow publishes each build as GitHub release assets:

- Dated release `models-YYYYMMDD-<sha7>`: one per commit, never changed after publishing; release builds pin one in `android/core/detection/models.lock.json`.
- Rolling release `models-latest`: assets replaced on each build from `main`.

Assets: `models.json`, `detector.tflite`, `gender.tflite`, `NOTICE.txt`, `report.md`, and for the face path (decision 0043) `face_detector.tflite`. The face gender head runs on `gender.tflite` too; a separate `face_gender.tflite` ships only if the face path ever uses another encoder. `gender-gpu.tflite` is there when `models.json` has a `gpu` section (decision 0056). Only an app that uses the GPU pair needs it.

Debug builds bundle `models-latest`. Release builds bundle the dated release named in `android/core/detection/models.lock.json` and check every file against the sha256 values there (decision 0040). The lock lists the two face files too when the release has them. `NOTICE.txt` ships next to the models and the app shows it on its licenses screen.

The app reads `https://github.com/ahmedshakshak/ghadd/releases/download/models-latest/models.json`, then downloads each `file` it names from the same folder. The app must check every file's `size` and `sha256` before it uses the set. If any check fails, the app keeps its current set. How and when the app updates is not decided yet; follow the download-verify-swap pattern of decision 0023.

## Example

Values are shortened. The real file has the full prompt vectors when the classifier uses them.

```json
{
  "version": 1,
  "created": "2026-12-15T10:00:00Z",
  "commit": "634a8be61fb1a1ab2cc24cd96c3892f2ba8068f3",
  "detector": {
    "name": "yolo11n",
    "file": "detector.tflite",
    "sha256": "<64 hex>",
    "size": 3210098,
    "license": "AGPL-3.0",
    "source": "https://github.com/ultralytics/assets/releases/download/v8.3.0/yolo11n.pt",
    "weights": "yolo11n.pt sha256 0ebbc80d4a7680d14987a577cd21342b65ecfd94632bd9a8da63ae6417644ee1",
    "precision": "int8",
    "inputSize": 384,
    "inputType": "float32",
    "layout": "NHWC",
    "resize": {"mode": "letterbox", "padColor": [114, 114, 114]},
    "normalize": {"mean": [0, 0, 0], "std": [1, 1, 1]},
    "output": {"format": "yolo", "shape": [1, 84, 3024], "personClass": 0, "boxFormat": "cxcywh", "coordinates": "normalized"},
    "scoreThreshold": 0.25,
    "iouThreshold": 0.7
  },
  "genderClassifier": {
    "name": "tinyclip-vit-39m-16",
    "file": "gender.tflite",
    "sha256": "<64 hex>",
    "size": 40200000,
    "license": "MIT",
    "source": "https://huggingface.co/wkcn/TinyCLIP-ViT-39M-16-Text-19M-YFCC15M",
    "weights": "wkcn/TinyCLIP-ViT-39M-16-Text-19M-YFCC15M; linear head in models.json, trained on Open Images V7 crops (CC BY 4.0 labels, CC BY 2.0 images)",
    "precision": "w8a32",
    "inputSize": 224,
    "inputType": "float32",
    "layout": "NHWC",
    "resize": {"mode": "letterbox", "padColor": [114, 114, 114]},
    "normalize": {"mean": [0.48145466, 0.4578275, 0.40821073], "std": [0.26862954, 0.26130258, 0.27577711]},
    "crop": {"expand": 0.0},
    "output": {"format": "embedding", "dim": 512},
    "head": {"weights": [0.731, -1.204, "..."], "bias": 0.118},
    "prompts": {"female": [[0.012, -0.034, "..."]], "male": [[0.021, 0.005, "..."]]},
    "promptTexts": {"female": ["a photo of a woman.", "..."], "male": ["a photo of a man.", "..."]},
    "logitScale": 100.0
  }
}
```

The file is an image encoder: it outputs an L2-normalized embedding. The linear `head` turns it into P(female). The zero-shot `prompts` stay for readers that do not know `head` (apps before decision 0043); they give a usable but less calibrated answer. A classifier with the head inside the file instead has `"output": {"format": "logits", "labels": ["female", "male"]}` and no `head`.

## Top-level fields

| Field | Type | Meaning |
| --- | --- | --- |
| `version` | integer | Format version. Now `1`. A breaking change raises it. The app rejects a version it does not know. |
| `created` | string | UTC build time, ISO 8601. Information only. |
| `commit` | string | Git commit that built the files. Information only. |
| `detector` | object | The person detector. |
| `genderClassifier` | object | The gender classifier for person crops. |
| `faceDetector` | object | Optional. The face detector of the face path (decision 0043). |
| `faceGender` | object | Optional. The face gender classifier of the face path. Comes with `faceDetector`: both or neither. |
| `gpu` | object | Optional. A second encoder file for phone GPUs, with its own body and face heads (decision 0056). Comes only with the face path. |

Readers ignore fields they do not know. New optional fields do not raise `version`. Apps older than the face path ignore `faceDetector` and `faceGender`. Apps older than the GPU pair ignore `gpu`.

## Fields of every model

| Field | Type | Meaning |
| --- | --- | --- |
| `name` | string | Model id, for logs and the licenses screen. |
| `file` | string | File name of the `.tflite` model, in the same folder as `models.json`. Letters, digits, `.`, `_`, `-` only. |
| `sha256` | string | SHA-256 of the file, 64 lowercase hex characters. |
| `size` | integer | File size in bytes. |
| `license` | string | SPDX id of the weights license. |
| `source` | string | HTTPS link to the original weights. |
| `weights` | string | Optional. Exact weights and training notes, in words. |
| `precision` | string | Optional. How the weights are stored: `fp32`, `fp16` (float16 weights, float32 math on CPU), `w8a32` (int8 weights, float activations), `int8` (int8 weights and activations) or `w8a16`. Information only: `inputType` says what to feed. |
| `inputSize` | integer | Side `S` of the square input image, in pixels. |
| `inputType` | string | Element type of the input tensor: `float32`, `uint8` or `int8`. |
| `layout` | string | `NCHW` (shape `[1, 3, S, S]`) or `NHWC` (shape `[1, S, S, 3]`). Channels are R, G, B. |
| `resize` | object | `{"mode": "letterbox", "padColor": [r, g, b]}`, colors 0–255. See below. |
| `normalize` | object | `{"mean": [3 numbers], "std": [3 numbers]}`, in R, G, B order. |
| `quantization` | object | Required only when `inputType` is `uint8` or `int8`: `{"scale": number, "zeroPoint": integer}`. |

### Preparing an input image

Every model uses the same steps, each with its own fields.

1. Convert the image to 8-bit RGB.
2. Letterbox to `S × S`:
   - `scale = min(S / width, S / height)`.
   - `newWidth = max(1, round(width × scale))`, `newHeight = max(1, round(height × scale))`.
   - Resize the image to `newWidth × newHeight` with bilinear filtering.
   - `padX = floor((S − newWidth) / 2)`, `padY = floor((S − newHeight) / 2)`.
   - Fill an `S × S` canvas with `padColor`. Paste the resized image at `(padX, padY)`.
3. Normalize each channel `c`: `value = (pixel / 255 − mean[c]) / std[c]`.
4. Write the values in `layout` order: `NCHW` is `tensor[0][c][y][x]`, `NHWC` is `tensor[0][y][x][c]`.
5. If `inputType` is `float32`, feed the values. If it is `uint8` or `int8`, feed `round(value / scale) + zeroPoint`, clamped to the type's range.

Keep `scale`, `padX` and `padY`. The detectors need them to map boxes back.

A model without `resize` pads with gray 114.

## Detector

| Field | Type | Meaning |
| --- | --- | --- |
| `output.format` | string | `yolo`: one raw YOLO output tensor, no NMS inside the model. |
| `output.shape` | array | `[1, 4 + classes, anchors]`. YOLO11n: `[1, 84, 2100]` at 320 px, `[1, 84, 3024]` at 384 px. |
| `output.personClass` | integer | Class index of "person". `0` for COCO models. |
| `output.boxFormat` | string | `cxcywh`: rows 0–3 are box center x, center y, width, height. |
| `output.coordinates` | string | `normalized`: rows 0–3 are fractions of `S`. `pixels`: rows 0–3 are input pixels. |
| `scoreThreshold` | number | Keep a box only if its person score is at least this. |
| `iouThreshold` | number | NMS drops a box whose IoU with a kept box is above this. |

### Decoding

For each anchor `i`:

1. `score = out[0][4 + personClass][i]`. It is already a probability. Do not apply a sigmoid. Do not compare it with other classes: each class score is independent.
2. Skip the anchor if `score < scoreThreshold`.
3. Read `cx, cy, w, h = out[0][0..3][i]`. If `coordinates` is `normalized`, multiply all four by `S`.
4. Box in input pixels: `x1 = cx − w/2`, `y1 = cy − h/2`, `x2 = cx + w/2`, `y2 = cy + h/2`.

Then:

5. Non-maximum suppression: sort boxes by score, highest first. Keep the first. Drop every later box whose IoU with a kept box is above `iouThreshold`. Repeat with the next box not dropped.
6. Map each kept box back to the source image: `x = (xInput − padX) / scale`, `y = (yInput − padY) / scale`. Clip to the image.

## Gender classifier

| Field | Type | Meaning |
| --- | --- | --- |
| `crop.expand` | number | Grow each person box by this share of its width (left and right) and height (top and bottom) before cropping. `0` uses the box as it is. |
| `output.format` | string | `logits` (head inside the file) or `embedding` (an encoder; the head is `head` or `prompts`). |
| `output.labels` | array | For `logits`: the class of each output value, `female` and `male`, in output order. |
| `output.dim` | integer | For `embedding`: length of the output vector. |
| `head` | object | For `embedding`: a linear head, `{"weights": [dim numbers], "bias": number}`. It gives the logit of `female`. Used when present. |
| `prompts` | object | For `embedding` without `head`: `{"female": [vectors], "male": [vectors]}`. Each vector has `dim` numbers. An `embedding` classifier needs `head` or `prompts` and `logitScale`. |
| `promptTexts` | object | For `embedding`: the text prompts behind the vectors. Information only. |
| `logitScale` | number | For `embedding`: multiplier for cosine similarity. |

### Classifying a person

1. Take the detector box in source-image pixels. Grow it by `crop.expand`. Clip it to the image. Round left and top down, right and bottom up. Crop.
2. Prepare the crop as an input image with the classifier's own `inputSize`, `resize` and `normalize`.
3. Run the model and read the output.
   - `logits`: output shape `[1, 2]`. `P = softmax(output)`. `P(female)` is the value at the index of `female` in `labels`.
   - `embedding` with `head`: output shape `[1, dim]`. Divide the output by its L2 norm, giving `e`. `P(female) = 1 / (1 + exp(−(weights · e + bias)))`.
   - `embedding` without `head`: divide the output by its L2 norm, giving `e`. For each class, `logit = logitScale × mean over its vectors p of (e · p / |p|)`. `P = softmax([logitFemale, logitMale])`.

### One file, several heads

Two sections may name the same `file`: the body classifier and the face gender classifier share one encoder (decision 0043). Then both must give the same `sha256`, `size`, `inputSize`, `inputType`, `layout`, `resize`, `normalize`, `quantization` and `output`; only `head`, `crop`, `fusion` and the information fields may differ. The app downloads, checks and loads the file once, and runs it once per crop: a person crop gets the body head, a face crop the face head.

The app's `HidePolicy` turns each `P(female)` into a vote, one per capture, and decides from the votes. For women it reads `P(female)`; for men it uses `1 − P(female)`. Its thresholds lean toward hiding (decisions 0006, 0042) and are not part of this file.

## Face path (optional)

The face path judges gender from a face when one is visible inside a detected person (decision 0043). The body classifier still runs on every person; a rule combines both answers. Reference code: [`ml/ghadd_ml/faces.py`](../../ml/ghadd_ml/faces.py) and [`ml/ghadd_ml/blazeface.py`](../../ml/ghadd_ml/blazeface.py).

### Example

```json
"faceDetector": {
  "name": "blazeface-short-range",
  "file": "face_detector.tflite",
  "sha256": "<64 hex>",
  "size": 229746,
  "license": "Apache-2.0",
  "source": "https://storage.googleapis.com/mediapipe-models/face_detector/blaze_face_short_range/float16/1/blaze_face_short_range.tflite",
  "precision": "fp16",
  "inputSize": 128,
  "inputType": "float32",
  "layout": "NHWC",
  "resize": {"mode": "letterbox", "padColor": [0, 0, 0]},
  "normalize": {"mean": [0.5, 0.5, 0.5], "std": [0.5, 0.5, 0.5]},
  "region": {"mode": "topSquare"},
  "output": {
    "format": "blazeface",
    "boxesShape": [1, 896, 16],
    "scoresShape": [1, 896, 1],
    "anchors": [{"stride": 8, "perCell": 2}, {"stride": 16, "perCell": 6}],
    "anchorOffset": 0.5
  },
  "scoreThreshold": 0.5,
  "iouThreshold": 0.3
},
"faceGender": {
  "name": "tinyclip-vit-39m-16-face",
  "file": "gender.tflite",
  "...": "the same file fields as genderClassifier",
  "crop": {"expand": 0.25},
  "output": {"format": "embedding", "dim": 512},
  "head": {"weights": [-0.402, 1.377, "..."], "bias": -0.051},
  "fusion": {"minFaceScore": 0.5, "minFaceSize": 24, "faceSure": 0.95, "bodySure": 0.9}
}
```

### Face detector

| Field | Type | Meaning |
| --- | --- | --- |
| `region.mode` | string | `topSquare`: look in the top of the person box, as tall as the box is wide. A box wider than tall is used whole. |
| `output.format` | string | `blazeface`: MediaPipe's SSD face detector. Two outputs, `boxes` and `scores`, in any order. Tell them apart by shape. |
| `output.boxesShape` | array | `[1, anchors, values]`. Per anchor: `cx, cy, w, h` in input pixels, `cx` and `cy` relative to the anchor center, then keypoints (not used). |
| `output.scoresShape` | array | `[1, anchors, 1]`. One logit per anchor. |
| `output.anchors` | array | Anchor groups in output order. Each `{"stride": s, "perCell": n}` is a grid of `ceil(S / s)` cells per side with `n` anchors per cell. |
| `output.anchorOffset` | number | Anchor center inside its cell, as a share of the cell. `0.5` is the middle. |
| `scoreThreshold` | number | Keep a face only if its score is at least this. |
| `iouThreshold` | number | NMS drops a face whose IoU with a kept face is above this. |

Short range (128 px) has 896 anchors: 16 × 16 cells × 2, then 8 × 8 cells × 6. Full range (192 px) has 2,304: 48 × 48 cells × 1.

### Finding a face in a person box

1. Search region: the person box in source pixels, `(x1, y1, x2, min(y2, y1 + (x2 − x1)))`.
2. Round left and top down, right and bottom up, clip to the image. Crop.
3. Prepare the crop as an input image with the face detector's own fields.
4. Anchor centers, in input pixels and output order: for each group, for each cell row `y`, for each cell column `x`, `perCell` times: `((x + anchorOffset) / cells × S, (y + anchorOffset) / cells × S)`, where `cells = ceil(S / stride)`.
5. For each anchor `i`: `score = 1 / (1 + exp(−clip(scores[i], −100, 100)))`. Skip the anchor if `score < scoreThreshold`.
6. `cx = boxes[i][0] + anchorX[i]`, `cy = boxes[i][1] + anchorY[i]`, `w = boxes[i][2]`, `h = boxes[i][3]`. Skip boxes with no width or height. Box: `cx ± w/2`, `cy ± h/2`.
7. Non-maximum suppression in input pixels, as for the person detector.
8. Map each kept box back through the letterbox to the crop, clip to the crop, and add the crop's left and top. Drop boxes left empty.
9. The face is the kept box with the highest score. No box: no face.

### Face gender classifier

`faceGender` has the fields of `genderClassifier`, usually with the same `file` and its own `head`, and one more:

| Field | Type | Meaning |
| --- | --- | --- |
| `crop.expand` | number | Grow the face box by this share of its width and height on each side before cropping, for hair, headscarf and chin. |
| `fusion.minFaceScore` | number | A face is usable only if its detector score is at least this. |
| `fusion.minFaceSize` | number | A face is usable only if the shorter side of its box is at least this many pixels of the image the models see (the frame, not the screen). |
| `fusion.faceSure` | number | When face and body disagree, the face wins only if it gives its label at least this. |
| `fusion.bodySure` | number | ... and only if the body gives its label less than this. |

The models workflow picks the `fusion` values from a grid: the row with the least over-hiding among those that add no wrong reveal against the body alone (`report.md`, decision 0043).

Classify a face exactly like a person crop (see "Classifying a person"), with the face box and `faceGender`'s own fields.

### Combining face and body

With `F` = the face's P(female) and `B` = the body's P(female):

- No usable face: `B`.
- No body answer: `F` if `max(F, 1 − F) ≥ faceSure`, else no answer.
- Both on the same side of 0.5: the surer one (`max(B, F)` for female, `min(B, F)` for male).
- They disagree: `F` if `max(F, 1 − F) ≥ faceSure` and `max(B, 1 − B) < bodySure`. Else no answer.

No answer carries no vote, so the person stays covered (decision 0042). The rule is the same for both targets: a conflict never reveals anyone.

## GPU pair (optional)

Some phone GPUs refuse the int8 weights of `gender.tflite`. The encoder then runs on the processor, which is slow on weak phones (decision 0056). `gpu` names a second encoder file that these GPUs run. It has its own body head and face head. The top-level entries stay the default pair.

### Example

```json
"gpu": {
  "genderClassifier": {
    "name": "tinyclip-vit-39m-16-gpu-fp16",
    "file": "gender-gpu.tflite",
    "sha256": "<64 hex>",
    "size": 77800000,
    "precision": "fp16",
    "inputSize": 224,
    "...": "every other field of the top-level genderClassifier",
    "head": {"weights": [0.702, -1.156, "..."], "bias": 0.113}
  },
  "faceGender": {
    "name": "tinyclip-vit-39m-16-face-gpu-fp16",
    "file": "gender-gpu.tflite",
    "...": "the same file fields as gpu.genderClassifier",
    "crop": {"expand": 0.25},
    "output": {"format": "embedding", "dim": 512},
    "head": {"weights": [-0.229, 0.785, "..."], "bias": -0.029},
    "fusion": {"minFaceScore": 0.5, "minFaceSize": 24, "faceSure": 0.95, "bodySure": 0.8}
  }
}
```

### Fields

| Field | Type | Meaning |
| --- | --- | --- |
| `gpu.genderClassifier` | object | The body classifier on the GPU file. It has every field of the top-level `genderClassifier`. |
| `gpu.faceGender` | object | The face gender classifier on the GPU file. It has every field of the top-level `faceGender`, with its own `fusion`. |

Rules:

- `gpu` has both entries, or it is absent. It is present only when the face path is.
- Both entries name one file. No other entry names that file.
- Both entries describe the file the same way: `sha256`, `size`, `inputSize`, `inputType`, `layout`, `resize`, `normalize` and `output`.
- `inputType` is `float32`.
- `gpu.faceGender` has its own `fusion`.
- The file is an image encoder like `gender.tflite`: the same letterbox and normalization, the same embedding size. Its weights are float16 (`fp16`) and its ops are plain ones that GPU runtimes take.
- A head belongs to its file. Use the `gpu` heads only with the GPU file. Use the top-level heads only with `gender.tflite`.
- `gpu.faceGender.fusion` belongs to the GPU pair. An app that runs the GPU pair combines face and body with these values.
- `faceDetector` serves both pairs.
- Classify a person and a face exactly as with the default pair.

The models workflow trains both heads on the GPU file's own embeddings, with the default heads' settings. It then scales each head's logits down a little. A scaled head is not surer than the default head when it is wrong. The workflow writes `gpu` only when the pair passes a gate on the test sets. The gate allows no more sure errors than the default pair makes (`report.md`, decision 0056). So `gpu` can be absent from a release.

`ml/ghadd_ml/contract.py` rejects a `gpu` section that breaks a rule above, so the workflow never publishes one.

The app chooses the pair. That choice is not part of this file. An app that does not use the GPU pair ignores `gpu` and does not need `gender-gpu.tflite`.

The app does not bundle `gender-gpu.tflite` (decision 0057, amended 2026-12-20). A slow phone downloads it on Wi-Fi from the models release the build pins: `releases/download/<tag>/gender-gpu.tflite`. The app reads the name, `sha256` and `size` from its bundled `models.json`. So every `gpu` entry needs `size`, and a pinned release must keep the asset.

## Checks the app must make

When it loads a set, the app rejects it if:

- `version` is not `1`.
- A file's size or SHA-256 differs from `models.json`.
- An interpreter's input shape is not `[1, 3, S, S]` (`NCHW`) or `[1, S, S, 3]` (`NHWC`), or its input type differs from `inputType`.
- The detector's output shape differs from `output.shape`, or the classifier's output is not `[1, 2]` (`logits`) or `[1, dim]` (`embedding`).

The face sections are optional. When only one of them is there, when one is invalid, or when a face file fails its checks or its interpreter checks, the app turns the face path off and keeps the person detector and the body classifier. The face detector must have two outputs, one with `boxesShape` and one with `scoresShape`.

The `gpu` section is optional too. An app that uses it makes the same file and interpreter checks on `gender-gpu.tflite`. When `gpu` is missing or invalid, or its file fails a check, the app keeps the default pair.

The models workflow runs the same checks with the LiteRT Python interpreter (`ml/export/smoke.py`) before it publishes. It also checks the face decoding against MediaPipe's own face detector task (`ml/export/face_parity.py`).

## Planned changes

- `core:detection` reads `resize.padColor` for every model, and `crop.expand` only for `faceGender`. It crops the person detector box as it is, so the models workflow keeps `genderClassifier.crop.expand` at 0 until `core:detection` reads it.
- Classifier accuracy depends strongly on what fills the square input (decision 0025). A later version may add a crop mode that takes a square region of the screen around the person instead of padding. That is a contract change: it needs a decision record and matching changes in `ml/` and `core:detection`.

## Licenses

`NOTICE.txt` lists each model's license, copyright and source, and the data attribution. The app must show its text on its licenses screen. The detector is AGPL-3.0, so the app source must stay public (decision 0002). With the face path, `NOTICE.txt` also carries the full Apache License 2.0 text for BlazeFace and the FairFace (CC BY 4.0) credit.
