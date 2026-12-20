# 0025. Detection models: YOLO11n and TinyCLIP 8M with a gender head

- **Status:** Accepted (gender classifier amended by 0043: TinyCLIP ViT-39M/16, one encoder for the body and face heads, heads in `models.json`; amended by 0057: slow phones run a float16 copy on the graphics chip, downloaded on Wi-Fi since 2026-12-20; release assets amended by 0056: `gender-gpu.tflite`)
- **Date:** 2026-12-16
- **Type:** Technical
- **Affects:** `ml/`, `.github/workflows/models.yml`, `android/core/detection`, `docs/architecture/model-format.md`, app licenses screen

## Context

The shield needs a person detector and a gender classifier for person crops (0006). Both run on the phone with LiteRT (0024). Weights must have an AGPL-compatible license (0002). Gender from the body alone is hard, so the classifier must be small and still usable on veiled and back-view people.

All exports and measurements run in the `Models` workflow (`.github/workflows/models.yml`). Nothing heavy runs on a developer machine. Each run writes `report.md` with the numbers below.

> **Amended by 0043.** The body classifier is now TinyCLIP ViT-39M/16 (MIT, 40 MB, `w8a32`), the upgrade measured below. Its file is an image encoder; the linear body head is in `models.json` (`genderClassifier.head`), and the face path's head runs on the same file. The detector part of this record is unchanged.

## Decision

### Person detector: YOLO11n, 384 px, int8

- **Model:** YOLO11n by Ultralytics, weights `yolo11n.pt` from the [`ultralytics/assets` v8.3.0 release](https://github.com/ultralytics/assets/releases/tag/v8.3.0).
- **License:** AGPL-3.0 ([ultralytics LICENSE](https://github.com/ultralytics/ultralytics/blob/main/LICENSE), [assets LICENSE](https://github.com/ultralytics/assets/blob/main/LICENSE)).
- **Export:** Ultralytics' LiteRT exporter (`format="litert"`, built on `litert-torch`). It only makes NCHW input, so `ml/export/detector.py` wraps the model with `litert_torch.to_channel_last_io` during conversion. Input `[1, S, S, 3]` float32 (NHWC), letterboxed with gray 114. Output `[1, 84, anchors]`: normalized `cx, cy, w, h`, then 80 class scores. No NMS inside.
- **Ship:** 384 px, static int8 (int8 weights and activations, float32 input and output), calibrated on 300 COCO val2017 images with permissive licenses. Score threshold 0.25, NMS IoU 0.7. The first published build (`models-latest` from the first merge) used 320 px.

Measured on persons in 500 COCO val2017 images plus 100 images without people (1,669 persons). CI CPU ms is LiteRT XNNPACK with 4 threads, median of 50 runs, all models timed on one CI runner: compare rows, do not read it as phone latency.

| Size | Precision | MB | AP50 | AP50-95 | Precision / recall at 0.25 | Recall small / medium / large | CI CPU ms |
| --- | --- | --- | --- | --- | --- | --- | --- |
| 320 | fp32 | 10.7 | 64.2% | 43.9% | 83.1% / 54.9% | 8% / 54% / 88% | 10.2 |
| 320 | fp16 | 5.5 | 64.3% | 43.9% | 83.1% / 54.9% | 8% / 54% / 88% | 9.6 |
| 320 | w8a32 | 3.0 | 64.5% | 43.3% | 82.9% / 54.6% | 8% / 53% / 87% | 6.1 |
| 320 | int8 | 3.2 | 63.9% | 43.3% | 82.7% / 54.1% | 8% / 52% / 87% | 3.6 |
| 384 | fp16 | 5.5 | 69.3% | 47.5% | 82.6% / 59.9% | 15% / 61% / 90% | 13.6 |
| **384** | **int8** | **3.2** | **68.4%** | **46.6%** | **83.7% / 59.5%** | **14% / 62% / 88%** | **5.4** |

**int8 against float16:** int8 keeps the accuracy of float16: at 384 px, AP50 68.4% against 69.3% and recall at 0.25 59.5% against 59.9%; at 320 px, 63.9% against 64.3%. It is 42% smaller and 2.5 to 2.7 times faster on CPU. So we ship int8. Ultralytics' LiteRT exporter has no float16 option; the float16 rows are the float32 export with its weights cast to float16 (`litert_quantizer` float casting). The GPU delegate runs float32 models in float16 anyway.

**384 px against 320 px:** AP50 rises 4–5 points and recall of small people almost doubles (8% to 14%), for about 1.5 times the time and the same file size. Small people on a phone screen are the main miss, so we ship 384 px.

**Expected phone latency:** not measured yet. Ultralytics [publishes](https://docs.ultralytics.com/integrations/litert) about 30–37 ms on flagship phone CPUs for YOLO26n at 640 px. YOLO11n at 384 px needs about a third of that work, so expect roughly 10–20 ms on a flagship CPU and 25–50 ms on a mid-range one.

### Gender classifier: TinyCLIP ViT-8M/16 with a linear head, int8 weights

- **Model:** image encoder of Microsoft's [TinyCLIP ViT-8M/16](https://huggingface.co/wkcn/TinyCLIP-ViT-8M-16-Text-3M-YFCC15M) (8.3 M image parameters, 224 px input), loaded with Hugging Face `transformers`.
- **License:** MIT ([model card](https://huggingface.co/wkcn/TinyCLIP-ViT-8M-16-Text-3M-YFCC15M), [TinyCLIP LICENSE](https://github.com/wkcn/TinyCLIP/blob/main/LICENSE)). `NOTICE.txt` carries the MIT notice.
- **Head:** logistic regression on the L2-normalized embedding, trained on 2,000 person crops (1,000 Man, 1,000 Woman) from the Open Images V7 validation split. The head is inside the `.tflite` file, so the model outputs `[female, male]` logits.
- **Data license:** Open Images V7 annotations are [CC BY 4.0](https://creativecommons.org/licenses/by/4.0/) by Google LLC; images are listed as [CC BY 2.0](https://creativecommons.org/licenses/by/2.0/) by their Flickr authors ([Open Images facts](https://storage.googleapis.com/openimages/web/factsfigures_v7.html)). We use only images listed as CC BY 2.0. We ship the head trained on them, with credit to Open Images in `NOTICE.txt`; each crop's author and source link stay in the CI data for traceability.
- **Ship:** `w8a32` (int8 weights, float activations; LiteRT quantizes activations on the fly on CPU). Input `[1, 224, 224, 3]` float32 (NHWC), letterboxed with gray 114 like the detector, normalized with the CLIP mean and std.

Measured on 1,000 crops (500 per class) from the Open Images V7 **test** split. "Linear" is the trained head on float32 embeddings; "zero-shot" compares with ensembled text prompts. CI CPU ms is per crop, all files timed on one runner.

| Candidate | License | Image params | Input | Zero-shot | Linear | Shipped file | Linear small / partial | MB | CI CPU ms |
| --- | --- | --- | --- | --- | --- | --- | --- | --- | --- |
| **TinyCLIP ViT-8M/16** | **MIT** | **8.3 M** | **224** | **86.4%** | **89.4%** | **89.6%** | **84.9% / 89.5%** | **9.2** | **7.6** |
| PE-Core T16 | Apache-2.0 | 6.1 M | 224 | 85.8% | 87.8% | 87.5% | 84.9% / 88.1% | 7.1 | 10.1 |
| PE-Core T16 | Apache-2.0 | 6.1 M | 384 | 89.1% | 90.8% | 89.7% | 91.8% / 89.9% | 7.5 | 36.9 |
| PE-Core S16 | Apache-2.0 | 23.6 M | 224 | 91.3% | 90.8% | 90.9% | 86.3% / 90.1% | 25.0 | 24.0 |
| PE-Core S16 | Apache-2.0 | 23.8 M | 384 | 94.2% | 94.4% | 94.5% | 94.5% / 94.1% | 25.7 | 84.9 |
| TinyCLIP ViT-39M/16 | MIT | 38.6 M | 224 | 93.6% | 94.5% | 94.5% | 94.5% / 94.0% | 40.2 | 26.0 |
| TinyCLIP ViT-40M/32 | MIT | 39.7 M | 224 | 91.5% | 92.0% | 92.2% | 89.0% / 92.0% | 41.1 | 7.0 |
| OpenCLIP ViT-B/32 LAION-2B | MIT | 87.8 M | 224 | 92.6% | 90.6% | 90.6% | 91.8% / 90.4% | 89.7 | 13.9 |

"Shipped file", MB and CI CPU ms are for each candidate's `.tflite` with the head and int8 weights (`w8a32`). float16 files are about twice as large; their accuracy matched float32 for every candidate.

The test set has 1,000 crops, so one point is ten crops. Differences under about two points are noise.

Why TinyCLIP ViT-8M/16:

- It is the smallest file that reaches about 90%, and among the fastest. PE-Core T16 has fewer parameters, but it is two points lower at 224 px, and at 384 px it only matches TinyCLIP 8M while running about five times longer.
- int8 weights cost it no accuracy (89.6% against 89.4% in float32) and halve the file against float16.
- Upgrade path: **TinyCLIP ViT-39M/16** is the measured upgrade. It reaches 94.5%, as PE-Core S16 does at 384 px, in a third of the time, and adds about 31 MB to the download. TinyCLIP ViT-40M/32 reaches 92.2% at the speed of 8M/16, also about 31 MB more. We keep 8M/16 for now and revisit after the real-phone tests.
- The classifier runs once per new tracked person (0006), not on every frame.
- Padding matters. With crops padded in the model's mean colour (zero after normalization), TinyCLIP 8M scored 82.3%; with gray 114 it scores 89.6%. The other candidates with CLIP normalization gained 2 to 10 points the same way. Person crops are tall, so padding fills about half of the square input. A square crop with real screen context instead of padding may help more; that needs a `crop` mode in the contract and `core:detection`.
- The test crops have no veiled or back-view tags. "small" (under 15% of the image height) and "partial" (occluded or cut off) come from Open Images attributes. Accuracy on veiled and back-view people is unknown until the prototype collects real screenshots (0015). The `ml/eval` harness reports it per subgroup once that set exists.

### Delivery

- `models.json` describes both files exactly ([model format](../architecture/model-format.md)). The app learns sizes, layouts and output formats only from this file.
- On `main`, the workflow publishes a dated release `models-YYYYMMDD` and updates the rolling release `models-latest`, as for blocklists (0023). Assets: `models.json`, `detector.tflite`, `gender.tflite`, `NOTICE.txt`, `report.md`. Amended: 0043 added `face_detector.tflite`. 0056 added `gender-gpu.tflite`, the same gender encoder for phone GPUs; it is there only when `models.json` has a `gpu` section.
- `ml/export/config.py` holds every choice above. Changing it and pushing runs the whole measurement again.
- The `export` extra pins exact versions (torch 2.14.1, torchvision 0.29.2, Ultralytics 8.4.239, litert-torch 0.11.1, ai-edge-litert 2.4.1). The NHWC export depends on their internals, so upgrade them on purpose and compare `report.md` before and after.

## Consequences

- Detector and classifier together are about 12.4 MB to download.
- The app must show `NOTICE.txt` on its licenses screen: AGPL-3.0 for YOLO11n, the MIT notice for TinyCLIP, and the Open Images and COCO credits.
- Even at 384 px the detector finds only 14% of COCO "small" persons (8% at 320 px). The phone test decides whether tiling or a crop of the active area is needed.
- Gender accuracy is about 90% on Open Images photos, so about one person in ten gets the wrong label. `HidePolicy` must lean toward hiding (0006), and "hide all people" stays the honest fallback (0012).
- Both models take NHWC input and gray-114 letterbox padding, as `core:detection` already does. `core:detection` ignores `resize.padColor` and `crop.expand`; both are safe while they keep these values.
- The classifier's int8 layers run on the CPU (XNNPACK). On the GPU delegate they would fall back to the CPU, so the app should run the classifier on the CPU.
- A fine-tuned head trained on collected misses can ship later as a new `models.json`, with no app update (0015).

## Alternatives considered

- **Detector at float16:** same accuracy as int8, 1.7 times larger, 2.7 times slower on CPU.
- **Detector `w8a32` (dynamic int8):** smallest file, but 1.7 times slower than static int8 on CPU.
- **PE-Core T16** (Meta, Apache-2.0, [model card](https://huggingface.co/facebook/PE-Core-T16-384), [LICENSE.PE](https://github.com/facebookresearch/perception_models/blob/main/LICENSE.PE)): smallest in parameters (6.1 M). Two points below TinyCLIP 8M at 224 px; equal at its native 384 px, but about five times slower.
- **PE-Core S16** (Meta, Apache-2.0): 94.5% at 384 px, tied with TinyCLIP ViT-39M/16, but more than three times slower.
- **TinyCLIP ViT-39M/16 and ViT-40M/32** (MIT): the most accurate (94.5% and 92.2%), with files about 4.4 times larger. The first upgrade if wrong labels hurt in practice.
- **OpenCLIP ViT-B/32 LAION-2B** (MIT, [model card](https://huggingface.co/laion/CLIP-ViT-B-32-laion2B-s34B-b79K)): 90.6%, but 88 M parameters and a 90 MB file.
- **SigLIP2** (Google, Apache-2.0): the smallest model, base, has about 86 M image parameters. Too big for per-crop use on phones, so not measured.
- **MobileCLIP and MobileCLIP2** (Apple): rejected on license. The [Apple model license](https://github.com/apple/ml-mobileclip/blob/main/LICENSE_MODELS) allows use "exclusively for Research Purposes" and excludes "use in any commercial product or service". That is a restriction the AGPL does not allow us to add.
- **OpenAI CLIP:** its model card calls any deployed use out of scope.
- **PA-100K** for the head: its repo states CC BY 4.0, but it is surveillance footage of pedestrians, a poor match for screen content, and it downloads only by hand from Google Drive or Baidu. Not used now.
- **Zero-shot prompts instead of a trained head:** within three points of the trained head for every candidate, and better for two (OpenCLIP ViT-B/32, PE-Core S16 at 224 px). The head wins for TinyCLIP 8M. The contract still supports zero-shot (`output.format = "embedding"`).

## Amended by 0057 (2026-12-20): a float16 copy for the graphics chip

This record says the classifier's int8 layers run on the CPU, and that the app should run the classifier there. That stays true for `gender.tflite`.

- On a Galaxy M31 the graphics chip does not compile `gender.tflite` at all. It runs on the processor: 1.2 to 1.6 s per run.
- A float16 file of the same encoder, `gender-gpu.tflite` (77.8 MB, decision 0056), runs on that graphics chip in 233 ms.
- On the processor the float16 file takes 2,040 ms. So the app uses it on the graphics chip only (0057).
- `models.json` names it in an optional `gpu` object, with its own heads and fusion values.
- Release assets gain `gender-gpu.tflite`. `models.lock.json` may list it.
- Amended 2026-12-20: the APK does not bundle it. Slow phones download it on Wi-Fi from the pinned models release (0057). The bundled models stay about 43.6 MB.
