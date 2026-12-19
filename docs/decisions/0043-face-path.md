# 0043. Face path and one TinyCLIP 39M encoder for body and face

- **Status:** Accepted (numbers updated from the shipping models run, 2026-12-16). Amended 2026-12-18: face first, stop early. Amended by 0055: light mode runs the face path alone
- **Date:** 2026-12-16
- **Type:** Technical
- **Affects:** `ml/` (`export/config.py`, `export/classifier.py`, `export/face_data.py`, `export/face_gender.py`, `export/face_parity.py`, `export/face_report.py`, `export/package.py`, `export/smoke.py`, `ghadd_ml/blazeface.py`, `ghadd_ml/faces.py`, `ghadd_ml/gender.py`, `eval/fusion.py`, `eval/reveal.py`), `.github/workflows/models.yml`, `docs/architecture/model-format.md`, `android/core/detection`, app licenses screen (`NOTICE.txt`). Amends 0006 and 0025 (the body classifier becomes TinyCLIP ViT-39M/16). Wiring into `core:policy` and `feature:shield` comes later.

## Context

On Ahmed's phone, with "Women" chosen, the shield covered men most of the time and missed women (`docs/testing/2026-12-16-phone-review-notes.md`, item 2). The gender check looks at the whole body only: about 90% right on clean Open Images crops (0025), worse on feed images. HaramBlur judges gender from faces and feels much better. Ahmed decided item 2b: add a face path. When a face is visible inside a detected person, judge gender from the face. When no usable face is visible, use the body model as before.

Decision 0006 rejected face-first detection because it misses veiled, turned-away and small people. That stays true: the face path does not replace the person detector or the body model. It adds a second opinion when a face is there.

## What HaramBlur uses

HaramBlur ([repo](https://github.com/alganzory/HaramBlur), AGPL-3.0) runs the [Human](https://github.com/vladmandic/human) library (MIT) in the browser, `src/modules/detector.js`:

- Face detector `blazeface.json`: Human's copy of MediaPipe BlazeFace (back-camera variant), Apache-2.0.
- Face description `faceres.json`: HSE FaceRes ([HSE_FaceRec_tf](https://github.com/HSE-asavchenko/HSE_FaceRec_tf), code Apache-2.0). It gives age, gender and an embedding. HaramBlur blurs a face when `age > 20` and the gender score passes its thresholds.

We cannot ship FaceRes. Its age and gender heads were trained on IMDB-WIKI faces (`age_gender_train.py` reads `DEX_IMDB_faces`), and [IMDB-WIKI](https://data.vision.ee.ethz.ch/cvl/rrothe/imdb-wiki/) is "made available for academic research purpose only". Human's other gender models have the same problem: Oarriaga gender (IMDB), SSR-Net (IMDB), GEAR ([GEAR-Predictor](https://github.com/Udolf15/GEAR-Predictor), GPL-3.0, trained on UTKFace, which is ["for non-commercial research purposes only"](https://susanqq.github.io/UTKFace/)). deepface's gender model is also trained on IMDB-WIKI and is a 500 MB VGG-Face. InsightFace weights are non-commercial. The AGPL lets anyone use the app commercially, so we cannot add these restrictions (0002).

So we keep HaramBlur's shape (BlazeFace, then a face gender model), and train our own face gender head on data whose license allows it.

## Decision

### Face detector: MediaPipe BlazeFace short range, on the top of each person box

- **Model:** `blaze_face_short_range.tflite`, version 1 from MediaPipe's model bucket ([source](https://storage.googleapis.com/mediapipe-models/face_detector/blaze_face_short_range/float16/1/blaze_face_short_range.tflite), sha256 `b4578f35…0152f`). 229,746 bytes, float16 weights, float32 input `[1, 128, 128, 3]` in [-1, 1], outputs `regressors` `[1, 896, 16]` and `classificators` `[1, 896, 1]`. Shipped unmodified.
- **License:** Apache-2.0. The [model card](https://storage.googleapis.com/mediapipe-assets/MediaPipe%20BlazeFace%20Model%20Card%20(Short%20Range).pdf) says "LICENSED UNDER Apache License, Version 2.0". `NOTICE.txt` carries the full license text.
- **Where it runs:** on each detected person, in the top of the person box, as tall as the box is wide (the whole box when it is wider than tall). Not on the whole frame:
  - In a 1080-pixel-wide screen shrunk to 128 px, a face in a feed post is a few pixels wide. BlazeFace short range wants a face at least 20% of its input (model card).
  - In the top square of a person box, the head fills about a third of the input, which is inside that envelope.
  - A face must belong to a detected person anyway; the shield covers people, not faces.
  - It runs only when the body classifier runs (once per new capture of an unsettled person, 0042), so the cost is per classification, not per frame.
- **Decoding:** our own, in `ml/ghadd_ml/blazeface.py` and `BlazeFaceDecoder` (anchors, sigmoid, NMS IoU 0.3, score 0.5, as MediaPipe's graphs). The workflow checks it against MediaPipe's own face detector task on 40 FairFace images: same faces found in 40 of 40, median box IoU 0.95 (MediaPipe blends overlapping boxes, we keep the best one).

| Detector | Input | MB | FairFace faces found | FairFace small faces found | Open Images person crops with a face | Median IoU with MediaPipe | CI CPU ms |
| --- | --- | --- | --- | --- | --- | --- | --- |
| **BlazeFace short range** | **128** | **0.23** | **100%** | **100%** | **74.5%** | **0.95** | **0.7** |
| BlazeFace full range | 192 | 1.08 | 96.9% | 96.1% | 61.1% | 0.96 | 1.7 |

FairFace: 2,000 validation images (ages 10 and up); "small" shrinks them to a quarter (faces about 30 px). Person crops: the 1,000 Open Images test crops of 0025 (500 women, 500 men). Some of them show a back, a covered face or a far person, so 100% is not expected there.

### One encoder, two heads: TinyCLIP ViT-39M/16

Decided by Ahmed after the first face-path measurements: TinyCLIP 8M was too weak on faces from person crops, 39M much better. To ship the 39M model once, the body and face classifiers share it.

- **Encoder:** the image encoder of [TinyCLIP ViT-39M/16](https://huggingface.co/wkcn/TinyCLIP-ViT-39M-16-Text-19M-YFCC15M) (MIT, 38.6 M parameters, 224 px), exported to LiteRT as `gender.tflite`: NHWC float32 input, letterboxed with gray 114, CLIP normalization, int8 weights (`w8a32`, the precision 0025 measured best), output the L2-normalized 512-value embedding. 40.2 MB.
- **Two linear heads in `models.json`:** `genderClassifier.head` (body) and `faceGender.head` (face), 512 weights and a bias each: P(female) = sigmoid(weights · e + bias). Both sections name `gender.tflite`, so the app downloads, checks and loads it once. A person crop runs the encoder and the body head; a face crop runs the encoder again and the face head. The zero-shot prompts stay in `genderClassifier`, so apps from before this decision still get an answer from the new file.
- **Body head:** retrained on the same 2,000 Open Images person crops as in 0025. The body crop is the detector box as before.
- **Face head:** trained on face crops: the BlazeFace box grown by 25% of its size on each side, so hair, a headscarf and the chin are in.
- **Face training data:** [FairFace](https://github.com/joojs/fairface) by Kärkkäinen and Joo (WACV 2021). Its README says "License: CC BY 4.0"; the [Hugging Face mirror](https://huggingface.co/datasets/HuggingFaceM4/FairFace) we download (pinned revision) says the same. Images come from YFCC-100M Flickr. We use the 1.25-padding images, find the face with the shipped BlazeFace as the phone would, and cut the face crop. Ages 0 to 9 are left out. 8,000 train faces (4,000 per gender) from one train shard; half are shrunk to 15–60% first, so the head also learns small faces. Plus 1,436 faces BlazeFace finds in the body head's Open Images train crops, labeled with the person's gender. 2,000 test faces from the FairFace validation split. Only the heads ship; no images do. `NOTICE.txt` credits FairFace and Open Images.

Body classifier on the 1,000 Open Images person test crops (0025's set):

| Encoder | Body head, shipped file | MB | CI CPU ms per crop |
| --- | --- | --- | --- |
| TinyCLIP 8M (before) | 90.2% | 9.2 | 7.1 |
| **TinyCLIP 39M** | **94.9%** | **40.2** | **22.9** |

Face classifier on the 2,000 FairFace validation faces. "Sure": one label at 0.9 or more.

| Encoder | Face head (float) | Shipped file | Small faces (about 30 px) | Women / men | Middle Eastern | Sure answers: share, accuracy |
| --- | --- | --- | --- | --- | --- | --- |
| **TinyCLIP 39M** | **96.5%** | **96.5%** | **95.0%** | **96.2% / 96.9%** | **98.1%** | **89%, 98.7%** |
| TinyCLIP 8M | 92.2% | 92.1% | 88.0% | 91.6% / 92.6% | 95.3% | 77%, 97.7% |
| PE-Core T16, 224 px (Apache-2.0) | 90.7% | 90.3% | 88.9% | 89.7% / 90.9% | 95.3% | 69%, 97.0% |

By group, 39M: Middle Eastern 98.1%, White 97.7%, East Asian 97.0%, Indian 96.7%, Latino 95.5%, Southeast Asian 95.5%, Black 95.1%; ages 10–19 92.2%, 20–59 97.2%, 60+ 97.6%.

On faces BlazeFace finds in the Open Images person test crops, face accuracy rises with face size: 70% under 16 px, 83% at 16–24, 90% at 24–32, 94% at 32–48, 97% at 48–64, 97% at 64 px and more. The 39M body head is right on 94.9% of all crops.

Numbers in this record come from the models run that ships (`--ship-only`: heads trained on the shipped file's own embeddings), [run 49830719472](https://github.com/ahmedshakshak/ghadd/actions/runs/49830719472). The candidate comparison comes from the full run before it, [run 49817505769](https://github.com/ahmedshakshak/ghadd/actions/runs/49817505769), kept in `report.md`.

**Latency.** CI CPU (LiteRT XNNPACK, 4 threads, median of 50 runs): 22.9 ms per crop for the encoder on a typical runner (84.7 ms on a slower one), 0.7 ms for BlazeFace; the 8M encoder took 7.1 ms (21.3 ms) on the same runners, the YOLO11n detector 5.3 ms (14.4 ms). So the 39M encoder costs about 4 to 6 times the detector. The phone is not measured. 0025 expects the detector at 25–50 ms on a mid-range phone CPU and 10–20 ms on a flagship; the same ratio puts the encoder at roughly 110–300 ms per crop on a mid-range phone and 45–120 ms on a flagship, so up to 0.6 s for a person with a face on a mid-range phone. Classification runs once per new capture of an unsettled person (0042), not every frame, and covers go up before it (0035), but a screen with several new people will reveal men noticeably later. The float16 encoder (78 MB) could run on the GPU instead; not measured.

### Combining face and body

The body head runs on every person, as now. The face answer counts only for a usable face: detector score at least 0.5, shorter side at least `minFaceSize` frame pixels. With `F` the face's P(female) and `B` the body's:

- No usable face: the body answer.
- Face and body agree: the surer of the two.
- They disagree: the face answer when the face is sure (at least `faceSure` for its label) and the body is not (below `bodySure`). Otherwise no answer.
- No answer carries no vote (0042), so the person stays covered. A conflict never reveals anyone, for either target: a face "male" never overrides a strong body "female", and the other way round.

The rule is the same for every target, so it fits `HidePolicy` as it is: the shield gets one `GenderResult` per person. The values live in `models.json` (`faceGender.fusion`), so a later models release can retune them without an app update.

**How the values are chosen.** The workflow scores each row of a grid (`minFaceSize` 16, 24, 32, 48; `faceSure` 0.9, 0.95; `bodySure` 0.8, 0.9) on two sets of 1,000 people (500 women, 500 men) with the shield's rule: two votes of 0.92 or more over two views of each crop (as cut, and trimmed 5% per side), and a target vote at the default sensitivity, 0.7, hides for good (0044). Cost = 10 × wrong reveals + over-hides, both targets, both sets. The weight 10 comes from 0042: it kept 0.92 over 0.90 (2 fewer wrong reveals for 16 more over-hides) and over 0.95 (4 fewer for 60 more), so one wrong reveal weighs between 8 and 15 over-hides. The lowest-cost row ships.

- **Open Images:** the person test crops of 0025. Mostly whole or half bodies; faces are often small.
- **Portraits:** FairFace validation images not used in the face test, whole image as the person box: head and shoulders, like selfies and close-ups in a feed.

**Shipped:** usable faces from 24 px, `faceSure` 0.95, `bodySure` 0.9 (`{"minFaceScore": 0.5, "minFaceSize": 24, "faceSure": 0.95, "bodySure": 0.9}`). Cost 668 (8 wrong reveals, 588 over-hides) against 917 for the body alone (1, 907). Rates with the shield's rule (votes of 0.92 over two views, sensitivity 0.7):

| Set | Rule | Women target: wrong reveal | Women target: over-hide | Men target: wrong reveal | Men target: over-hide |
| --- | --- | --- | --- | --- | --- |
| Open Images | 8M body only (before) | 1.0% | 48.8% | 0.6% | 40.4% |
| Open Images | 39M body only | 0.0% | 58.2% | 0.0% | 48.4% |
| Open Images | **39M body + face (shipped)** | **0.0%** | **45.6%** | **0.4%** | **40.8%** |
| Portraits | 39M body only | 0.0% | 33.4% | 0.2% | 41.4% |
| Portraits | **39M body + face (shipped)** | **0.2%** | **17.0%** | **1.0%** | **14.2%** |

One point is five people. On Open Images 670 of 1,000 crops have a usable face (24 px or more): the face is right on 94.9% of them, the body on 96.4%. On the portraits all 1,000 do: face 95.7%, body 97.3%. The two disagree often enough that combining them, with "no answer" on a conflict, reveals far more men (and women, for the Men target) than the body alone, which keeps many people hidden because one of its two views is not sure. The price is a few more wrong reveals: 1 woman and 6 men more over the two sets of 1,000 people. Compared with the 8M body model this replaces, wrong reveals of women fall on Open Images (5 to 0) and over-hiding falls for both targets. In the full run before it (heads trained on PyTorch embeddings) the same grid chose `bodySure` 0.8; the two settings differ by one or two people.

The 39M body head alone hides more than the 8M head did (58.2% against 48.8% for the Women target on Open Images): its answers are less often 0.92 or more twice. The face path more than makes up for it.

### Delivery

- `models.json` gains two optional sections, `faceDetector` and `faceGender` ([model format](../architecture/model-format.md)), and `genderClassifier` gains `head`. Old apps ignore the new sections and fields and use the prompts. New apps turn the face path off, and keep the rest, when the face sections are missing, invalid or their files fail the checks.
- Release assets: `face_detector.tflite` is new; `gender.tflite` is now the 39M encoder. `models.lock.json` may list `face_detector.tflite` (and a `face_gender.tflite` if the face path ever gets its own encoder).
- `core:detection`: `FaceDetector`, `FaceGenderClassifier`, their LiteRT versions, `FaceBodyFusion`, `FaceAwareGenderClassifier` (a drop-in `GenderClassifier`), linear heads from `models.json`, and one interpreter and one input buffer shared by the body and face heads. `DetectionModels.personGender` is the classifier to hand to the shield. `core:detection` now reads `resize.padColor` for every model (BlazeFace pads with black, as MediaPipe does).

## Consequences

- Download size grows from about 12.4 MB to about 43.6 MB: YOLO11n 3.2 MB, the 39M encoder 40.2 MB, BlazeFace 0.23 MB. The face path itself adds only BlazeFace and a 512-value head.
- Per-crop classifier time is about three times the 8M model's, and a person with a face needs two crops (see Latency). This must be measured on Ahmed's phone before release; if it is too slow, the options are the GPU with a float16 file, or the 8M encoder for the body head.
- The reveal thresholds of 0042 and 0044 were set on the 8M model. The models report now shows them for 39M; with two views per crop the sensitivity setting cannot change the measured rates (two sure votes leave no view for a target vote), so its effect needs a feed-style set with longer tracks.
- Faces turned away, veiled with the face covered, very small or cut off give no usable face; the body head decides alone. A niqab hides the face, so the face path adds nothing for those women; a hijab is in the face crop and helps.
- Accuracy on veiled faces is not measured: no permissively licensed veiled-face set exists in the data we use. Open Images has image labels for Hijab and Burqa, but only about a dozen test images with person boxes. FairFace's "Middle Eastern" group is the closest proxy.
- The shield is not wired yet. The lead swaps `opened.classifier` for `opened.personGender` in `ShieldRuntime`, and the developer view (0044) can show the face box and answers from `FaceAwareGenderClassifier.last`.
- `NOTICE.txt` carries the MIT notice for TinyCLIP, the full Apache License 2.0 text for BlazeFace, and the FairFace and Open Images credits. The app's licenses screen shows it as before.

## Alternatives considered

- **TinyCLIP 8M for the face head (the first proposal):** 9.2 MB more instead of 31 MB, but on faces from person crops it was right on 87% against the 8M body head's 92%; with the safest gates it cut over-hiding by 1 to 11 points; the 39M face head cut it by 5 to 19 points on the same body model.
- **39M for the face only, 8M body:** two encoders, 49 MB, and the body head stays at 90%.
- **Heads inside two separate files:** 80 MB, the same answers.
- **Whole-frame face detection:** one run per frame, but faces in feeds are too small at 128 or 192 px, and a face outside any person box cannot be covered sensibly.
- **BlazeFace full range** (Apache-2.0, 1.08 MB, 192 px): in person crops it found fewer faces (61% against 75%) and fewer FairFace faces (96.9% against 100%), at 4.7 times the size.
- **HaramBlur's models (Human's BlazeFace + FaceRes):** FaceRes is trained on IMDB-WIKI (academic research only).
- **Oarriaga gender, SSR-Net, GEAR, deepface:** trained on IMDB-WIKI or UTKFace, which forbid commercial use.
- **InsightFace (SCRFD, genderage):** weights are for non-commercial research only.
- **A small CNN trained from scratch on FairFace in CI:** smaller and faster, but CI has only CPUs, and a CLIP encoder trained on millions of web images handles headscarves, make-up and beards better than a model that sees 8,000 faces.
- **Fusion gates that add no wrong reveal at all:** no grid row met that on the portraits, where the body alone revealed almost no one in the target; the weighted cost makes the trade-off explicit instead.
- **UTKFace, CelebA, IMDB-WIKI, Adience for training:** their terms forbid commercial use or allow research only.

## Amended (2026-12-18): face first, stop early

Approved by Ahmed on 2026-12-18. On weak phones the encoder runs on the CPU and takes most of each capture's time (see Latency). A person with a usable face costs two encoder runs: the face crop and the body crop.

**The rule** (`FaceAwareGenderClassifier`, `FaceBodyFusion.stopsEarly`):

- The face path runs first: BlazeFace on the top of the person box, then the face head on a usable face.
- The face head gives the target label (Women: female, Men: male) at `faceSure` or more. Then that is the answer, and the body head does not run.
- That answer must also reach the highest sensitivity, 0.90 (0044). So it is always a target vote that hides for good (0042).
- With `faceSure` 0.95 the second check changes nothing. It guards against a later models release with a lower `faceSure`.
- In every other case the body head runs, and the two answers combine as above. That is: no usable face, an unsure face, or a face for the other label.
- Agreeing heads (0053) still needs both answers. A skipped body head gives no agreement.
- All people and "hide all people" classify no one, as before.

**Data path:**

- `GenderClassifier.classify` gets an overload with `stopOn`, the label that hides the person. By default it ignores `stopOn`, so the body-only classifier and the test fakes do not change.
- `FrameAnalyzer` passes the target's label on each classification.
- `FaceAnswer.body` is null when the body head did not run (`bodySkipped`).
- Debug reports: the answer object gets `"bodySkipped"`, and the logcat line says `body skipped`. `classifierMs` drops for these people.

**Why:** a person whom the face already hides needs no body answer. That saves one encoder run, about half of that person's classifier time.

**Risk: a little more over-hiding, never a wrong reveal.**

- Before, a sure target face and a body at `bodySure` or more for the other label gave no answer (a conflict). Now the face answer hides that person for good.
- In every other case the person gets a target vote, as before.
- Skipping the body head never shows anyone.
- `ml/eval` does not simulate the skip, so the tables above do not include it. The extra over-hiding is limited to the conflict case above.

## Amended by 0055 (2026-12-19): light mode runs the face path alone

On slow phones (one encoder run over 150 ms) or with Light mode On, the shield runs light mode (0055).

- `GenderClassifier.classifyFaceOnly`: BlazeFace, then the face head on a usable face. The body head never runs.
- The face answer counts as it is. The fusion rules above do not apply: there is no body answer to combine. `faceSure` is not a gate here.
- No usable face gives no answer, so no vote. The person stays "not checked yet" (0053).
- `FaceAnswer.body` is null, so `bodySkipped` is true. Debug reports say `body skipped`.
- Agreeing heads (0053) needs both answers, so it never happens in light mode.
- A classifier without the face path classifies the body instead.
