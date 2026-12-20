# 0061. Frosted covers: blur behind each cover, with a strength slider and a preview

- **Status:** Accepted 2026-12-21 (not shipped yet; checked on the Android 16 emulator only)
- **Date:** 2026-12-21
- **Type:** Technical
- **Affects:** `core:model` (`CoverLook`, `FrostStrength`, `FrostAvailability`, `FilterSettings.coverLook`, `frostStrength`, `resetShield`), `feature:shield` (`FrostPlan.kt`: `FrostRules`, `FrostTargets`, `FrostPlanner`; `FrostWindows.kt`: `CrossWindowBlur`, `FrostWindow`; `OverlayRenderer`, `OverlayScene.frost`, `ShieldController.render`, `ShieldRuntime`, `ShieldReportState`, `CoverColors`), `android/app` (How the shield hides: `CoverLookSettings.kt`; Diagnostics; `strings_cover_look.xml` in English and Arabic; `cover_preview_landscape.xml`). Amends 0009, 0029, 0039, 0046, 0047 and 0054.

## Context

Covers are solid slate in the cover-first modes. Blur after it shows draws a coarse pixel blur from the last screenshot. Ahmed asked for covers that look like frosted glass: the cover comes at the same moment, but what is behind it shows heavily blurred and live. Android 12 (API 31) can blur behind a window in the system compositor. No screenshot is needed, a video keeps moving under the glass, and the app never reads those pixels.

## Decision

**Setting.** "How covers look" sits on the How the shield hides screen, under the modes. The mode decides the standard look, so both sit together.

| Option | Shown as | Default | What covers do |
| --- | --- | --- | --- |
| `STANDARD` | "Solid" in the cover-first modes, "Coarse blur" in Blur after it shows | Yes | Today's look: solid slate, or the 6-block pixel blur for people in Blur after it shows |
| `FROSTED` | "Frosted" | No | Every cover is frosted where the phone can blur: people, the risky-moment window cover, the ad cover, Reels and Sponsored post covers |

- A strength slider shows only with Frosted: 11 stops, 0 to 100, default 50. No number is shown.
- The value is saved when the finger lifts. The preview follows the finger at once.
- Old settings load as `STANDARD` with strength 50. "Reset screen shield settings" restores both.
- A screen that cannot be checked (`PROTECTED_SCREEN`) stays solid: nothing under it was ever seen.
- Veils for unchecked scrolled content stay as they are: 90% slate, so motion shows (0039).

**Strength.** The slider maps linearly to a blur radius of 32 dp to 64 dp; 50 is 48 dp.

- 32 dp is the minimum. On the emulator (1080 x 2400, 420 dpi) 24 dp still showed the outline of a head and a collar on a full-screen portrait. 32 dp left only a light blob: no face, no body outline.
- 64 dp is the maximum. Past it, a cover reads as a flat grey, not glass.
- The radius is in dp, so it scales with the screen. A cover over a small face blurs far more than its size.
- A light tint lies on the glass: the cover's slate at 40% (`CoverColors.FROST_TINT`). It mutes colours, so shapes fade more.

**Preview.** A drawn landscape (`cover_preview_landscape.xml`) with one cover in the middle. No person, no photo.

- Frosted: the picture inside the cover is blurred with `RenderEffect.createBlurEffect`. The radius is scaled by preview width over screen width, so it looks like the real cover.
- Solid and Coarse blur are drawn like the shield draws them.
- The preview shows the look the shield shows now. Without blur it shows the standard look and a note: "Frosted is not available on this phone…", or "Battery saver turned blur off…".

**Rendering.** `Window.setBackgroundBlurRadius` blurs behind a window, inside its bounds and round corners. `FLAG_BLUR_BEHIND` blurs the whole screen, so it cannot cover one person. Only a `Window` has a background blur, so each frosted window is a `Dialog` of type `TYPE_ACCESSIBILITY_OVERLAY` that takes no touches.

- A pool of 4 frosted windows sits under the overlay. The overlay window stays on top and draws the tint, icons and labels.
- The pool is added while the overlay shows nothing, so the overlay never has to leave the screen. On the emulator: 4 windows in 9 to 29 ms, once per shield start.
- `FrostTargets` picks the covers: the window cover first (split around its holes, its 3 biggest pieces), then Sponsored posts, then the biggest people. At most 4 windows. Covers past that stay solid.
- A window cover with corner peeks and an X hole is cut into bands at every hole edge. With the 4 corner peeks it is exactly 3 pieces, and the corners stay sharp.
- `FrostPlanner` moves the windows. The overlay draws every cover solid at once, as before. A part turns to glass only where the window's blur is surely on screen: the window was placed there and drew a frame (frame commit, then 2 display frames).
- While a window moves, only the overlap of its old and new place is glass. The rest of the cover stays solid.
- A cover that leaves half its window hides it and stays solid until it has stood still for 120 ms. At most one move per window every 100 ms: each one is a call to the window manager.
- So the cover appears at the same moment as today. The glass follows about 120 to 150 ms later on the emulator.

**Fallback.** `WindowManager.isCrossWindowBlurEnabled` and its listener decide. Android 11 has no blur.

- Blur off (Android 11, battery saver, a phone that disables blur, heat, a setting): every cover shows the mode's standard look at once. Solid in the cover-first modes, the coarse pixel blur in Blur after it shows.
- The windows hide. The overlay draws the solid cover in the same pass.
- Each frosted window's own background is solid whenever it draws with blur off. Android redraws it when it turns the blur off, so clear glass does not stay up while the app catches up.
- Blur back on: the windows show again, and the covers turn to glass after their first frame.

**Shield checks.**

- Android 14 and newer take screenshots of the app's window only. The blur happens in the compositor, so checks see the real content. Emulator: a woman under a frosted ad cover was found on every check (F 0.96 to 0.98).
- Android 11 to 13 take display screenshots, which show the overlay and the blur. Frosted people covers stay held boxes as before (0029): a held crop is never classified, and detections inside it belong to it. Emulator (acting as Android 13): every check under frosted covers found nobody and kept both covers held, as with solid covers. A blurred person was never seen or classified.
- Android 11 to 13 keep a full-screen ad's cover solid, and frost nothing while it shows (`FrostRules`). The ad peek finds Ghadd's cover in a frame by its slate colour (0060), and no window may stay up under a peek. Emulator: the peek ran as before (uncovered 47 ms, woman found, kept covered).
- `FrameMask` paints out only the pause button. The frosted windows sit under it and never change it.

**Reports and Diagnostics.** `report.json` records `coverLook`, `frostStrength` and `frostRadiusDp` in the settings block, and `frostedCovers` (the availability). Diagnostics has a "Frosted covers" section: available now or why not, and the chosen look and radius. Logcat says how many frosted windows show and whether blur is on.

## Consequences

- The default is unchanged. Frosted is opt in.
- Frosted costs more on slow phones. Each frosted window is one more blur pass in the compositor.
- Emulator, software GPU: the shield's frames during a scroll took p50 125 ms and p90 200 ms with Frosted, against 53 ms and 73 ms with Solid. Planning and window calls on the main thread took p50 0.06 ms and p95 0.4 ms per frame with changes.
- These numbers are not a phone. The Galaxy M31 class is not measured. The cap of 4 windows bounds the cost.
- During a scroll the glass lags its cover. Thin solid strips show at the leading edge, and the glass can trail the cover for up to about 0.2 s. Content is never shown plainly.
- Thin bright lines can show faint bands in a strong blur: the compositor's blur is an approximation.
- New strings in English and Arabic. The Arabic needs a native review, like other new strings.

## Alternatives considered

- **Blur the last screenshot under each cover:** no screenshot exists before the first check, it is not live, and on Android 14 the window screenshot would need copying and scaling on every frame.
- **One full-screen window with `FLAG_BLUR_BEHIND`:** blurs the whole screen, also outside the covers and over an ad's X hole.
- **One window per screen region:** a region holds several covers that move on their own; it blurs more than the covers.
- **A hidden `ViewRootImpl` blur drawable, many blur regions in one window:** not public API.
- **Move each window on every frame:** a window manager call per window per frame on the main thread. The planner spaces moves and keeps the cover solid meanwhile.
- **Keep frosted ad covers on Android 11 to 13 and find them by a pattern:** the blur is not a fixed colour. A solid ad cover keeps 0060 safe and simple.
- **Fallback to solid in Blur after it shows too:** the mode's own look, the coarse blur, is closer to what the user chose.
