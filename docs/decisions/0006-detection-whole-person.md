# 0006. Detection: whole-person detector with a gender label

- **Status:** Accepted (amended by 0046: images and screen text leave the phone only in a report the user shares)
- **Date:** 2026-12-15
- **Type:** Technical
- **Affects:** `core:detection`, `core:policy` (`HidePolicy`, `Tracker`), `ml/`

## Context

HaramBlur finds faces first, then guesses gender from the face. This misses veiled, turned-away and small people. Gender from the body alone is about 81% accurate on public benchmarks.

## Decision

- Detect **whole people** with a person detector. **YOLO11n** is the first choice (AGPL is fine, see 0002).
- Classify gender on each person crop (MobileCLIP-S0 linear head, or zero-shot to start).
- Track people between frames with an IoU tracker, so each person is classified once.
- **Lean toward hiding** when unsure: cover at once, reveal only when confident.
- Run everything on the device. No images leave the phone.

## Consequences

- Better recall on veiled, back-view, small and partly visible people.
- Over-hiding is expected. The app offers "hide all people" and a per-app allowlist (see 0012).
- `ml/` must report recall per subgroup (veiled, back view, small, partial).

## Alternatives considered

- **Face-first (BlazeFace + face gender):** misses the cases this app exists for.
- **D-FINE-N, YOLOX (Apache-2.0):** fallbacks. D-FINE is not yet proven to convert to TFLite.
- **RF-DETR Nano:** too heavy for the shield; may suit the browser.
