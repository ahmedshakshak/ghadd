# 0002. License: AGPL-3.0, free, no paid tier

- **Status:** Accepted
- **Date:** 2026-12-15
- **Type:** Business
- **Affects:** all code; every new dependency and model

## Context

The app is a free community tool. The best reusable parts use the AGPL: HaramBlur's extension code, YOLO11 (Ultralytics) and NudeNet. A permissive license would block their use.

## Decision

The project is open source under **AGPL-3.0**. The app is free, with no paid tier.

## Consequences

- We can reuse HaramBlur's extension code and AGPL models.
- We must publish all source, including server code if we ever run one.
- Every new dependency must be AGPL-compatible. Its decision record states its license.
- Blocklists under GPL-3.0 or CC BY-SA 4.0 are downloaded at runtime, not bundled (see 0010).

## Alternatives considered

- **Apache-2.0 or MIT:** rules out YOLO11, NudeNet and HaramBlur code.
- **Closed source with a paid tier:** goes against the purpose of the app.
