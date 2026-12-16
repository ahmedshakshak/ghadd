# Ghadd shield emulator test 4 (Android 16, emulator-5554)
Shots: /private/tmp/claude-501/s/017191989520/scratchpad/emu-shots-4/

1. PASS. Build ok; fetchModels ran; APK holds models.json, detector.tflite, gender.tflite. Home: Screen shield On. Log: "models ready (BUNDLED): detector gpu, classifier cpu".
2. PASS with notes (Blur, Women; 01-home, 10b, 12, 13, 11). Curie hit, Merkel hit, Obama visible (correct). Einstein (old b/w portrait) wrongly blurred.
3. PASS. Men: Obama blurred, Merkel visible. Both and All: both blurred (17-20).
4. FAIL (Smart Strict, 22/24): covers trail on old positions and stay while the page moves. Final state ok; one woman unhidden.
5. PASS with note. Strict: full-screen cover for ~1.2 s scroll, reveals within 1.5 s of stop (26-*). Choppy as described.
6. FAIL vs budgets (29-diagnostics). Cover first p50 66 / p95 226 ms (5 samples, budget 100). Cover after check p50 752 / p95 933 (32, budget 400). Capture to detection p50 313 / p95 487 (250 samples, budget 250). Log warns "CAPTURE_TO_RESULT p95 535 ms". Emulator upper bound.
7. PASS. Ignore Chrome: no covers, scrolling too (32, 33). Undo: covers back (36).
8. PASS. Pause 15 min: "Paused until 2:51 AM", no overlays (39). Resume ok.
9. PASS. Crash buffer empty; no FATAL/AndroidRuntime; only the p95 warnings.

## Bugs
A. Stale blur box after scroll (Blur). Steps: Women+Blur, Wikipedia Marie Curie, swipe 1000 px past the infobox photo, wait. Expected: blur follows photo, nothing over text. Actual: a blur box stays over body text and past the photo for 17+ s (08-blur-scrollup-*, 06-blur-curie-4s: box 1460 px tall, photo 970). Clears only on the next scroll event. Likely: overlay is not re-checked after the last scroll event (no settle rescan) or old boxes are not dropped when capture fails. Look at feature/shield overlay and scheduler.
B. Stale covers in Smart Strict on a photo list (24-*). Several covers hang over empty text areas while scrolling; one wrong cover remained at 14 s. Same likely cause as A.
C. Time to cover is 2-3x over budget (step 6). Cover after check p95 933 ms.
D. Blur box and covers draw over the status bar (11, 13: top 90 px, status bar ends 136). Minor.
E. Blur box is ~10 px off the photo top (05-10b). Minor.

## Accuracy (settle state, Wikipedia infobox photos)
Correct hides 6 of 6 clear portraits (Curie, Merkel, Obama in Men/Both/All). Wrong hide 1 (Einstein in Women mode; policy leans to hide, 0012). Wrong show 0 on clear portraits. Misses: 1 small seated woman in a photo list (Tsai image, both Smart and Strict); partly visible heads not hidden. A bug-A ghost counts as wrong hide of text.

Final state: filter on, shield enabled, Women + Smart Strict, Chrome allowlist undone, shield resumed. Chrome first-run was skipped ("Use without an account").

## Fixed (re-test 2026-12-16, decision 0039)
Build: apk-flavor debug from this branch, 384 px detector (`models-latest`, sha256 f248863e...). Same emulator, Women. Shots: /private/tmp/claude-501/s/017191989520/scratchpad/emu-shots-5/

- A. FIXED (Blur, 71-A-*). Curie photo, 1000 px fling past it: at 1 s, 5 s and 17 s the blur sits on the part of the photo still on screen, nothing over text. Mid-fling (300 ms) the blur trails the photo by about 500 px until the next result.
- B. FIXED (Smart Strict, 52-B-*). Commons list: one cover per detected photo during the fling, no second cover over text; at 2 s and 14 s covers only on photos. Two Tsai photos are still not detected (model).
- C. IMPROVED, still over one budget (29-diagnostics before, 42-diagnostics-after). Same scripted workload (Curie and Commons, 20 flings), Smart Strict:

| Metric (ms) | Before p50 / p95 | After p50 / p95 | Budget p95 |
| --- | --- | --- | --- |
| Cover after check | 731 / 827 | 452 / 544 | 400 |
| Capture to result | 301 / 428 | 61 / 152 | 250 |
| Screenshot | 15 / 44 | 12 / 48 | - |
| Frame scaling | 26 / 77 | 20 / 45 | - |
| Detector input | 6 / 24 | 1 / 8 | - |
| Detector | 234 / 280 | 11 / 24 | - |
| Classifier, per crop | 35 / 63 | 25 / 37 | - |
| Result to overlay | 1 / 13 | 0 / 5 | - |

  "Before" is this branch's first commit (stage timings only, 320 px detector on the GPU path). "After" runs the 384 px detector on the CPU: the load-time check measured GPU 221 ms against CPU 5 ms. Cover after check stays over budget while scrolling: the oldest change waits 340 to 390 ms for the next screenshot Android allows. Cover first had no sample in either run.
- D. FIXED (60-D-*). Merkel photo cut by the window top: cover starts at 154 px, below the status bar (136).
- E. FIXED (60-D-merkel-2, 64-E-paused). Cause: window bounds cached from Chrome's opening animation (left 9 px). Detector box x 212 to 870, bottom 1097; photo x 213 to 868, bottom 1093.

Still open: during fast flings covers lag by up to a few hundred pixels (scroll events arrive about 100 ms apart). Small people in photo lists are missed by the detector.

Final state: filter on, shield enabled and resumed, Women + Smart Strict.
