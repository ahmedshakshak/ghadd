# Handover: Ghadd: Gaze Guard

Read this first if you are picking up the project (human or AI agent). Then follow `AGENTS.md`.

- **Repo:** https://github.com/ahmedshakshak/ghadd (empty until this scaffold is pushed)
- **Full product spec (with research):** https://claude.ai/artifact/4REeNZKGN11RXMg8UVyBry
- **Status (2026-12-15):** decision records 0001–0019 written. Android build green with empty modules (both flavors, lint, ktlint). No app code yet. Not pushed yet.

## 1. What the app is

A free, open-source (AGPL-3.0) phone filter for people who want to guard their gaze. "Ghadd" comes from *ghadd al-basar*, lowering the gaze (Quran 24:30).

Two layers:

1. **Domain filter:** a DNS-only VPN on the phone. Blocks adult, immodest, gambling and dating sites, malware and filter bypasses, plus apps the user picks. Forces safe search. Blocks ad networks in the APK and iOS builds.
2. **Screen shield (Android):** an Accessibility Service that detects people on screen and blurs or covers them. The user picks women, men or both.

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
| 0006 | Detection: **whole-person detector with a gender label** + crop classifier + IoU tracker; lean toward hiding when unsure; YOLO11n first choice (AGPL ok) | Technical | Face-first detection (HaramBlur) misses veiled, turned-away and small people. Body-only gender accuracy ~81%, so over-hiding is expected |
| 0007 | Builds: **`play`** (Google Play) never ships ad-network lists; **`apk`** (GitHub/F-Droid) does | Policy | Play bans apps that block ads in other apps |
| 0008 | YouTube Restricted Mode default: **Moderate** (Strict for a family profile) | Business | Strict hides many harmless lectures and news, pushing users to turn the filter off |
| 0009 | Shield modes: **Blur**, **Smart Strict (default)**, **Strict everywhere (beta, off by default)** | Business | Smart Strict covers first only at high-risk moments (full-screen ads, Sponsored posts, start of Reels/Shorts). Cover-first needs Android 14+; older phones fall back to Blur |
| 0010 | Default lists per build: see `blocklists/lists.yaml` | Business | From research: HaGeZi, UT1, curated lists; ~320k domains on Play, ~500k on APK/iOS |
| 0011 | **Cover-first for ads on Play too**, accepting the review risk. Fallback if Play rejects: ads only make the shield scan sooner; cover only when a person is detected | Policy | User's choice. Release APK first so a Play rejection does not block launch |
| 0012 | Gender setting: **women, men or both**, plus "hide all people" and a per-app allowlist | Business | Users differ; body-only gender is uncertain |
| 0013 | **No PIN or lock**; on by default after one system prompt; users opt out of lists | Business | The app is for people who install it by choice |
| 0014 | Close button on covered ads: cut a hole over it when found in the element tree; corner X-shape check; uncover edges after a user-set delay (10/20/30 s, default 30) | Technical | Never auto-tap: Play bans autonomous accessibility actions |
| 0015 | Release plan merged: **Prototype → v1 (full Android incl. Smart Strict) → v2 (browser + iOS)** | Business | Fine-tuned model ships later as a model update |
| 0016 | iOS: **no Apple organization developer account** for now, so no VPN-based tunnel on iOS; use Screen Time + filtered browser | Business | Apple allows VPN apps only from organizations (D-U-N-S needed) |
| 0017 | `minSdk = 30` (Android 11) | Technical | Accessibility screenshots need API 30; keeps one code path |
| 0018 | Filtered browser (v2): Android WebView with native image fetch-and-check in `shouldInterceptRequest` (true fail-closed); option to run HaramBlur's extension in GeckoView; iOS WKWebView + native verdicts; never block YouTube's own ads, never download streams; YouTube works signed out | Technical | Store and YouTube terms; Google blocks sign-in in embedded browsers |

## 3. What exists in this repo now

| Path | State |
| --- | --- |
| `AGENTS.md`, `CLAUDE.md` | Agent rules: read docs first, record decisions, test everything, contracts |
| `LICENSE` | AGPL-3.0 text |
| `docs/architecture/overview.md` | Module map and data flows |
| `docs/architecture/blocklist-format.md` | Binary `.ghbl` format + manifest contract |
| `docs/architecture/blocklist-test-vectors.json` | FNV-1a test vectors for Go and Kotlin tests |
| `docs/README.md` | Index of all docs |
| `docs/decisions/` | Template, records 0001–0019, index table in `README.md` |
| `blocklists/lists.yaml` | List sources, licenses, per-build defaults (URLs not yet verified) |
| `blocklists/safesearch.yaml` | Safe-search rewrite rules (Google, YouTube Moderate, Bing, DuckDuckGo) |
| `android/` | Gradle skeleton, builds green (decision 0019): Gradle 9.9.4, AGP 9.5.3 with built-in Kotlin, Kotlin 2.5.0, `compileSdk` 37.2, `targetSdk` 36. **No Kotlin sources yet** |

Not created yet: `blocklists/curated/*` (marriage-apps allowlist, per-app lists), `tools/blocklist-compiler/`, `ml/`, `.github/workflows/`, `Makefile`.

## 4. Next steps, in order

1. **Push this scaffold** to `ahmedshakshak/ghadd`.
2. ~~Write decision records 0001–0018 and the doc indexes.~~ Done.
3. ~~Make the Android build green.~~ Done. Open item: move `core:detection` from `tensorflow-lite` to LiteRT, with a decision record (see 0019).
4. **Automation**: root `Makefile` (`make test`, `make lint`, `make build`, `make lists`) and GitHub Actions: Android (lint, unit tests, `assemblePlayDebug`, `assembleApkDebug`), Go (vet, test), Python (ruff, pytest), scheduled blocklist build publishing `.ghbl` files as a release.
5. **Blocklist compiler (Go)** in `tools/blocklist-compiler`: read `lists.yaml`, download, parse `domains`/`hosts`/`adblock` formats, normalize, hash, write `.ghbl` + `manifest.json` per build. Tests against `blocklist-test-vectors.json` and fixture files. Verify every URL in `lists.yaml`.
6. **`core:model`, `core:blocklist`, `core:dns`, `core:policy`** (pure Kotlin, JUnit 5): hash + matcher passing the same test vectors; DNS/IP/UDP codecs; `FilterEngine`; safe-search rules; `HidePolicy`, `RiskEvaluator`, `AdRules`, IoU `Tracker`.
7. **`feature:vpn`**: DNS-only `VpnService` (route only the virtual DNS IPs plus known DoH resolver IPs), DoH upstream via OkHttp with `protect()`ed sockets, `DnsEventBus`, foreground service, always-on support, IPv6, Private DNS detection.
8. **`ml/`**: export YOLO11n (person) and a gender crop classifier (MobileCLIP-S0 linear head, or zero-shot to start) to TFLite int8; evaluation harness reporting recall per subgroup (veiled, back view, small, partial).
9. **`core:detection` + `feature:shield`**: Accessibility Service, capture scheduler, TFLite detector, tracker, accessibility overlay (blur/cover, pass-through touches), Blur mode first.
10. **`app`**: Compose onboarding with disclosure screens (required by Play for VPN and Accessibility), settings (gender, shield mode, lists, per-app allowlist, close-button delay).
11. **Prototype test on a real phone**: collect missed and wrongly hidden cases as the evaluation set.
12. Then v1 items: Smart Strict, `ad_rules.json`, close-button reveal, Strict everywhere beta, Play declarations, APK release first.

## 5. Known risks

- **Play policy**: cover-first for ads may be read as "interfering with ads" (fallback in decision 0011). Accessibility use needs a declaration form, a video and an in-app disclosure; never declare `isAccessibilityTool`.
- **Android 17 Advanced Protection Mode** revokes accessibility access for non-accessibility tools; detect and explain.
- **3 fps capture cap**: brief flashes possible while scrolling in Blur mode.
- **Detection accuracy**: body-only gender ~81% on public benchmarks; plan for over-hiding and a "hide all people" option.
- **One VPN at a time**: another VPN stops ours; the shield must keep working without DNS signals.
- **Licenses**: HaGeZi lists GPL-3.0, UT1 CC BY-SA 4.0: download at runtime, show attribution.
- **Fragile UI signals**: ad screen class names and Sponsored labels change; keep them in an over-the-air rules file.

## 6. Environment notes

- Local setup (macOS, Homebrew): `brew install openjdk@17 ktlint` and `brew install --cask android-commandlinetools`. Then `sdkmanager "platform-tools" "platforms;android-37.2" "build-tools;37.0.0"`.
- Build: `cd android && JAVA_HOME=$(brew --prefix openjdk@17)/libexec/openjdk.jdk/Contents/Home ./gradlew build`. `local.properties` (git-ignored) holds `sdk.dir`.
- The first Claude cloud session could not reach Google Maven, so it compiled nothing. The Claude GitHub App was not installed, so its push failed.
