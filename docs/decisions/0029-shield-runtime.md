# 0029. Shield runtime: capture, rendering, models and battery

- **Status:** Accepted (fail-closed rules amended by 0036; amended by 0039; build-time fetch amended by 0040; debug buffer added by 0046; shroud labels added 2026-12-16, phone review item 18; the corner X search, item 27; a touchable "Close ad" window was added and removed the same day; amended by 0057: a second model thread, the graphics-chip gender file in the build; 0058 adds the floating pause button's windows; amended by 0060: ad peeks on Android 11 to 13; amended by 0061: blurred covers from the shield's screenshots; amended by 0039 on 2026-12-21: a person's cover stays inside their photo or video)
- **Date:** 2026-12-16
- **Type:** Technical
- **Affects:** `core:detection` (`ModelSpec`, `ModelStore`, LiteRT runners, `fetchModels` task), `feature:shield` (`CaptureScheduler`, `ShieldController`, `FrameAnalyzer`, `OverlayRenderer`, `GhaddAccessibilityService`)

## Context

Decisions 0005, 0006, 0009, 0011, 0014, 0021 and 0024 say what the shield does. They leave the runtime open. The runtime decides when to capture, how to draw, where models come from, and how to save battery.

## Decision

**Capture** (`CaptureScheduler`):

- Capture only after a screen change: window state, content or scroll events. No change, no capture.
- Debounce **80 ms**, so a change can finish drawing.
- During a long scroll, capture at least every **340 ms**.
- Never start captures closer than **340 ms**. Android rejects screenshots under 333 ms apart.
- One capture at a time. A refused screenshot is retried after the interval.
- Android 14+: `takeScreenshotOfWindow` on the front app window. Our overlay is not in it.
- Android 11 to 13: `takeScreenshot` of the display. Our own patches are in it.
- Frames are scaled to at most **1024 px** on the long side. The GPU scales into a reused `ImageReader`. A software copy is the fallback.

**Our own patches on Android 11 to 13:**

- The capture shows our patch, not the person under it.
- So a patch's box is fed back to the tracker as a "held" detection. Held crops are never classified.
- A held box is released after **9** frames, or on a window change or a scroll with no known distance. Then the detector must find the person again.
- Known scroll distances move patches with the content between frames.

**Rendering** (`OverlayRenderer`):

- One full-screen `TYPE_ACCESSIBILITY_OVERLAY` window. It takes no touches.
- The window is hidden when there is nothing to draw, so it costs no composition.
- **Blur mode blurs.** Each person becomes a grid of at most 6 averaged blocks, stretched with filtering, plus a light tint.
- **Smart Strict and Strict everywhere cover.** An opaque calm slate-green rectangle with a small shield icon. No outline shows through.
- Patches grow **6%** on each side, so limbs at the edge stay hidden.
- A shroud covers a whole window: cover-first, a covered ad, or a protected screen.

**Cover-first and ads:**

- On Android 14+, when risk is HIGH, a structural change raises the shroud before the capture.
- Text-only changes, such as a timer, do not raise it.
- The shroud drops only when the newest change was checked.
- After **3** failed captures in a row, the shroud drops. The user is never trapped.
- An ad is flagged when someone stays hidden after two frames. A person seen once triggers one more capture.
- Close buttons come from the element tree first, then from an X glyph in the corners.
- No close button after the user's delay: a band of **12%** of the shorter side is uncovered at each edge.

**Models** (`ModelSpec`, `ModelStore`):

- `models.json` describes both models. `ModelSpec` holds the whole schema until `docs/architecture/model-format.md` lands.
- Unknown fields are ignored. Only `version` 1 is read.
- Downloaded models (`filesDir/models`) win over bundled assets (`models/`).
- Every file must match its sha256. Bundled files are copied once to `noBackupFilesDir`, because the runtime loads files.
- No usable model: the shield reports `ModelsMissing` and hides nothing. It never crashes.
- GPU: LiteRT `CompiledModel` with `litert-gpu`, for float models. CPU: the interpreter with XNNPACK, 2 threads, reused buffers.
- Models are opened, run and closed on one "ghadd-shield" thread.

**Build-time fetch** (`:core:detection:fetchModels`):

- Downloads `models.json` and both files from the `models-latest` release into generated assets.
- Only when they are absent. It checks every sha256.
- Offline, or with no release yet, it logs a warning. The build never fails.
- Skip it with `-Pghadd.fetchModels=false`. Gradle offline mode skips it too.

**Battery:**

- Screen off, an allowlisted app, our own app, or no settings yet: no captures, no overlay. State `Paused`.
- Element trees are read at most twice a second, and only when a rule needs them.
- Tree reads stop at **1,500** nodes and 40 levels.
- `BOTH` and "hide all people" skip the classifier.
- Models and frame buffers are released when the service disconnects.

**Protected screens** (`FLAG_SECURE`):

- Default: leave them alone. Nothing is checked, nothing is covered.
- If the app asks (`ShieldHost.coverProtectedScreens`), cover the whole window.
- On Android 11 to 13 the display capture shows them black. They are left alone.

## Consequences

- Static screens cost nothing after the first check.
- On Android 11 to 13, a person held under a patch can show for one capture every few seconds while the screen changes.
- Cover style is stronger but heavier on the eye. `HideStyle.forMode` is the single place to change it.
- The GPU frame path and the GPU model path are not tested on a device yet.
- The software frame path allocates a full-size bitmap per frame.
- The GPU model path copies the output once per frame.
- LiteRT adds about 10 MB of native code per ABI. The app may want ABI splits.
- `coverProtectedScreens` should move into `FilterSettings`.

## Alternatives considered

- **Fixed-rate capture (3 fps always):** simple, but wastes battery on static screens.
- **Trailing debounce only:** a long scroll is never checked until it stops.
- **Hide the overlay during capture on Android 11 to 13:** flashes content up to 3 times a second.
- **Blur in every mode:** shapes and colors still show in the stricter modes.
- **`RenderEffect` blur:** needs Android 12. Block averaging works on Android 11 and costs less.
- **Interpreter with the GPU delegate:** LiteRT 2.x dropped delegates from the interpreter.
- **Fail the build without models:** blocks contributors and CI until `ml/` publishes a release.

## Amended (2026-12-16, phone review item 18): labels on large covers

- A shroud carries a label that says why the screen is covered. The overlay draws it in the middle of the shroud: the icon, one line in 16 sp and an optional note in 14 sp, centred, at most 320 dp wide. Sizes in sp follow the user's font size; at 2.0 the label wraps and still fits a full-screen cover.
- Texts: an ad (decision 0014, amended), cover-first at a risky moment "Checking this for you…", Strict everywhere "Checking…", a protected screen the user asked to cover "This screen can't be checked. It stays covered."
- Covers over one person and the scroll veils (decision 0039, amended) have no text.
- Texts are fixed strings in `feature:shield` (`values`, `values-ar`). They never name or describe what is under the cover.
- The overlay view is a polite live region; its content description is the label without seconds, so TalkBack reads each new label once.

## Amended (2026-12-16, phone review item 27): corner search and peeks

Decision 0014 (amended) adds ways out of a covered ad. The runtime changes:

- **No actions.** A "Close ad" window and a Back/Home action were built and then removed (decision 0014, amended). The cover window takes no touches. The service performs no accessibility actions.
- **Close buttons.** The X check runs on every capture under an ad cover, on all four corners, in dp-sized areas, also after the element tree found a button (for the debug log). The 4 x 4 grid of 12% squares is gone. A found X goes after 3 checks in a row miss it.
- **Captures.** A flagged ad with no close button is captured once a second for its first minute, without screen events. Each capture under an ad cover asks for an element-tree read (at most two a second, as before).
- **Corners.** 5 s after the ad opened, 56 dp squares at the corners of the ad window inside the app area are cut out of the cover, except where a hidden person's cover reaches.

## Amended by 0057 (2026-12-20): the gender model for the graphics chip

- **Threads.** On a slow phone a second thread, "ghadd-gpu-model", compiles and runs the gender encoder for the graphics chip. The inference thread sends each run to it and waits. Every other model stays on "ghadd-shield".
- **`ModelStore`.** `load` is unchanged. `findGpuModel` finds the optional file on request: the downloaded folder first, then the assets, with the sha256 check. A missing or bad file never makes the models missing.
- **Build-time fetch.** The tasks also take `gender-gpu.tflite` when `models.json` has a `gpu` section. It is optional: the build passes without it. `-Pghadd.bundleGpuModel=false` leaves it out. Builds from `-Pghadd.modelsDir` keep their files in their own folder.

## Amended by 0058 (2026-12-20): the floating pause button's windows

- The cover window is no longer the service's only overlay window. The floating pause button has its own small window, and it takes the touches on itself.
- While the button is dragged, a third window shows the X target. It takes no touches.
- The cover window still takes no touches. The service still performs no accessibility actions.
- A display screenshot (Android 11 to 13, or the fallback on Android 14 and later) shows these windows. `FrameMask` paints them out of the frame before any check.
- The button's window is added again after the cover window is added, so it stays on top.

## Amended by 0060 (2026-12-20): ad peeks

- "Hide the overlay during capture on Android 11 to 13" stays rejected for normal use. It is now used once or twice per full-screen ad, for its peek.
- During a peek the overlay window stays and draws nothing (`OverlayScene.peek`). A frame-commit callback says when that frame went out.
- A peek frame does not count as showing the overlay: no held boxes, and the X search runs. `FrameMask` still paints out the pause button.

## Amended by 0061 (2026-12-21): blurred covers

- "Blur mode blurs" under Rendering is replaced. A blurred cover shrinks its region into cells of 32 to 96 dp, smooths them twice, and stretches them back.
- Blurred applies to every cover in any mode that picks it. Blur after it shows picks it by default.
- Each checked screenshot also blurs the whole frame once. A large cover shows that blur the moment it appears.
- One overlay window, as before. The cross-window blur of the first version was dropped the same day.
- Android 11 to 13: a frame that shows a cover never refreshes that cover's blur. A held crop is never classified. A full-screen ad's cover stays solid there.

## Amended by 0039 (2026-12-21): a person's cover stays inside their picture

- "Patches grow 6% on each side" was already 10% (0039, 2026-12-16). The grown cover is now clipped too.
- A person's cover stays inside the photo or video view they are in. With no such view, a usable face limits it.
- A limit only shrinks a cover. A shroud does not change.
- Later the same day: a box over several pictures gets one cover per picture. A weak box over most of the screen and several pictures gets no cover.

## Amended (2026-12-23): the GPU frame path works

- The GPU path never drew anything before this date. Its `RenderNode` was sized inside `apply`, where `width` and `height` are the node's own, still 0.
- So the first frame after each start was black, the second gave no image, and the software copy took over for good. 1.0.2 has this bug.
- Fixed and measured on a Galaxy S26 with test pictures: 400 of 400 frames right. Median 9 ms instead of 28 to 32 ms back to back, and 23 ms instead of 62 to 65 ms with 40 ms between frames.
- The fixed frame matches the software copy: a mean difference of 0.4 of 255 on a detailed picture.
- `FrameReaderDeviceTest` checks the pixels on a phone or an emulator. It does not run in CI.
