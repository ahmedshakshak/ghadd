# Play pre-check: `play` release, 2026-12-17

Build: `./gradlew :app:bundlePlayRelease :app:assemblePlayRelease` from `android/`. A store build: no `-Pghadd.testBuild=true`.
Source: branch commit before this file. Decisions: 0007, 0027, 0040. Checklist: `release-checklist.md`, part A.

Result: all checks pass. Two notes need your eye (section "Notes").

## 1. Part A checks

| # | Check | Result | Evidence |
| --- | --- | --- | --- |
| 1 | No `dataSync` service, no `FOREGROUND_SERVICE_DATA_SYNC` | Pass | Merged manifest and `aapt2 dump badging` list only `FOREGROUND_SERVICE` and `FOREGROUND_SERVICE_SYSTEM_EXEMPTED`. |
| 2 | No `AD_ID`, no `QUERY_ALL_PACKAGES` | Pass | Neither name is in the merged manifest as a permission. One comment says the app does not use `QUERY_ALL_PACKAGES`. |
| 3 | VPN service type `systemExempted` | Pass | `foregroundServiceType="systemExempted"` in the manifest. On the emulator, `dumpsys` shows `types=0x00000400` for `GhaddVpnService`. |
| 4 | `targetSdk` 36 | Pass | `targetSdkVersion="36"` in the manifest and in `aapt2` output. |
| 5 | No `isAccessibilityTool` | Pass | `accessibility_service_config.xml` has only a comment saying not to declare it. No other match in the repo. |
| 6 | No ad, analytics or crash SDK on the runtime classpath | Pass | `playReleaseRuntimeClasspath` holds AndroidX, Kotlin, kotlinx-serialization, OkHttp and Okio, LiteRT (`litert`, `litert-api`, `litert-gpu`), Guava and annotation jars. No Google Mobile Ads, Firebase, Play services, Crashlytics, Sentry or similar. |
| 7 | No ad-network block list in the play build | Pass | See section 2. |
| 8 | Disclosure strings match `play-disclosures.md` sections 1 to 3 | Pass | A script checked 64 string values (English and Arabic, keys `disc_*`, `onb_shield_*`, `onb_*_agree`). Every value is in the doc. Every doc bullet is in the strings. 25 of 25 `disc_*` keys exist in Arabic. |
| 9 | `versionName` 1.0.0, `versionCode` set, changelogs exist | Pass | `aapt2`: `versionCode='1' versionName='1.0.0'`. `fastlane/metadata/android/en-US/changelogs/1.txt` and `ar/changelogs/1.txt` exist. |
| 10 | Sizes | Info | See section 3. |

## 2. Block lists in the play build

The app bundles no big lists. It downloads them at run time from the `lists-latest` release.

| Source | What it holds | Ad-network list? |
| --- | --- | --- |
| APK assets `builtin-lists/` | Seven per-app lists: Facebook, Instagram, music, Reddit, Snapchat, TikTok, X. | No. All kind `block`, category `apps`, default off. |
| APK assets `ad_rules.json` | Ad screen class names and Sponsored labels for the shield. | No. It is not a DNS list. |
| `lists-latest` `play-manifest.json` (what the play app downloads) | 20 lists. | No. |

In `play-manifest.json`, exactly one list has category `ads`: `ad-sdk-hints`, kind `observe`, 51 names, on by default for `play` only. The four ad block lists (`hagezi-multi-normal`, `hagezi-multi-light`, `hagezi-pro` and similar) are not in the play manifest.
The remote check ran on the live release. The source check is `blocklists/lists.yaml`: `ad-sdk-hints` is `allowedIn: [play]`, and the ad block lists are `[apk, ios]`.

## 3. Sizes

| File | Size |
| --- | --- |
| `app-play-release.aab` | 56,437,109 B (53.8 MiB) |
| `app-play-release-unsigned.apk` (universal) | 77,430,112 B (73.8 MiB) |
| arm64-v8a APK (estimate) | about 58.3 MB (55.6 MiB) |

The `play` flavor builds one universal APK, not per-ABI splits (decision 0030 splits only `apk`). The arm64 figure is the universal APK minus the compressed `armeabi-v7a`, `x86_64` and `x86` libraries. It is an estimate. `bundletool` is not installed here. Play's real arm64 download will be close to the AAB size.

## 4. Emulator test (Android 16, `emulator-5554`)

Signed the unsigned release APK with the debug key (zipalign, then apksigner). Uninstalled `com.ghadd.app`, installed it, and ran first-run onboarding in English with "All people".

| Test | Result | Evidence |
| --- | --- | --- |
| Site filter on | Pass | Onboarding step 2, Agree, system VPN dialog, OK. Home shows "Site filter: On". The VPN service runs as foreground, `types=0x00000400`. |
| Ad-serving names are not blocked | Pass | `pubads.g.doubleclick.net`, `securepubads.g.doubleclick.net`, `tpc.googlesyndication.com` and `ads.mopub.com` resolved to real IPs. Recent activity lists each as "Allowed", list "Ad warnings for the shield (ad SDK domains)". `googleads.g.doubleclick.net` also resolved. Its first lookup was not in the log, because Android's own DNS cache answered it. |
| Ad list is observe only | Pass | Settings, Block lists and apps: "Ad warnings for the shield. Blocks nothing." There is no ad block list or switch. |
| Adult names are blocked | Pass | `pornhub.com` and `xvideos.com` resolve to 127.0.0.1. Recent activity shows "Blocked", list "Adult sites (HaGeZi NSFW)". |
| Shield on | Pass | Turned on with `adb shell settings put secure enabled_accessibility_services ...`. Home shows "Screen shield: On, hiding all people". |
| Models load | Pass | Logcat: `GhaddShield: models ready (BUNDLED): detector cpu, classifier cpu, face detector cpu, face head on the shared encoder`. Gender model GPU compile fails and falls back to CPU. That is expected on the emulator. |
| "Help improve detection" off | Pass | The switch is off in Settings on a fresh store install. |
| FATAL or ANR in logcat | Pass | About 12,300 lines over the whole session (two cold starts of the app). No `FATAL EXCEPTION`, `ANR in`, `am_anr` or `am_crash`. |

Arabic: `pm clear`, then locale `ar`, onboarding again. RTL layout and joined letters are right on every screen shot. The VPN consent persisted, so the system dialog did not show a second time.

## 5. Store images

Taken on the emulator at `wm size 1080x1920` (ratio 1.78). Demo mode: clock 12:00, full battery, Wi-Fi, no notifications. No people on any image.

| File | Spec | Note |
| --- | --- | --- |
| `en-US/images/phoneScreenshots/1..8.png`, `ar/images/phoneScreenshots/1..8.png` | 1080x1920, 24-bit PNG | Order: Home, welcome, block lists, shield settings, advanced shield, pause sheet, VPN disclosure, accessibility disclosure. |
| `*/images/icon.png` | 512x512, 32-bit PNG, 11 KB | The launcher icon: foreground vector on `#0F5C57`, cropped to the visible 72 of 108 units. Full square. Play adds the mask. |
| `*/images/featureGraphic.png` | 1024x500, 24-bit PNG, no alpha | Icon and title on `#0F6B64` (theme primary). English "Ghadd: Gaze Guard". Arabic, right to left: "غضّ" large, with "عونك على غضّ البصر" below it (decision 0050). |

## Notes

1. Home shows "Last app the shield saw: Settings". In Arabic, the word "Settings" stays in Latin letters, because it is the system app's name. The shield only ran over Android Settings during the shoot. It shows no person. Retake Home on a phone if you want it cleaner.
2. Advanced shield settings (shot 5) shows "Cover full-screen ads". This is decision 0011 cover-first, not ad blocking. It is the review risk in `play-console.md`, section 8. The listing text must not say "blocks ads". The Home and welcome text say "No ads", which means the app shows none.
3. `app-snapchat.txt` holds `snapads.com`. It is a per-app block list, off by default, category `apps`. It is not an ad-network list. Check the reading if a reviewer asks.
4. The Settings row "About" says "Version, privacy, licenses, tests". The About screen has no tests section (`AboutScreen.kt`). The word "tests" is stale wording in `settings_about_desc`. It is not in any screenshot.
5. The test used the debug key. The real upload key is yours (`signing.md`).
