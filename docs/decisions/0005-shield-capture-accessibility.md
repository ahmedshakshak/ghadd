# 0005. Shield capture: Accessibility Service screenshots

- **Status:** Accepted (amended by 0060: Android 11 to 13 cover full-screen ads and peek at them)
- **Date:** 2026-12-15
- **Type:** Technical
- **Affects:** `feature:shield` (`GhaddAccessibilityService`, `CaptureScheduler`)

## Context

The shield needs the pixels of other apps' screens. Android offers two ways: MediaProjection and Accessibility Service screenshots (API 30+).

## Decision

Capture with **Accessibility Service screenshots**:

- At most 3 frames per second (the Android limit), and only when the screen changes.
- On Android 14+, use `takeScreenshotOfWindow` to capture one app window without our own covers.
- **Do not use MediaProjection.**

## Consequences

- One permission, granted once. The same service gives the element tree and the overlay.
- Cover-first needs Android 14+. Android 11–13 fall back to Blur (see 0009).
- At 3 fps, fast scrolling in Blur mode can show content for up to about a third of a second.
- Apps that block screenshots (banking, DRM video) cannot be checked. The user can cover them fully.

## Alternatives considered

- **MediaProjection:** needs consent every session, shows a recording chip, and stops each time the phone locks.

## Amended by 0060 (2026-12-20): a short peek on Android 11 to 13

- Cover-first still needs Android 14, with one exception: a full-screen ad.
- On Android 11 to 13 the ad is covered at once. 2 s later the shield lifts its covers for one display screenshot, then covers again.
- The flash measured about 20 to 65 ms on an emulator. Not measured on an Android 11 to 13 phone yet.
- Reels, Shorts and Sponsored posts still need Android 14.
