# 0061. Blurred covers from the shield's own screenshots, with a strength slider and a preview

- **Status:** Accepted 2026-12-21, reworked the same day (not shipped yet; checked on the Android 16 emulator only). The first version used cross-window blur; see History.
- **Date:** 2026-12-21
- **Type:** Technical
- **Affects:** `core:model` (`CoverLook`, `BlurStrength`, `FilterSettings.coverLook`, `blurStrength`, `coverLookEffective`, `resetShield`), `feature:shield` (`CoverBlur.kt`: `CoverBlur`, `BlurSpec`, `PlacedBlur`, `BlurPatch`, `PersonBlur`; `OverlayScene` (`Patch.blur`, `Shroud.backdrop`, `HideStyle.of`), `OverlayRenderer`, `FrameAnalyzer`, `ShieldController` render and capture paths, `ShieldReportState`, `CoverColors`), `android/app` (How the shield hides: `CoverLookSettings.kt`; `strings_cover_look.xml` in English and Arabic; `cover_preview_landscape.xml`). Amends 0009, 0029, 0039, 0046, 0047 and 0054.

## Context

Covers are solid slate in the cover-first modes. Blur after it shows drew a coarse 6-block pixel blur of each person. Ahmed asked for covers that show what is behind them, heavily blurred, at the same moment as today.

The first version (2026-12-21) used Android's cross-window blur. On Ahmed's Galaxy S26 (Samsung, Android 17) that blur is off: `mBlurEnabled=false`, and the phone has no `ro.surface_flinger.supports_background_blur`. Samsung does not turn it on. The Galaxy M31 very likely does not either. So frosted covers fell back to solid on most Samsung phones.

Ahmed decided on 2026-12-21: drop the cross-window blur. Blur the shield's own screenshots, on every phone.

## Decision

**Setting.** "How covers look" sits on the How the shield hides screen, under the modes.

| Option | Shown as | Default in | What covers do |
| --- | --- | --- | --- |
| `SOLID` | "Solid" | Smart Strict, Strict everywhere | A calm solid colour. Nothing shows through. |
| `BLURRED` | "Blurred" | Blur after it shows | What is behind shows heavily blurred. It updates with each checked screenshot. |

- `FilterSettings.coverLook` is null until the user picks. Null follows the mode (`coverLookEffective`), like Safety check first.
- A strength slider shows only with Blurred: 11 stops, 0 to 100, default 50. No number is shown.
- The value is saved when the finger lifts. The preview follows the finger at once.
- Old saved values: `STANDARD` becomes null, so it follows the mode. `FROSTED` becomes `BLURRED`. The stored strength stays; its JSON key stays `frostStrength`.
- "Reset screen shield settings" sets the look back to null and the strength to 50.
- Blur after it shows now uses this blur at the default strength. The 6-block pixel blur is gone.

**The blur** (`CoverBlur`). It runs on the inference thread, on the frame the models read (at most 1024 pixels on the long side, decision 0029).

1. Shrink the region into cells of `BlurStrength.cellDp` on screen. Each cell averages at most 8 x 8 samples.
2. Smooth the small picture twice with a 1-2-1 filter across and down. This hides the cell edges.
3. The overlay stretches it back over the cover with bilinear filtering, as a `BitmapShader`.
4. A light tint lies on top: the cover's slate at 33% (`CoverColors.BLUR_TINT`).

- At most 64 cells per side. Bigger regions get bigger cells, so the cost has a fixed ceiling.
- Only the small picture is kept: at most 64 x 64 pixels. No RenderEffect, no extra screenshot, any API level.
- The settings preview runs the same `CoverBlur.shrink` on the drawn landscape. Its cells are scaled by preview width over screen width.

**Strength.** The slider maps linearly to a cell of 32 dp to 96 dp; 50 is 64 dp. Two smoothing passes at every stop.

- 32 dp is the minimum. On a full-screen portrait (1080 x 2400, 420 dpi) 24 dp still showed a head and neck outline. 20 dp and less showed the hair line, the face and the collar. 32 dp left a soft light blob: no face, no body outline.
- 96 dp is the maximum. The whole screen is 4 x 10 cells: a soft colour wash.
- The cell is in dp, so it scales with the screen. A small person gets very few cells.
- See the emulator measurement below for the pictures behind these values.

**When covers get their blur.**

- Each checked screenshot also blurs the whole frame once (`CoverBlur.screen`). The controller keeps it as the backdrop.
- A window cover (risky moment, full-screen ad) or a Sponsored post cover shows the backdrop the moment it appears. It may show the previous screen for a moment; it is blurred.
- Each new checked screenshot replaces the backdrop, up to about 3 a second.
- A post cover's backdrop moves with the post since the capture it was cut from.
- People covers blur their own region from the frame they were found in, as Blur after it shows did. The blur moves with the cover between checks (0039).
- No backdrop yet (the first moment after the shield starts): large covers are solid until one exists.
- The backdrop is dropped whenever the shield stops checking: a pause, a stop, an ignored app, Ghadd in front. Solid drops it too.
- A screen that cannot be checked (`PROTECTED_SCREEN`) stays solid: nothing under it was seen.
- Veils for unchecked scrolled content stay 90% slate, so motion shows (0039).
- The cover appears at the same moment as before. Only its fill changes.

**Android 11 to 13.** Display screenshots there show Ghadd's own covers. A blurred cover must never be refreshed from a frame where it shows.

- The controller tells the analyzer which covers were on screen at the capture's start and end (`AnalysisRequest.drawn`).
- A person whose box touches one gets no new blur. Their cover keeps the blur from the last frame before it (`PersonBlur`). A new person with no earlier blur is solid.
- A frame that shows the overlay never feeds the backdrop. An ad peek frame (0060) lifts every cover, so it may.
- Held boxes do not change: a held crop is never classified (0029).
- A full-screen ad's cover stays solid there. `CoverInFrame` finds a failed peek by the cover's exact slate (0060). A blurred cover has no fixed colour. A peek frame that showed it could pass as clean and uncover an ad. Solid keeps 0060 safe and simple.
- Cover-first, Sponsored posts and veils need Android 14 (0009). So on 11 to 13 only people covers are blurred.
- `FrameMask` still paints out only the pause button.

**Reports.** `report.json` records `coverLook` (`SOLID` or `BLURRED`, the look in use), `blurStrength` (0 to 100) and `blurCellDp` in the settings block. The debug log line "analysis:" ends with the blur times: "blur screen N us people N us".

## Consequences

- The default changes only in Blur after it shows: its people blur is smoother and stronger. Cover-first modes stay solid by default.
- Cost per checked screenshot on the emulator: p50 0.2 ms, max 2.3 ms (below). The models take 30 to 600 ms of the same check.
- Memory: one backdrop of at most 64 x 64 ints, and one small picture per hidden person. Each becomes a tiny bitmap while drawn.
- A large cover shows the last checked screenshot. It can be up to one check old, and from the previous screen right after a switch.
- A window cover does not move. When content scrolls under it, its blur waits for the next check.
- Every Samsung phone gets the same look. Nothing depends on the compositor.
- New strings in English and Arabic. The Arabic needs a native review, like other new strings.

### Emulator measurement, 2026-12-21

Android 16 emulator, 1080 x 2400 at 420 dpi, frame 461 x 1024. From the "analysis:" debug lines, strength 0 (the most cells).

| What | Samples | p50 | p90 | max |
| --- | --- | --- | --- | --- |
| Whole-screen blur, covered ad | 110 | 0.17 ms | 0.42 ms | 2.27 ms |
| A person's blur | 37 | 0.07 ms | 0.10 ms | 0.11 ms |
| Both, per checked screenshot | 37 | 0.22 ms | 0.26 ms | 0.33 ms |

- Screenshots of the strength stops over a full-screen portrait (a test ad): 0 shows a soft light blob, 50 a dimmer blob, 100 a wash. No face and no body outline at any stop.
- A simulation of the same `CoverBlur` code at 12 to 96 dp chose the minimum. 12 to 20 dp showed the face and collar; 24 dp a head outline.
- The ad cover showed the host app's last screenshot, blurred, on its first frame. The next check replaced it with the ad.
- With `disable_window_blurs 1` (`mBlurEnabled=false`, as on the Galaxy S26) covers looked the same.
- Acting as Android 13: the ad cover stayed solid; two peeks ran (uncovered 31 ms each). The first frame that showed no cover gave a person blur; frames with the overlay gave none and no backdrop.
- Not measured on a phone. A Galaxy M31 class phone is slower; the cost has the 64 x 64 ceiling.

## Alternatives considered

- **Cross-window blur (the 2026-12-21 version):** off on Samsung phones. See History.
- **RenderEffect on a copy of the screenshot:** needs Android 12 and a full-size copy per frame.
- **A real Gaussian blur on the CPU:** costs far more per frame. Shrinking first gives the same look at a few cells.
- **Take a new screenshot when a cover appears:** the cover would wait for it. Android also limits screenshots.
- **Keep the ad cover blurred on Android 11 to 13 and compare the frame with what Ghadd drew:** a peek that misjudges a frame uncovers an ad. Solid stays safe.
- **One pass, no smoothing:** the cell edges show as a soft grid.

## History

### 2026-12-21: frosted covers with cross-window blur (replaced)

- "How covers look" offered Standard and Frosted. Standard kept the mode's look; Frosted used `Window.setBackgroundBlurRadius`.
- A pool of up to 4 overlay windows (`FrostWindows`, `FrostTargets`, `FrostPlanner`) sat under the overlay. Covers turned to glass 120 to 150 ms after they appeared.
- The radius was 32 to 64 dp. 24 dp still showed a head on a full-screen portrait.
- Without blur (Android 11, battery saver, a phone that disables it) covers kept the mode's look. Diagnostics had a "Frosted covers" section, and reports a `frostedCovers` field.
- On the Galaxy S26 (Android 17) cross-window blur is off: `mBlurEnabled=false`, no `ro.surface_flinger.supports_background_blur`. Samsung does not enable it. So Ahmed dropped it on 2026-12-21.
- Removed in the rework: the window pool, its planner and rules, the availability listener, the Diagnostics section, the report field, and their tests.

## Amended 2026-12-21: lighter blur, a clearer preview

- Ahmed found the blur too strong on the S26, and the preview hardly changed with the slider.
- Cells now go from 20 dp (lightest) to 72 dp (strongest), default 46 dp. Before: 32 to 96 dp.
- At 20 dp a body's rough shape can show; a face does not. The hint now says "Even the lightest stop hides faces."
- The tint over the blur is 25% slate, down from 33%.
- The preview's cover takes 72% by 78% of the picture, so each stop shows a visible change.
