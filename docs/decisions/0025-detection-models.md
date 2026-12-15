# 0025. Detection models: YOLO11n and PE-Core T16 with a gender head

- **Status:** Proposed
- **Date:** 2026-12-16
- **Type:** Technical
- **Affects:** `ml/`, `.github/workflows/models.yml`, `android/core/detection`, `docs/architecture/model-format.md`, app licenses screen

## Context

The shield needs a person detector and a gender classifier for person crops (0006). Both run on the phone with LiteRT (0024). Weights must have an AGPL-compatible license (0002). Gender from the body alone is hard, so the classifier must be small and still usable on veiled and back-view people.

All exports and measurements run in the `Models` workflow (`.github/workflows/models.yml`). Nothing heavy runs on a developer machine. Each run writes `report.md` with the numbers below.

## Decision

### Person detector: YOLO11n, 320 px, int8

- **Model:** YOLO11n by Ultralytics, weights `yolo11n.pt` from the [`ultralytics/assets` v8.3.0 release](https://github.com/ultralytics/assets/releases/tag/v8.3.0).
- **License:** AGPL-3.0 ([ultralytics LICENSE](https://github.com/ultralytics/ultralytics/blob/main/LICENSE), [assets LICENSE](https://github.com/ultralytics/assets/blob/main/LICENSE)).
- **Export:** Ultralytics' LiteRT exporter (`format="litert"`, built on `litert-torch`). Input `[1, 3, S, S]` float32 (NCHW). Output `[1, 84, anchors]`: normalized `cx, cy, w, h`, then 80 class scores. No NMS inside.
- **Ship:** 320 px, static int8 (int8 weights and activations, float32 input and output), calibrated on 300 COCO val2017 images with permissive licenses. Score threshold 0.25, NMS IoU 0.7.

Measured on persons in 500 COCO val2017 images plus 100 images without people (1,669 persons). CPU ms is LiteRT XNNPACK with 4 threads on the CI runner: compare rows, do not read it as phone latency.

| Size | Precision | MB | AP50 | AP50-95 | Precision / recall at 0.25 | Recall small / medium / large | CI CPU ms |
| --- | --- | --- | --- | --- | --- | --- | --- |
| 320 | fp32 | 10.7 | 64.2% | 43.9% | 83.1% / 54.9% | 8% / 54% / 88% | 4.6 |
| 320 | fp16 | 5.5 | 64.3% | 43.9% | 83.1% / 54.9% | 8% / 54% / 88% | 4.6 |
| 320 | w8a32 | 3.0 | 64.5% | 43.3% | 82.9% / 54.6% | 8% / 53% / 87% | 3.8 |
| **320** | **int8** | **3.2** | **64.2%** | **43.6%** | **83.9% / 54.3%** | **8% / 52% / 87%** | **1.9** |
| 384 | fp16 | 5.5 | 69.3% | 47.5% | 82.6% / 59.9% | 15% / 61% / 90% | 6.6 |
| 384 | int8 | 3.2 | 68.6% | 47.0% | 84.0% / 59.3% | 14% / 62% / 88% | 3.0 |

**int8 against float16:** int8 keeps the accuracy of float16 (AP50 64.2% against 64.3%, recall at 0.25 within 0.6 points). It is 42% smaller and 2.4 times faster on CPU. So we ship int8. Ultralytics' LiteRT exporter has no float16 option; the float16 rows are the float32 export with its weights cast to float16 (`litert_quantizer` float casting). The GPU delegate runs float32 models in float16 anyway.

**384 px:** AP50 rises 4–5 points and recall of small people almost doubles (8% to 14%), for about 1.6 times the time. Small people on a phone screen are the main miss at 320 px, so 384 px is the first knob to turn after the phone test.

**Expected phone latency:** not measured yet. Ultralytics publishes about 30–37 ms on flagship phone CPUs for YOLO26n at 640 px. YOLO11n at 320 px needs about a quarter of that work, so expect roughly 8–15 ms on a flagship CPU and 20–40 ms on a mid-range one.

### Gender classifier: PE-Core T16 with a linear head, float16

- **Model:** image encoder of Meta's [Perception Encoder PE-Core T16 384](https://huggingface.co/facebook/PE-Core-T16-384) (6.1 M parameters, 384 px input), loaded through OpenCLIP (`hf-hub:timm/PE-Core-T-16-384`).
- **License:** Apache-2.0 ([model card](https://huggingface.co/facebook/PE-Core-T16-384), [LICENSE.PE](https://github.com/facebookresearch/perception_models/blob/main/LICENSE.PE)).
- **Head:** logistic regression on the L2-normalized embedding, trained on 2,000 person crops (1,000 Man, 1,000 Woman) from the Open Images V7 validation split. The head is baked into the `.tflite` file, so the model outputs `[female, male]` logits.
- **Data license:** Open Images V7 annotations are CC BY 4.0 by Google LLC; images are listed as CC BY 2.0 ([Open Images facts](https://storage.googleapis.com/openimages/web/factsfigures_v7.html)). We use only images whose listed license is CC BY 2.0 and credit them in `NOTICE.txt`.
- **Ship:** float16 weights (13.2 MB), float32 input and output.

Measured on 1,000 crops (500 per class) from the Open Images V7 **test** split. "Linear" is the trained head; "zero-shot" compares with ensembled text prompts. Size and CI CPU ms are for the shipped precision of each row's model; CI CPU ms is per crop.

CLASSIFIER_TABLE

Notes:

- PE-Core T16 is the most accurate candidate and has the smallest file. Its cost is time: at 384 px it is the slowest per crop. The classifier runs once per new tracked person (0006), not on every frame, so this is acceptable for the prototype. The 224 px row shows the trade-off if it is too slow on phones.
- Dynamic int8 (`w8a32`) cut PE-Core T16 accuracy by about one point and made it no faster on CPU. Hybrid int8 layers also fall back to the CPU on the GPU delegate. float16 keeps full accuracy and runs natively on the GPU delegate.
- The test crops have no veiled or back-view tags. "small" (person under 15% of the image height) and "partial" (occluded or cut off) come from Open Images attributes. Recall on veiled and back-view people is unknown until the prototype collects real screenshots (0015). The `ml/eval` harness reports it per subgroup once that set exists.

### Delivery

- `models.json` describes both files exactly ([model format](../architecture/model-format.md)). The app learns sizes, layouts and output formats only from this file.
- On `main`, the workflow publishes a dated release `models-YYYYMMDD` and updates the rolling release `models-latest`, as for blocklists (0023). Assets: `models.json`, `detector.tflite`, `gender.tflite`, `NOTICE.txt`, `report.md`.
- `ml/export/config.py` holds every choice above. Changing it and pushing runs the whole measurement again.

## Consequences

- Detector and classifier together are about 16 MB to download.
- The app must show `NOTICE.txt` on its licenses screen: AGPL-3.0 for YOLO11n, Apache-2.0 for PE-Core, and the Open Images and COCO credits.
- The detector misses most small people at 320 px (8% recall for COCO "small" persons). The phone test decides between 384 px, tiling, or a crop of the active area.
- Gender accuracy is about 90% on clear Open Images photos, so about one person in ten gets the wrong label. `HidePolicy` must lean toward hiding (0006), and "hide all people" stays the honest fallback (0012).
- The input layout is NCHW. `core:detection` must write planar RGB.
- A fine-tuned head trained on collected misses can ship later as a new `models.json`, with no app update (0015).

## Alternatives considered

- **Detector at float16:** same accuracy as int8, 1.7 times larger, 2.4 times slower on CPU.
- **Detector `w8a32` (dynamic int8):** smallest file, but slower than static int8 on CPU.
- **TinyCLIP** (Microsoft, MIT, [repo](https://github.com/wkcn/TinyCLIP)): ViT-8M/16 is the fastest candidate, but 82% accurate. The 39M and 40M variants reach 84–88% with files three to five times larger than PE-Core T16.
- **OpenCLIP ViT-B/32 LAION-2B** (MIT, [model card](https://huggingface.co/laion/CLIP-ViT-B-32-laion2B-s34B-b79K)): 89% accurate, but 88 M parameters and a 90 MB file.
- **PE-Core S16:** see the table; larger and slower for the gain.
- **SigLIP2** (Google, Apache-2.0): the smallest model, base, has about 86 M image parameters. Too big for per-crop use on phones, so not measured.
- **MobileCLIP and MobileCLIP2** (Apple): rejected on license. The [Apple model license](https://github.com/apple/ml-mobileclip/blob/main/LICENSE_MODELS) allows use "exclusively for Research Purposes" and excludes "use in any commercial product or service". That is a restriction the AGPL does not allow us to add.
- **OpenAI CLIP:** its model card calls any deployed use out of scope.
- **PA-100K** for the head: its repo states CC BY 4.0, but it is surveillance footage of pedestrians, a poor match for screen content, and it downloads only by hand from Google Drive or Baidu. Not used now.
- **Zero-shot prompts instead of a trained head:** 1–3 points less accurate for every candidate. The contract still supports it (`output.format = "embedding"`).
