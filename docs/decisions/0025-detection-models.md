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
- **Export:** Ultralytics' LiteRT exporter (`format="litert"`, built on `litert-torch`). It only makes NCHW input, so `ml/export/detector.py` wraps the model with `litert_torch.to_channel_last_io` during conversion. Input `[1, S, S, 3]` float32 (NHWC), letterboxed with gray 114. Output `[1, 84, anchors]`: normalized `cx, cy, w, h`, then 80 class scores. No NMS inside.
- **Ship:** 320 px, static int8 (int8 weights and activations, float32 input and output), calibrated on 300 COCO val2017 images with permissive licenses. Score threshold 0.25, NMS IoU 0.7.

Measured on persons in 500 COCO val2017 images plus 100 images without people (1,669 persons). CI CPU ms is LiteRT XNNPACK with 4 threads, median of 50 runs, all models timed on one CI runner: compare rows, do not read it as phone latency.

| Size | Precision | MB | AP50 | AP50-95 | Precision / recall at 0.25 | Recall small / medium / large | CI CPU ms |
| --- | --- | --- | --- | --- | --- | --- | --- |
| 320 | fp32 | 10.7 | 64.2% | 43.9% | 83.1% / 54.9% | 8% / 54% / 88% | 8.7 |
| 320 | fp16 | 5.5 | 64.3% | 43.9% | 83.1% / 54.9% | 8% / 54% / 88% | 8.2 |
| 320 | w8a32 | 3.0 | 64.5% | 43.3% | 82.9% / 54.6% | 8% / 53% / 87% | 7.3 |
| **320** | **int8** | **3.2** | **64.2%** | **43.6%** | **83.9% / 54.3%** | **8% / 52% / 87%** | **3.6** |
| 384 | fp16 | 5.5 | 69.3% | 47.5% | 82.6% / 59.9% | 15% / 61% / 90% | 11.8 |
| 384 | int8 | 3.2 | 68.6% | 47.0% | 84.0% / 59.3% | 14% / 62% / 88% | 5.2 |

**int8 against float16:** int8 keeps the accuracy of float16 (AP50 64.2% against 64.3%, recall at 0.25 within 0.6 points). It is 42% smaller and 2.3 times faster on CPU. So we ship int8. Ultralytics' LiteRT exporter has no float16 option; the float16 rows are the float32 export with its weights cast to float16 (`litert_quantizer` float casting). The GPU delegate runs float32 models in float16 anyway.

**384 px:** AP50 rises 4–5 points and recall of small people almost doubles (8% to 14%), for about 1.4 times the time. Small people on a phone screen are the main miss at 320 px, so 384 px is the first knob to turn after the phone test.

**Expected phone latency:** not measured yet. Ultralytics [publishes](https://docs.ultralytics.com/integrations/litert) about 30–37 ms on flagship phone CPUs for YOLO26n at 640 px. YOLO11n at 320 px needs about a quarter of that work, so expect roughly 8–15 ms on a flagship CPU and 20–40 ms on a mid-range one.

### Gender classifier: PE-Core T16 at 224 px with a linear head, float16

- **Model:** image encoder of Meta's [Perception Encoder PE-Core T16](https://huggingface.co/facebook/PE-Core-T16-384) (6.1 M parameters), loaded through OpenCLIP (`hf-hub:timm/PE-Core-T-16-384`). It was trained at 384 px; we run it at 224 px, with its position embeddings resampled.
- **License:** Apache-2.0 ([model card](https://huggingface.co/facebook/PE-Core-T16-384), [LICENSE.PE](https://github.com/facebookresearch/perception_models/blob/main/LICENSE.PE)).
- **Head:** logistic regression on the L2-normalized embedding, trained on 2,000 person crops (1,000 Man, 1,000 Woman) from the Open Images V7 validation split. The head is inside the `.tflite` file, so the model outputs `[female, male]` logits.
- **Data license:** Open Images V7 annotations are CC BY 4.0 by Google LLC; images are listed as CC BY 2.0 ([Open Images facts](https://storage.googleapis.com/openimages/web/factsfigures_v7.html)). We use only images listed as CC BY 2.0 and credit the dataset in `NOTICE.txt`.
- **Ship:** float16 weights, float32 input and output. Input `[1, 224, 224, 3]` (NHWC), letterboxed with gray 114 like the detector, normalized with mean 0.5 and std 0.5.

Measured on 1,000 crops (500 per class) from the Open Images V7 **test** split. "Linear" is the trained head; "zero-shot" compares with ensembled text prompts. "File" is the shipped float16 file with the head. CI CPU ms is per crop.

| Candidate | License | Image params | Input | Zero-shot | Linear | Shipped file | Linear small / partial | float16 MB | CI CPU ms |
| --- | --- | --- | --- | --- | --- | --- | --- | --- | --- |
| **PE-Core T16** | **Apache-2.0** | **6.1 M** | **224** | **85.9%** | **88.3%** | **88.3%** | **84.9% / 88.3%** | **12.7** | **15.1** |
| PE-Core T16 | Apache-2.0 | 6.1 M | 384 | 88.9% | 90.9% | 90.8% | 91.8% / 90.0% | 13.2 | 46.5 |
| TinyCLIP ViT-8M/16 | MIT | 8.3 M | 224 | 80.9% | 82.3% | 82.3% | 74.0% / 81.8% | 17.1 | 15.4 |
| PE-Core S16 | Apache-2.0 | 23.6 M | 224 | 90.9% | 90.6% | 90.6% | 86.3% / 89.9% | 47.7 | 50.3 |
| PE-Core S16 | Apache-2.0 | 23.8 M | 384 | 94.2% | 94.6% | 94.6% | 94.5% / 94.2% | 48.5 | 143.5 |
| TinyCLIP ViT-39M/16 | MIT | 38.6 M | 224 | 77.3% | 84.6% | 84.6% | 76.7% / 84.3% | 77.9 | 72.7 |
| TinyCLIP ViT-40M/32 | MIT | 39.7 M | 224 | 81.8% | 87.9% | 87.9% | 87.7% / 86.8% | 80.0 | 24.1 |
| OpenCLIP ViT-B/32 LAION-2B | MIT | 87.8 M | 224 | 86.4% | 89.0% | 89.0% | 89.0% / 88.6% | 176.3 | 58.5 |

The test set has 1,000 crops, so one point is ten crops. Differences under about two points are noise.

Why PE-Core T16 at 224 px:

- It is the smallest candidate (6.1 M parameters) and the fastest, tied with TinyCLIP ViT-8M. It is more accurate than every TinyCLIP model and almost as accurate as OpenCLIP ViT-B/32, which is 14 times larger.
- At 384 px it gains 2.5 points but is about three times slower, because attention cost grows with the square of the patch count.
- At 384 px, PE-Core S16 is the most accurate (94.6%), but has four times the parameters of T16 and is the slowest. At 224 px it drops to T16-at-384 accuracy with a file almost four times larger, so it is never the best choice.
- T16 at 384 px has the same file size as at 224 px. Switching is a one-line change in `ml/export/config.py`, to try once phone timings exist.
- The classifier runs once per new tracked person (0006), not on every frame.
- Dynamic int8 (`w8a32`) cost PE-Core about one point and gave little or no speed. Hybrid int8 layers also leave the GPU delegate. float16 keeps full accuracy and runs natively on the GPU delegate.
- The test crops have no veiled or back-view tags. "small" (under 15% of the image height) and "partial" (occluded or cut off) come from Open Images attributes. Accuracy on veiled and back-view people is unknown until the prototype collects real screenshots (0015). The `ml/eval` harness reports it per subgroup once that set exists.

### Delivery

- `models.json` describes both files exactly ([model format](../architecture/model-format.md)). The app learns sizes, layouts and output formats only from this file.
- On `main`, the workflow publishes a dated release `models-YYYYMMDD` and updates the rolling release `models-latest`, as for blocklists (0023). Assets: `models.json`, `detector.tflite`, `gender.tflite`, `NOTICE.txt`, `report.md`.
- `ml/export/config.py` holds every choice above. Changing it and pushing runs the whole measurement again.

## Consequences

- Detector and classifier together are 15.8 MB to download.
- The app must show `NOTICE.txt` on its licenses screen: AGPL-3.0 for YOLO11n, Apache-2.0 for PE-Core, and the Open Images and COCO credits.
- The detector misses most small people at 320 px (8% recall for COCO "small" persons). The phone test decides between 384 px, tiling, or a crop of the active area.
- Gender accuracy is about 88% on Open Images photos, so about one person in eight gets the wrong label. `HidePolicy` must lean toward hiding (0006), and "hide all people" stays the honest fallback (0012).
- Both models take NHWC input and gray-114 letterbox padding, as `core:detection` already does. `core:detection` ignores `resize.padColor` and `crop.expand`; both are safe while they keep these values.
- A fine-tuned head trained on collected misses can ship later as a new `models.json`, with no app update (0015).

## Alternatives considered

- **Detector at float16:** same accuracy as int8, 1.7 times larger, 2.3 times slower on CPU.
- **Detector `w8a32` (dynamic int8):** smallest file, but twice as slow as static int8 on CPU.
- **TinyCLIP** (Microsoft, MIT, [repo](https://github.com/wkcn/TinyCLIP)): ViT-8M/16 is the fastest candidate, but 82% accurate. The 39M and 40M variants reach 84–88% with files six times larger than PE-Core T16.
- **OpenCLIP ViT-B/32 LAION-2B** (MIT, [model card](https://huggingface.co/laion/CLIP-ViT-B-32-laion2B-s34B-b79K)): 89% accurate, but 88 M parameters and a 176 MB float16 file.
- **PE-Core S16:** the most accurate candidate at 384 px (94.6%), but 24 M parameters, a 48 MB float16 file and the slowest per crop. Worth a phone test if T16 errors hurt in practice.
- **SigLIP2** (Google, Apache-2.0): the smallest model, base, has about 86 M image parameters. Too big for per-crop use on phones, so not measured.
- **MobileCLIP and MobileCLIP2** (Apple): rejected on license. The [Apple model license](https://github.com/apple/ml-mobileclip/blob/main/LICENSE_MODELS) allows use "exclusively for Research Purposes" and excludes "use in any commercial product or service". That is a restriction the AGPL does not allow us to add.
- **OpenAI CLIP:** its model card calls any deployed use out of scope.
- **PA-100K** for the head: its repo states CC BY 4.0, but it is surveillance footage of pedestrians, a poor match for screen content, and it downloads only by hand from Google Drive or Baidu. Not used now.
- **Zero-shot prompts instead of a trained head:** 0.4 to 7 points less accurate for every candidate. The contract still supports it (`output.format = "embedding"`).
