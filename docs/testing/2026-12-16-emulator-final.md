# Ghadd final emulator regression (Android 16, emulator-5554, apk flavor, main @ ff-only up to date)
Shots: /private/tmp/claude-501/s/017191989520/scratchpad/emu-shots-final/

1. Onboarding: PASS. 7 steps, step 3 now opens at the top (bug A fixed). Notification + VPN consent OK, shield enabled via settings. Home: filter On, shield On, Smart Strict, Women. Log: "models ready (BUNDLED): detector cpu, classifier cpu".
2. Disclosure gate (0040): PASS. After Stop protection, Start went straight to the filter (no disclosure, no VPN prompt: both already accepted/consented). The not-yet-accepted path was not exercised.
3. About/Licenses: PASS. Model credits (YOLO11n AGPL-3.0, TinyCLIP MIT, Open Images CC BY, COCO CC BY) show. Open-source licenses screen lists libraries (all Apache-2.0); Detection models notice and 2 MB LiteRT third-party notices open and scroll.
4. No Google libs: PASS. `unzip -l ... | grep -ci 'gms\|play/core'` = 0.
5. DNS: PASS. xhamster.com 127.0.0.1; example.com resolves; www.google.com -> forcesafesearch 216.239.38.120; CNAME chains resolve (en.wikipedia.org -> dyna.wikimedia.org, cdn.jsdelivr.net -> cloudflare.net); doubleclick.net resolves (known, not in list).
6. No VPN takeover (0041): SKIPPED. Only com.android.vpndialogs installed, no second VPN app.
7. Kill restore (0038): PASS. kill -9 pid 19309: new process 19694 and VPN CONNECTED at t+2 s; xhamster.com blocked, example.com resolves; shield service still bound.
8. Shield: PASS. Curie portrait fully covered (21); after a 1000 px swipe, no ghost at 3 s or 8 s (22, 22b). Diagnostics shows p50/p95 rows with samples (25); cover-after-check p95 797 ms (2 samples) and capture-to-result p95 324 ms are over budget (emulator, known).
9. Pause/resume: PASS. Shield pause 15 min: "Paused until 4:26 AM", portrait visible; Resume: cover back. Filter pause from notification: xhamster.com resolves; Resume: blocked on the first ping and 2 more.
10. Logs: PASS. `logcat -b crash` empty. No FATAL/AndroidRuntime from Ghadd. Only hiddenapi notes, 2x `W GhaddFrameReader: IllegalStateException: no frame from the GPU` (04:10:00, 04:10:18, while Chrome loaded), and one AppOps SecurityException during reinstall.

## Bug (minor)
A. Stale cover over the notification shade. Steps: Chrome showing a covered portrait, run `cmd statusbar expand-notifications`. Expected: cover dropped (front app is System UI). Actual: the Chrome cover (x 177-905, y 643-1569) stays over the shade for 9+ s (32, 33, 36 shows it gone after Ghadd was in front) and hides the notification's Pause actions. Likely: feature/shield ShieldWindows/ShieldRuntime ignores System UI as front app but does not clear boxes on that switch (see 0041 "stops running" clear: also clear on switch to an ignored window).
B. (cosmetic) Cover top sits ~20 px below the photo top; a dark sliver of the photo shows above it (21, 31).

Final state: apk flavor installed, filter on (VPN connected), shield on and resumed, Women + Smart Strict, Chrome open on Marie Curie.

## Fixed (re-test 2026-12-16, apk debug build with the fixes, same emulator)
Shots: /private/tmp/claude-501/s/017191989520/scratchpad/fix-ab/ (adb `exec-out screencap -p`; debug log `log.tag.GhaddShield DEBUG`).

A. FIXED. Chrome with the Curie cover, then `cmd statusbar expand-notifications`: the log says "system UI in front: true" and draws nothing within about 50 ms of the shade's first event. The shade and its Pause buttons are clear at 0.5 s and 3 s (v02, v03). `cmd statusbar collapse`: the same cover is back at once, and a capture confirms it 0.2 s later (v04, v05). Quick settings: same (v06, v07). A normal keyboard (Find in page, 37% of the screen) keeps the cover (v10). Lock screen not exercised: this emulator has no lock set. Decision 0039, amended.
B. FIXED. Every hide box now grows 10% per side, at least 8 px. The detector's box starts 72 px below the photo top; the cover now starts above it, and no sliver of the photo shows (v01, v11, v11-top).

Seen during the re-test, not fixed (build before the fixes, same page): after the address-bar keyboard was closed, the detector found Curie again as a new track, and the classifier called her MALE 88%. That is over the 0.85 reveal threshold, so the portrait was shown uncovered (m02, m03). On the next app start she stayed covered. Classifier accuracy, not overlay logic.

C. FIXED (decision 0042, the Curie MALE 88% reveal above). apk debug build of the reveal-vote change, same emulator, Women + Smart Strict, debug log on. Shots: /private/tmp/claude-501/s/017191989520/scratchpad/votes/shots/ (`exec-out screencap -p`, 0.8 s and 2.5 s after each return; contact sheets `../curie-sheet.png`, `../omni-sheet.png`, `../obama-sheet.png`).
- Curie, 5 cycles of two 1,500 px swipes away and two back: covered in 10 of 10 shots (r1a to r5, r1 to r5). Each return made a new track. It took over the old track's FEMALE vote and was not classified again.
- Curie, 3 cycles of the original repro (tap the address bar, suggestions hide the page for 3 s, Back twice): covered in 6 of 6 shots (o1a to o3). The track found again took over the FEMALE vote each time.
- Curie's answers across all runs: MALE 0.54 to 0.80 (12) and FEMALE 0.60 to 0.97 (8). None reached 0.92 for MALE.
- Found during the re-test and fixed before the shots above: a box that scrolled off the screen was not moved back by the return scroll, and a 15-frame memory ran out during one round trip (16 captures). Now boxes move across the whole scroll axis and the memory lasts 10 s.
- Barack Obama (target Women, a man, over-hiding allowed): shown on 5 of 5 returns (b1 to b5) and in the 0.8 s shots (b1a to b5a). Each return kept him covered for one capture until the second sure vote. Answers: MALE 0.95 to 0.99 (11).
