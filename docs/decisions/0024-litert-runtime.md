# 0024. On-device model runtime: LiteRT

- **Status:** Accepted (amended by 0057: GPU-only compile for one model; its compile cache was dropped on 2026-12-20)
- **Date:** 2026-12-15
- **Type:** Technical
- **Affects:** `core:detection`, `android/gradle/libs.versions.toml`, `ml/` export format

## Context

The scaffold used `org.tensorflow:tensorflow-lite` 2.17.0. That is its last release. Google now ships the same runtime as LiteRT. Play also requires 16 KB page-size support for new native code.

## Decision

`core:detection` uses **LiteRT** (`com.google.ai.edge.litert:litert` 2.4.2, Apache-2.0), with `litert-gpu` for the GPU delegate and `litert-support` for image helpers when needed. Models stay in the `.tflite` format.

## Consequences

- Maintained runtime with GPU and NNAPI delegates, and 16 KB page-size ready.
- Apache-2.0 is compatible with AGPL-3.0 (see 0002).
- `ml/` keeps exporting `.tflite` files; nothing changes there.

## Alternatives considered

- **`tensorflow-lite` 2.17.0:** no more updates or fixes.
- **ONNX Runtime Mobile:** larger binary; Ultralytics and Google tooling target `.tflite` first.

## Amended by 0057 (2026-12-20): GPU-only compile and the compile cache

Slow phones run a second gender encoder on the graphics chip (0057). It uses two more parts of LiteRT 2.4.2:

- **The GPU alone.** `CompiledModel.Options(Accelerator.GPU)` names one accelerator. LiteRT 2.4.2 adds the CPU by itself only for the NPU. With the GPU alone it refuses a model the chip cannot run whole. Check that again on a LiteRT upgrade.
- **The compile cache (dropped 2026-12-20).** `CompiledModel.GpuOptions` got `serializationDir`, `modelCacheKey` and `serializeProgramCache = true`. On a Galaxy M31 it saved 0.4 s per start for 76 MB. The app sets no `GpuOptions` now (0057, amended).
- The other models open as before, with no options.
- The M31 measured the cache: 4.6 s to 4.2 s per compile.
