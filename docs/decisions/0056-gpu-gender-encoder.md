# 0056. A second gender encoder for phone GPUs

- **Status:** Accepted (amended 2026-12-20: the app downloads the release asset on slow phones; see 0057)
- **Date:** 2026-12-20
- **Type:** Technical
- **Affects:** `ml/` (`export/config.py`, `export/variants.py`, `export/gpu_pair.py`, `export/classifier.py`, `export/face_gender.py`, `export/package.py`, `export/smoke.py`, `ghadd_ml/contract.py`, `ghadd_ml/models.schema.json`, `ghadd_ml/linear.py`, `ghadd_ml/gender.py`), `.github/workflows/models.yml`, `docs/architecture/model-format.md`, the models release assets. Amends 0025 (release assets). The app side is decision 0057.

## Context

- On a Galaxy M31 (Mali-G72), `gender.tflite` cannot compile on the GPU. Its int8 weights (`w8a32`) keep it on the processor, at 1.2 to 1.6 s per run.
- The benchmark file `gpu-fp16` ran fully on that GPU, at 233 ms per run (phone test, 2026-12-19).
- `gpu-fp16` is the same TinyCLIP 39M encoder at 224 px. It has plain ops and float16 weights, and it is 77.8 MB.
- In the benchmark its accuracy matched the shipped file. But its face head was surer, so more wrong answers passed 0.92.
- The cause was the head, not the file. Each head chooses an L2 strength, and that choice is noisy. The GPU face head chose a weaker one.
- A wrong answer at 0.92 or more is a harmful error: such a vote can reveal a person (0042).

## Decision

**One more release file, optional.**

- The models release also ships `gender-gpu.tflite`. It is the `gpu-fp16` variant.
- Its bytes are the ones tested on the M31 (sha256 `14cc5048…6d25`).
- `models.json` describes it under one optional object, `gpu` ([model format](../architecture/model-format.md)).
- `gpu.genderClassifier` and `gpu.faceGender` name this file. Each has its own `head`.
- `gender.tflite`, its heads and every top-level entry stay as they are.
- `version` stays 1. An optional field does not raise it, and old apps ignore `gpu`.
- The app uses the GPU pair only on slow phones where it is faster (0057).

**Heads.**

- Both heads train as the default heads do, on this file's own embeddings of the same train crops.
- Each GPU head takes the default head's L2 strength. It does not choose its own.
- So the two pairs answer alike, and they are sure and wrong on mostly the same crops.
- The GPU pair uses the default pair's `fusion` values. `gpu.faceGender.fusion` carries them.

**Calibration.**

- The app's vote line is fixed at 0.92. So the heads change, not the line.
- The shared L2 strength is the first step. A factor is the second.
- Each GPU head's logits are multiplied by one factor of 1 or less. The weights and the bias in `models.json` carry the factor.
- A factor below 1 makes the head less sure. It never changes a label, so accuracy stays.
- The factor comes from validation answers, never from the test sets.
- Validation answers: each train crop is answered by a head that did not train on it (five folds).
- Sure error: the opposite label at a line or more. The lines are 0.92 and the head's own line, `bodySure` or `faceSure`.
- The workflow makes 2,000 random draws of validation crops. Each draw is as large as the test set.
- A factor passes a draw when the GPU head makes no more sure errors than the default head. That holds for both lines.
- The factor must pass 99% of the draws.
- The largest passing factor ships. It keeps as many sure answers as the rule allows.
- The draws add a margin. A simulation with made-up answers showed why.
- With only equal counts on validation, the test gate failed more often than it passed.

**Gate.**

- The test sets are body, face and small face.
- On each set, the calibrated GPU pair may not make more sure errors than the default pair.
- The gate checks 0.92 and the head's own sure line.
- A failed gate leaves `gpu` and `gender-gpu.tflite` out of the release. So does a failed export.
- The default models still ship then. `report.md` gives the numbers and the reason, and the run shows a warning.

**What the workflow never publishes.**

- `ghadd_ml/contract.py` rejects a `gpu` section that the app would reject (0057).
- Both entries must be there, on one file, with one description of it.
- The input type must be `float32`. `gpu.faceGender` must have `fusion`.
- No other model may use the file's name.

**Numbers** ([run 50604947347](https://github.com/ahmedshakshak/ghadd/actions/runs/50604947347)):

- `gender-gpu.tflite` is 77.8 MB. `gender.tflite` is 40.2 MB.
- Both default heads chose L2 strength 1.0. The GPU heads took it.
- The factors are 0.95 for the body head and 0.93 for the face head.

Validation answers, sure errors at 0.92 and at the head's own line:

| Head | Lines | Crops | Default | GPU, before the factor | GPU, after | Factor | Draws passed |
| --- | --- | --- | --- | --- | --- | --- | --- |
| body | 0.92 / 0.8 | 2,000 | 2 / 22 | 2 / 22 | 2 / 17 | 0.95 | 100.0% |
| face | 0.92 / 0.95 | 9,436 | 114 / 73 | 113 / 75 | 97 / 58 | 0.93 | 99.2% |

Test sets: 1,000 body crops, 2,000 faces, and the same faces at a quarter of the size. Sure: one label at 0.92 or more.

| Set | Pair | Accuracy | Sure | Women called men (≥ 0.92) | Men called women (≥ 0.92) | Wrong at the sure line |
| --- | --- | --- | --- | --- | --- | --- |
| Body | default | 94.6% | 51.5% | 1 | 0 | 4 (≥ 0.8) |
| Body | GPU, before the factor | 94.5% | 51.8% | 1 | 0 | 4 |
| Body | **GPU, shipped** | **94.5%** | **46.8%** | **1** | **0** | **4** |
| Face | default | 96.5% | 86.9% | 9 | 10 | 15 (≥ 0.95) |
| Face | GPU, before the factor | 96.5% | 86.9% | 9 | 10 | 15 |
| Face | **GPU, shipped** | **96.5%** | **84.5%** | **9** | **8** | **10** |
| Small face | default | 95.0% | 80.0% | 5 | 14 | 12 (≥ 0.95) |
| Small face | GPU, before the factor | 94.8% | 80.3% | 4 | 14 | 10 |
| Small face | **GPU, shipped** | **94.8%** | **77.6%** | **4** | **10** | **10** |

- The gate passed on all six checks.
- With the shared L2 strength, the GPU heads already matched the default heads before the factor.
- But four of the six checks were ties then. One crop more would fail the gate.
- The factor is the margin. It costs 5 points of sure body answers and about 2.5 points of sure face answers.
- On validation, the factor 1 passed only 65% (body) and 52% (face) of the draws.

## Consequences

- The release grows by one 77.8 MB asset. Only phones that use the GPU pair need it.
- A release can lack `gpu`. The app must then use the default pair.
- The GPU heads are sure a little less often than the default heads: 46.8% against 51.5% on bodies, 84.5% against 86.9% on faces.
- A reveal can then need one more capture. Each answer comes about five times sooner on the M31.
- The models workflow has one more job, `gpu_classifier`. It runs after the classifier and face jobs, because it needs their L2 strengths.
- That job took 33 minutes. A models run now takes about 45 minutes. It took about 16.
- The classifier and face jobs now also write their logits (`logits.npz`), for the calibration and the gate.
- CI runs the file on a CPU. A phone GPU computes in float16, so its answers differ a little.
- The float16 check of this run kept every label on 192 crops. It moved P by 0.002 at most.
- The default file's answers differ a little between CI machines. Its body accuracy is 94.6% here and was 95.0% in the benchmark job.
- The calibrated heads are not yet tested on a phone.
- The benchmark report still shows `gpu-fp16` with its heads before calibration.

## Alternatives considered

- **A higher vote line in the app for this file:** the app uses one fixed line, 0.92. A second line is one more thing to keep in step.
- **Only the benchmark's rule (at most 2 more harmful errors):** the file had 4 and 6 more on the face sets.
- **Each GPU head chooses its own L2 strength:** the first run did ([run 50548723501](https://github.com/ahmedshakshak/ghadd/actions/runs/50548723501)). The face head chose 0.1 and the default face head 1.0. The two heads were then sure and wrong on different crops. The factor fell to 0.73. Sure answers fell to 79.0% on faces and 69.0% on small faces.
- **No factor, or the same sure-error count on validation with no margin:** this run would have passed, on ties. In the simulation such a rule failed the test gate more often than not.
- **A fixed factor, or a factor chosen on the test sets:** the first ignores the data. The second makes the gate meaningless.
- **Its own fusion grid:** the two pairs could drift apart for a gain of one or two people. One policy for every phone is simpler.
- **Fail the whole run when the gate fails:** it would block the default models for every other phone.
- **Replace `gender.tflite` with the float16 file:** twice the download for everyone, and slower on processors (0.87 times the speed in CI).
- **A smaller input (160 px) or int8 activations:** the benchmark lost 3 to 10 points of accuracy.

## Amended 2026-12-20: the app downloads the asset

- The app no longer bundles `gender-gpu.tflite` (0057, amended).
- Slow phones download it from the models release the build pins, on Wi-Fi only.
- So the release asset name, `gender-gpu.tflite`, is now a contract with installed apps. Do not rename it.
- The app checks the file against `sha256` and `size` in its bundled `models.json`. Both fields must stay in the `gpu` entries.
- A dated release that an app version pins must keep the asset. Deleting it makes those phones fail the download (HTTP 404).
- `models.yml` already uploads `models/*`. It needs no change.
