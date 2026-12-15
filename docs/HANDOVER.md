# Handover: Ghadd: Gaze Guard

Read this first if you are picking up the project (human or AI agent). Then follow `AGENTS.md`.

- **Repo:** https://github.com/ahmedshakshak/ghadd (empty until this scaffold is pushed)
- **Full product spec (with research):** https://claude.ai/artifact/4REeNZKGN11RXMg8UVyBry
- **Status (2026-12-16):** prototype built and tested on an Android 16 emulator (domain filter, shield wiring, pause). v1 features built. Detection models are being exported in CI (`ml-export` branch). Not yet tried on a real phone. CI green on `main`.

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
| `docs/` | Spec index (`README.md`), architecture and contracts, decisions 0001–0037 (index in `decisions/README.md`), competitor research, store and release docs, emulator test reports |
| `blocklists/` | `lists.yaml` (verified URLs), `safesearch.yaml`, curated drafts (`curated/`, marked "needs review") |
| `tools/blocklist-compiler/` | Go compiler: `.ghbl` + manifest + `safesearch.json` + per-file release assets (0020, 0034) |
| `android/core/*` | `model`, `blocklist` (hash, `.ghbl`, matcher), `dns` (packet + DNS codecs, filter engine), `policy` (hide policy, tracker, Smart Strict risk, ad rules, close button, cover controller), `data` (settings, list updates), `detection` (LiteRT detector + classifier) |
| `android/feature/vpn` | DNS-only VPN, DoH upstream, cache, pause, per-app bypass, activity log (0028, 0031–0033) |
| `android/feature/shield` | Accessibility shield: capture, detection, blur/cover overlays, Smart Strict, ad cover, metrics, watchdog (0029, 0035, 0036) |
| `android/app` | Compose app, en + ar: onboarding with Play disclosures, Home, Settings, Lists, Recent activity, Diagnostics |
| `ml/` | On branch `ml-export` until merged: export scripts, eval harness, `models.yml` workflow (0025, `docs/architecture/model-format.md`) |
| `.github/workflows/` | `ci.yml`, weekly `blocklists.yml` (rolling `lists-latest` release), `release.yml` (signed APKs + AAB on `v*` tags) |
| `Makefile` | `make test`, `lint`, `build`, `lists` |

## 4. Next steps, in order

1. **Models**: merge `ml-export`, publish `models-latest`, rebuild (the build fetches models), then test the shield on the emulator and a real phone.
2. **Real-phone test** (handover step 11): collect missed and wrongly hidden cases as the evaluation set; measure time to cover against the budgets in 0035.
3. **Ahmed's review items**: curated draft lists (`blocklists/curated/*`), Arabic wording, the Data safety answer (`docs/store/play-console.md`), unverified `ad_rules.json` entries (`docs/architecture/ad-rules-format.md`).
4. **Release**: create the signing key and GitHub secrets (`docs/store/signing.md`), bump `versionName`, tag `v1.0.0`, release the APK first, then submit to Play (`docs/store/release-checklist.md`).
5. **Later (v2)**: filtered browser and iOS (0015, 0016, 0018).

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
