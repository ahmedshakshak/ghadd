# 0024. On-device model runtime: LiteRT

- **Status:** Accepted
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
