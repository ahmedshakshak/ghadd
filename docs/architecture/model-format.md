# Model format: `models.json`

This is a contract. `ml/` writes it (`.github/workflows/models.yml`). `android/core/detection` reads it. Change it only with a decision record and matching changes on both sides (see `AGENTS.md`).

- JSON Schema: [`ml/ghadd_ml/models.schema.json`](../../ml/ghadd_ml/models.schema.json).
- Reference code: [`ml/ghadd_ml/shield.py`](../../ml/ghadd_ml/shield.py) and the modules it imports. The Android code must give the same boxes and probabilities, within float rounding.
- Model choice and measurements: decision [0025](../decisions/0025-detection-models.md).

## Where the files are

The models workflow publishes each build as GitHub release assets:

- Dated release `models-YYYYMMDD-<sha7>`: one per commit, never changed after publishing; release builds pin one in `android/core/detection/models.lock.json`.
- Rolling release `models-latest`: assets replaced on each build from `main`.

Assets: `models.json`, `detector.tflite`, `gender.tflite`, `NOTICE.txt`, `report.md`.

Debug builds bundle `models-latest`. Release builds bundle the dated release named in `android/core/detection/models.lock.json` and check every file against the sha256 values there (decision 0040). `NOTICE.txt` ships next to the models and the app shows it on its licenses screen.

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
    "name": "tinyclip-vit-8m-16",
    "file": "gender.tflite",
    "sha256": "<64 hex>",
    "size": 9197120,
    "license": "MIT",
    "source": "https://huggingface.co/wkcn/TinyCLIP-ViT-8M-16-Text-3M-YFCC15M",
    "weights": "wkcn/TinyCLIP-ViT-8M-16-Text-3M-YFCC15M; linear head trained on Open Images V7 crops (CC BY 4.0 labels, CC BY 2.0 images)",
    "precision": "w8a32",
    "inputSize": 224,
    "inputType": "float32",
    "layout": "NHWC",
    "resize": {"mode": "letterbox", "padColor": [114, 114, 114]},
    "normalize": {"mean": [0.48145466, 0.4578275, 0.40821073], "std": [0.26862954, 0.26130258, 0.27577711]},
    "crop": {"expand": 0.0},
    "output": {"format": "logits", "labels": ["female", "male"]}
  }
}
```

With a zero-shot classifier, `output` and three more fields change:

```json
"output": {"format": "embedding", "dim": 512},
"prompts": {"female": [[0.012, -0.034, "..."]], "male": [[0.021, 0.005, "..."]]},
"promptTexts": {"female": ["a photo of a woman.", "..."], "male": ["a photo of a man.", "..."]},
"logitScale": 100.0
```

## Top-level fields

| Field | Type | Meaning |
| --- | --- | --- |
| `version` | integer | Format version. Now `1`. A breaking change raises it. The app rejects a version it does not know. |
| `created` | string | UTC build time, ISO 8601. Information only. |
| `commit` | string | Git commit that built the files. Information only. |
| `detector` | object | The person detector. |
| `genderClassifier` | object | The gender classifier for person crops. |

Readers ignore fields they do not know. New optional fields do not raise `version`.

## Fields of both models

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

Both models use the same steps, each with its own fields.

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

Keep `scale`, `padX` and `padY`. The detector needs them to map boxes back.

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
| `output.format` | string | `logits` (trained head) or `embedding` (zero-shot). |
| `output.labels` | array | For `logits`: the class of each output value, `female` and `male`, in output order. |
| `output.dim` | integer | For `embedding`: length of the output vector. |
| `prompts` | object | For `embedding`: `{"female": [vectors], "male": [vectors]}`. Each vector has `dim` numbers. |
| `promptTexts` | object | For `embedding`: the text prompts behind the vectors. Information only. |
| `logitScale` | number | For `embedding`: multiplier for cosine similarity. |

### Classifying a person

1. Take the detector box in source-image pixels. Grow it by `crop.expand`. Clip it to the image. Round left and top down, right and bottom up. Crop.
2. Prepare the crop as an input image with the classifier's own `inputSize`, `resize` and `normalize`.
3. Run the model and read the output.
   - `logits`: output shape `[1, 2]`. `P = softmax(output)`. `P(female)` is the value at the index of `female` in `labels`.
   - `embedding`: output shape `[1, dim]`. Divide the output by its L2 norm, giving `e`. For each class, `logit = logitScale × mean over its vectors p of (e · p / |p|)`. `P = softmax([logitFemale, logitMale])`.

The app's `HidePolicy` turns each `P(female)` into a vote, one per capture, and decides from the votes. For women it reads `P(female)`; for men it uses `1 − P(female)`. Its thresholds lean toward hiding (decisions 0006, 0042) and are not part of this file.

## Checks the app must make

When it loads a set, the app rejects it if:

- `version` is not `1`.
- A file's size or SHA-256 differs from `models.json`.
- An interpreter's input shape is not `[1, 3, S, S]` (`NCHW`) or `[1, S, S, 3]` (`NHWC`), or its input type differs from `inputType`.
- The detector's output shape differs from `output.shape`, or the classifier's output is not `[1, 2]` (`logits`) or `[1, dim]` (`embedding`).

The models workflow runs the same checks with the LiteRT Python interpreter (`ml/export/smoke.py`) before it publishes.

## Planned changes

- `core:detection` does not read `resize.padColor` or `crop.expand` yet. It always pads with gray 114 and crops the detector box as it is. The models workflow keeps these values (114 and 0) until `core:detection` reads them.
- Classifier accuracy depends strongly on what fills the square input (decision 0025). A later version may add a crop mode that takes a square region of the screen around the person instead of padding. That is a contract change: it needs a decision record and matching changes in `ml/` and `core:detection`.

## Licenses

`NOTICE.txt` lists each model's license, copyright and source, and the data attribution. The app must show its text on its licenses screen. The detector is AGPL-3.0, so the app source must stay public (decision 0002).
