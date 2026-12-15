# 0003. Platforms: Android first, iOS later

- **Status:** Accepted
- **Date:** 2026-12-15
- **Type:** Business
- **Affects:** release plan, `android/`, a future `ios/`

## Context

The screen shield is the main value of the app. Android lets an Accessibility Service see and cover other apps' screens. iOS lets no app do this.

## Decision

Build **Android first**. iOS comes later (v2), with Screen Time settings and a filtered browser (see 0016, 0018).

## Consequences

- All early work goes into one codebase.
- iOS users wait for v2 and get less: no shield in other apps.

## Alternatives considered

- **Both at once (cross-platform UI):** the core features are native on each OS, so a shared UI saves little.
- **iOS first:** the main feature is impossible there.
