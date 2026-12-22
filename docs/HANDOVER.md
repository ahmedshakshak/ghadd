# Handover: Ghadd: Gaze Guard

Read this first if you are picking up the project (human or AI agent). Then follow `AGENTS.md`.

- **Repo:** https://github.com/ahmedshakshak/ghadd
- **Full product spec (with research):** https://claude.ai/artifact/4REeNZKGN11RXMg8UVyBry
- **Status (2026-12-17):** v1 built, reviewed (security + correctness), tested on an Android 16 emulator and on Ahmed's Galaxy S942B (Android 17). Phone review items 1 to 27 are done (`docs/testing/2026-12-16-phone-review-notes.md`); item 26 (network speed) is built but not checked on the phone. Item 28 (small people) is deferred, item 29 (InstaPay) is parked, item 30 (misses, brief wrong-gender labels) is for later. Version 1.0.0. Not yet released: signing key and store accounts are Ahmed's steps.

## 1. What the app is

A free, open-source (AGPL-3.0) phone filter for people who want to guard their gaze. "Ghadd" comes from *ghadd al-basar*, lowering the gaze (Quran 24:30).

Two layers:

1. **Site filter:** a DNS-only VPN on the phone. Blocks adult, immodest, gambling and dating sites, malware and filter bypasses, plus apps the user picks. Forces safe search. Blocks ad networks in the APK and iOS builds.
2. **Screen shield (Android):** an Accessibility Service that detects people on screen and blurs or covers them. The user picks Women, Men or All people. Ghadd performs no accessibility actions: it never taps, types, scrolls or presses Back or Home.

On iOS (later), image filtering happens only inside an in-app filtered browser, because iOS lets no app see other apps' screens.

## 2. Decisions taken

Each row is now a decision record in `docs/decisions/` (index: `docs/decisions/README.md`). 0019 records the toolchain baseline.

| # | Decision | Type | Why |
| --- | --- | --- | --- |
| 0001 | Name: **Ghadd: Gaze Guard**; repo `ghadd` | Business | "GazeGuard" alone is taken (Mac App Store blur app, Chrome extension, Android screen-time app) |
| 0002 | License: **AGPL-3.0**, open source, free, no paid tier | Business | Lets us reuse HaramBlur's extension code (AGPL) and AGPL models (YOLO11, NudeNet) |
| 0003 | Platforms: **Android first**; iOS later | Business | Shield is impossible on iOS; Android delivers the main value |
| 0004 | Android domain filter: **build a minimal DNS-only VPN in Kotlin**, do not fork RethinkDNS; blocklists as sorted FNV-1a 64-bit hashes (`docs/architecture/blocklist-format.md`) | Technical | Lowest battery use (only DNS enters the tunnel), no GPL/MPL obligations, RethinkDNS has no DNS rewrites yet. Est. 7–9 weeks by hand |
| 0005 | Shield capture: **Accessibility Service screenshots** (≤3 fps, on change only); `takeScreenshotOfWindow` on Android 14+; **not MediaProjection** | Technical | MediaProjection needs consent every session, shows a chip, stops on screen lock |
| 0006 | Detection: **whole-person detector** + gender classifier on each crop + IoU tracker; lean toward hiding when unsure; YOLO11n (AGPL ok). Since 0043: BlazeFace face detector and one TinyCLIP 39M encoder for face and body | Technical | Face-first detection (HaramBlur) misses veiled, turned-away and small people. Body-only gender accuracy ~81%, so over-hiding is expected |
| 0007 | Builds: **`play`** (Google Play) never ships ad-network lists; **`apk`** (GitHub/F-Droid) does | Policy | Play bans apps that block ads in other apps |
| 0008 | YouTube Restricted Mode default: **Moderate** (Strict for a family profile) | Business | Strict hides many harmless lectures and news, pushing users to turn the filter off |
| 0009 | Shield modes: **Blur**, **Smart Strict (default)**, **Strict everywhere (beta, off by default)** | Business | Smart Strict covers first only at high-risk moments (full-screen ads, Sponsored posts, start of Reels/Shorts). Cover-first needs Android 14+; older phones fall back to Blur, but cover full-screen ads with a short peek (0060) |
| 0010 | Default lists per build: see `blocklists/lists.yaml` | Business | From research: HaGeZi, UT1, curated lists; ~320k domains on Play, ~500k on APK/iOS |
| 0011 | **Cover-first for ads on Play too**, accepting the review risk. Fallback if Play rejects: ads only make the shield scan sooner; cover only when a person is detected | Policy | User's choice. Release APK first so a Play rejection does not block launch |
| 0012 | Gender setting: **Women, Men or All people** (0045), plus a per-app allowlist | Business | Users differ; body-only gender is uncertain |
| 0013 | **No PIN or lock**; on by default after one system prompt; users opt out of lists | Business | The app is for people who install it by choice |
| 0014 | Ways out of a covered ad: a cut-out over the ad's own X (element tree, four-corner X search); corner peek 5 s after the ad opened; edges open after a user-set delay (10/20/30 s, default 30); Android's own Back. A "Close ad" button was built and removed | Technical | Ghadd never acts: Play bans autonomous accessibility actions |
| 0015 | Release plan merged: **Prototype → v1 (full Android incl. Smart Strict) → v2 (browser + iOS)** | Business | Fine-tuned model ships later as a model update |
| 0016 | iOS: **no Apple organization developer account** for now, so no VPN-based tunnel on iOS; use Screen Time + filtered browser | Business | Apple allows VPN apps only from organizations (D-U-N-S needed) |
| 0017 | `minSdk = 30` (Android 11) | Technical | Accessibility screenshots need API 30; keeps one code path |
| 0018 | Filtered browser (v2): Android WebView with native image fetch-and-check in `shouldInterceptRequest` (true fail-closed); option to run HaramBlur's extension in GeckoView; iOS WKWebView + native verdicts; never block YouTube's own ads, never download streams; YouTube works signed out | Technical | Store and YouTube terms; Google blocks sign-in in embedded browsers |

## 3. What exists in this repo now

| Path | State |
| --- | --- |
| `docs/` | Spec index (`README.md`), architecture and contracts, decisions 0001–0052 (index in `decisions/README.md`), competitor research, store and release docs, emulator test reports |
| `blocklists/` | `lists.yaml` (verified URLs), `safesearch.yaml`, curated drafts (`curated/`, marked "needs review") |
| `tools/blocklist-compiler/` | Go compiler: `.ghbl` + manifest + `safesearch.json` + per-file release assets (0020, 0034) |
| `android/core/*` | `model`, `blocklist` (hash, `.ghbl`, matcher), `dns` (packet + DNS codecs, filter engine), `policy` (hide policy, votes, tracker, Smart Strict risk, ad rules, close button and X-shape finder, ad cover controller), `data` (settings, list updates), `detection` (LiteRT YOLO11n person detector, BlazeFace face detector, TinyCLIP 39M gender heads) |
| `android/feature/vpn` | DNS-only VPN, DoH race (Cloudflare first, Quad9 after 80 ms or on error), serve-stale cache, TCP reset / ICMP unreachable for routed resolver IPs, pause, per-app bypass, activity log, restore after kill (0028, 0031–0033, 0038) |
| `android/feature/shield` | Accessibility shield: capture, detection, blur/cover overlays that follow scrolling, Smart Strict, ad cover, self-heal, skip-reason logs, debug reports, metrics (0029, 0035, 0036, 0039, 0046) |
| `android/app` | Compose app, en + ar (0045): four-screen first run with Play disclosures, Home (one status, per-feature pause, "Checking your protection…" until the real state arrives), Settings by feature, block lists, ignored apps, Recent activity, Diagnostics, Reports |
| `ml/` | Model export + eval harness; heavy work runs only in CI (`models.yml`). Ships YOLO11n 384 px int8, BlazeFace and TinyCLIP ViT-39M/16 (face and body heads), pinned in `android/core/detection/models.lock.json` (0025, 0042, 0043). The models release also carries `gender-gpu.tflite`, the same encoder for phone GPUs, with calibrated heads under `gpu` in `models.json` (0056). Since 2026-12-20 the APK does not bundle it: slow phones download it on Wi-Fi only (0057, amended) |
| `.github/workflows/` | `ci.yml`, weekly `blocklists.yml` (rolling `lists-latest` release), `release.yml` (signed APKs + AAB on `v*` tags) |
| `Makefile` | `make test`, `lint`, `build`, `lists`, `ml-venv`, `clean` |

## 4. Next steps, in order

1. **Play closed test (status 2026-12-18)**: the developer account (personal, "AhmedShakshak") is approved. The app `com.ghadd.app` is set up in Play Console: every App content form, store settings, English and Arabic listings with images. Release 1 (1.0.0) on "Closed testing - Alpha" (178 countries) was approved and is live for testers since 2026-12-18 (the Accessibility declaration uses an unlisted demo video). Testers join at https://play.google.com/apps/testing/com.ghadd.app and install from https://play.google.com/store/apps/details?id=com.ghadd.app. Tester list "Ghadd testers" (an account-level email list; adding emails needs no review). Release 2 (1.0.1) was approved and is live for testers since 2026-12-18: ads-only Sponsored covers, report fixes, real app icons, the settings guide (0052) and change items 1–5. Release 3 (1.0.2) was rejected on 2026-12-21 (VPN declared as core functionality, which needs an organization account), then resent the same day with the VPN declared as a device-security (firewall) use, and accepted (Ahmed, 2026-12-22): change items 6–22 (light mode, the graphics-chip model downloaded on Wi-Fi, the floating pause button, blurred covers, Hide people while scrolling, the older-phone ad peek, cover clipping), with new English and Arabic full descriptions and the VPN service declaration filled in. Still open: Ahmed adds 15–20 testers; after 14 days with at least 12 opted in, apply for production access. The signing key and the four GitHub secrets exist; the release workflow can run by hand (no GitHub release) or on tag `v1.0.0`.
2. **Real-phone test, round 2**: Ahmed's first review is done. Check on the phone what is still open: network speed (item 26), the ad close ways out with CapCut ads (item 27), then battery, OEM battery killers and banking apps. Use `docs/testing/real-phone-test-guide.md`. Collect misses and wrong covers with "Report a miss" in the test build (decision 0046); reports leave the phone only when Ahmed shares them.
3. **Ahmed's review items**: curated drafts (`blocklists/curated/*`: per-app lists, marriage allowlist, never-block, ad-sdk hints), the Samsung Arabic labels named in decision 0050 (the rest of the Arabic was reviewed 2026-12-17), the Data safety answer (`docs/store/play-console.md`), unverified `ad_rules.json` entries (`docs/architecture/ad-rules-format.md`).
4. **Release**: tag `v1.0.0` for the GitHub APK release when Ahmed is ready; Play production after the closed test; then F-Droid (`docs/store/fdroid.md`). The privacy policy is hosted at https://ahmedshakshak.github.io/ghadd/privacy/. Change requests from testing collect in `docs/testing/2026-12-18-test-phase-change-requests.md`.
5. **Detection quality**, from reports: misses and brief wrong-gender labels (item 30), small people (item 28, deferred: CPU cost). Rates per threshold are in each models release `report.md` (0042, 0043).
6. **Later (v2)**: filtered browser and iOS (0015, 0016, 0018).

## 5. Known risks

- **Gender accuracy**: the shared TinyCLIP 39M encoder is right on about 95% of body crops, and faces add to that (0043). A reveal needs two agreeing confident votes; one target vote at the user's sensitivity (default 0.60) keeps a person hidden (0042, 0044). Expect over-hiding of the non-target gender, some misses, and brief wrong-gender labels.
- **Time to cover**: Android allows about 3 screenshots per second, so covers follow scrolling by anchors, per-frame refresh and scroll shift between captures (0039). Check it on more phones.
- **Reviews**: findings and fixes are in `docs/testing/2026-12-16-review-*.md`; not verified on a device: VPN takeover rules (0041), boot restore, lock screen behaviour, the DoH race and resolver resets (0028).
- **Play policy**: cover-first for ads, and most of all the ads-only mode, may be read as "interfering with ads". The fallback switch is `AD_COVER_ALLOWED` (decision 0011, amended 2026-12-17). Accessibility use needs a declaration form, a video and an in-app disclosure; never declare `isAccessibilityTool`.
- **Android 17 Advanced Protection Mode** revokes accessibility access for non-accessibility tools; detect and explain.
- **3 fps capture cap**: brief flashes possible while scrolling in Blur mode.
- **Detection accuracy**: body-only gender ~81% on public benchmarks; plan for over-hiding and a "hide all people" option.
- **One VPN at a time**: another VPN stops ours; the shield must keep working without DNS signals.
- **Licenses**: HaGeZi lists GPL-3.0, UT1 CC BY-SA 4.0: download at runtime, show attribution.
- **Fragile UI signals**: ad screen class names and Sponsored labels change; keep them in an over-the-air rules file.
- **Ads with no found close button**: some ad SDKs draw the X in a web view. The four-corner X search, the 5 s corner peek and the edge uncover are the ways out (0014); Ghadd never presses anything.

## 6. Environment notes

- Phone review: Ahmed's Galaxy S942B (Android 17) with the test build; the debug switch "Help improve detection" is on in test builds and off in store builds.
- Emulator for tests: AVD `ghadd-api36` (Android 16, Pixel 7 profile) in `/opt/homebrew/share/android-commandlinetools`. Test reports in `docs/testing/` show how agents drove it (adb, screenshots; avoid `uiautomator dump` while checking the shield).
- Python checks locally: `make ml-venv` (light tools only). PyTorch and model downloads run only in GitHub Actions.
- Model releases: `models-latest` (rolling, debug builds) and immutable `models-YYYYMMDD-<sha7>`; release builds pin one in `android/core/detection/models.lock.json`.
- 2026-12-20: `gender-gpu.tflite` is not in the APK. Slow phones download it on Wi-Fi from the pinned release (decision 0057, amended). A pinned release must keep that asset. Debug test: `-Pghadd.gpuModelUrl=<url>` and `adb shell setprop log.tag.GhaddActAsSlowPhone DEBUG`.
- Local setup (macOS, Homebrew): `brew install openjdk@17 ktlint` and `brew install --cask android-commandlinetools`. Then `sdkmanager "platform-tools" "platforms;android-37.2" "build-tools;37.0.0"`.
- Build: `cd android && JAVA_HOME=$(brew --prefix openjdk@17)/libexec/openjdk.jdk/Contents/Home ./gradlew build`. `local.properties` (git-ignored) holds `sdk.dir`.
- The first Claude cloud session could not reach Google Maven, so it compiled nothing. The Claude GitHub App was not installed, so its push failed.
