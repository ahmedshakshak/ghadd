# F-Droid: draft build recipe and notes

Status: draft. Nothing is submitted. Decision: `docs/decisions/0037-release-channels-and-signing.md` (channel rules: 0007, 0030).

F-Droid builds the app from source and signs it with its own key. So the F-Droid app is a separate update line from the GitHub APK and from Play. Users cannot switch between them without reinstalling. The README should say so.

## 1. Metadata in this repo

F-Droid reads Fastlane files from `fastlane/metadata/android/<locale>/`:

| File | Notes |
| --- | --- |
| `title.txt` | App name (limit 50) |
| `short_description.txt` | Limit 80 characters |
| `full_description.txt` | Limit 4000. F-Droid allows a few HTML tags (`<b>`, `<i>`, `<br>`). |
| `changelogs/<versionCode>.txt` | Limit 500 bytes. `1.txt` is for `versionCode = 1`. Add one file per release. |

Locales: `en-US` and `ar`. Not yet present, because the app has no pictures of people and the screenshots are not made: `images/icon.png`, `images/featureGraphic.png`, `images/phoneScreenshots/`. Add them after the UI is final. No image may show a person.

The F-Droid text includes the ad-network blocking line, because the `apk` flavor has it (decision 0007). The Play text does not.

## 2. Build recipe (draft)

Goes into a merge request to `fdroiddata` as `metadata/com.ghadd.app.yml`. Replace the placeholders when you tag the first release.

```yaml
Categories:
  - Security
  - System
License: AGPL-3.0-only
AuthorName: Ahmed Shakshak
WebSite: https://github.com/ahmedshakshak/ghadd
SourceCode: https://github.com/ahmedshakshak/ghadd
IssueTracker: https://github.com/ahmedshakshak/ghadd/issues

AutoName: Ghadd: Gaze Guard

RepoType: git
Repo: https://github.com/ahmedshakshak/ghadd.git

Builds:
  - versionName: 1.0.0
    versionCode: 1
    commit: v1.0.0
    subdir: android/app
    sudo:
      - apt-get update
      - apt-get install -y openjdk-17-jdk-headless
      - update-alternatives --auto java
    gradle:
      - apk
    prebuild: <see section 3: models>
    ndk: <only if a dependency needs it>

AutoUpdateMode: Version
UpdateCheckMode: Tags
CurrentVersion: 1.0.0
CurrentVersionCode: 1
```

Notes on the recipe:

- `gradle: [apk]` builds the `apk` flavor. The `play` flavor is never built for F-Droid.
- Decision 0030: the `apk` release makes four APKs (three ABIs plus a universal one). F-Droid should publish one APK per ABI or the universal one. Check what its current practice is for apps with native libraries. If it wants one APK per ABI, F-Droid gives each build its own `versionCode` offset itself. Do not change the app's `versionCode` for that.
- The build needs Android compileSdk 37.2 and build-tools 37.0.0. Confirm F-Droid's build server has them. The server's SDK is limited. If it does not, the first merge request has to wait or `compileSdk` has to drop. That is a decision for later.
- The toolchain is Gradle 9.9.4, AGP 9.5.3, Kotlin 2.5.0, JDK 17 (decision 0019).
- `AutoUpdateMode: Version` with `UpdateCheckMode: Tags` follows the `v*` tags that the release workflow also uses. The tag must match `versionName`. The release workflow enforces that.
- The version name must match: tag `v1.0.0` goes with `versionName = "1.0.0"`.
- Check the F-Droid category names at submission time.

## 3. Reproducible build notes

F-Droid signs its own build. A reproducible build also lets F-Droid publish the project's own signature on the same APK, so users can pick either source. That is a later goal.

What helps:

- Pinned versions: the Gradle wrapper and `gradle/libs.versions.toml`.
- No timestamps in the app. Check `BuildConfig` fields stay constant.
- AGP builds APKs reproducibly when the inputs are equal and the `apksigner` output is the same.

What can break it, to check on the first run:

- **Model files: pinned (decision 0040).** Release builds bundle exactly the models release named in `android/core/detection/models.lock.json` (today `models-20261216-5e4369f`), and check `models.json`, `detector.tflite`, `gender.tflite`, `face_detector.tflite` and `NOTICE.txt` against the sha256 values in that file. A wrong hash fails the build. F-Droid's build server blocks network access during the build, and the models are binary files that F-Droid cannot audit from source. Plan for the recipe:
  1. In `prebuild`, download the five files from `https://github.com/ahmedshakshak/ghadd/releases/download/<tag>/` into a folder in the source tree, for example `models-pinned/`. Pin each download by the hash from `models.lock.json`; F-Droid expects every `prebuild` download to be pinned. Check its current rules.
  2. Build with `-Pghadd.fetchModels=false -Pghadd.modelsDir=../models-pinned` (relative to `android/`). The build copies the files from that folder and checks them against the lock again.
  3. If F-Droid refuses binary model files at all: building them from `ml/` is not realistic for v1. Then the F-Droid build would ship without the shield's models, which makes the shield useless. Ask the maintainers first.
- **Google Play libraries: excluded.** LiteRT 2.4.2 depends on Play AI-pack delivery (`ai-delivery`, `asset-delivery`, `core-common`) and `play-services-basement` and `play-services-tasks`, all proprietary. Only LiteRT's `AiPackModelProvider` uses them, and Ghadd never calls it: models ship as plain assets. `core:detection` excludes the `com.google.android.gms` and `com.google.android.play` groups from both LiteRT dependencies (decision 0040). The merged manifests no longer hold `com.google.android.gms.version`, `PlayCoreDialogWrapperActivity` or the asset-pack services, and the release APK's dex has no `com.google.android.gms` or `com.google.android.play` reference. Tested on the emulator on 2026-12-16: models load (`models ready (BUNDLED)`), the GPU path still compiles, and the shield still covers a portrait in Chrome. Still check the F-Droid scanner output on the first merge request: debug builds (no R8) keep dangling type names in `AiPackModelProvider`, with no class behind them.
- **Native libraries.** `libLiteRt.so` and related `.so` files come from Maven as prebuilt binaries. F-Droid wants binaries built from source or from a trusted source. Expect a question about it. LiteRT's source is public, but F-Droid may ask for a source build.
- **Dependency verification.** Keep exact versions. Do not use dynamic versions.

## 4. Inclusion policy check

Checked on 2026-12-16 against https://f-droid.org/docs/Inclusion_Policy/. The page says:

- All apps must be FLOSS. Ghadd is AGPL-3.0: fine.
- Apps must not download extra executable files without opt-in consent. At run time Ghadd downloads block lists only, which are data, not code. The model files are bundled into the APK at build time (decision 0029); the app has no run-time model download yet. The app downloads no code. State this in the merge request.
- No proprietary tracking, analytics or ad libraries. Ghadd has none.
- Proprietary binaries are limited. See the native libraries note above.
- The policy page does not mention VPN apps, accessibility services, or GPL data. Other filter apps with a DNS-only VPN (for example personalDNSfilter) are on F-Droid. That is a precedent, not a rule.
- Apps should be "suitable for all users". Ghadd's lists are about adult sites, but the app contains no adult content.

Rules can change. Re-read the page before you open the merge request.

## 5. Anti-features: what to declare, truthfully

F-Droid lists anti-features in the app metadata. Current names: Ads, Tracking, NonFreeNet, NonFreeAssets, NonFreeDep, NonFreeAdd, UpstreamNonFree, NoSourceSince, KnownVuln, DisabledAlgorithm, TetheredNet (checked against https://f-droid.org/docs/Anti-Features/ on 2026-12-16; the page's own names may differ in small ways).

| Anti-feature | Verdict | Reason |
| --- | --- | --- |
| Ads | No | The app shows no ads. It blocks ad networks in the `apk` flavor. That is not an anti-feature. |
| Tracking | No | No analytics. The app sends no identifiers. |
| NonFreeNet | Not claimed, but think | It means the app promotes or relies on a proprietary online service. Ghadd uses GitHub (block lists, updates) and Cloudflare and Quad9 public DNS (DoH). GitHub is a proprietary host of free data. The lists are free data under GPL-3.0 and CC BY-SA 4.0. Cloudflare DNS is a proprietary service. The app works without it only if the user's network DNS is used instead, which the app does not offer yet. Be ready for F-Droid to ask for `NonFreeNet`. If the maintainers ask, accept it. Adding a "custom DoH resolver" setting would make the case for dropping it stronger. That is an app change and a new decision. |
| TetheredNet | Think | It means the app depends on one network service instance that is hard to replace. The DoH resolvers are hard-coded (decision 0028). Same remedy as above. |
| NonFreeAssets | No | Icon and strings are original and AGPL. Model files: YOLO11n is AGPL-3.0; the gender classifier is TinyCLIP ViT-39M/16 (MIT, one shared image encoder) with a head trained on Open Images V7 (CC BY 4.0 labels, CC BY 2.0 images), decisions 0025 and 0043. The app shows these credits and `NOTICE.txt` (decision 0040). |
| NonFreeDep | No | No Google Play Services or Play Core library is in the build. LiteRT's optional Play delivery libraries are excluded (decision 0040, section 3). |
| UpstreamNonFree | No | Upstream is this repo. |
| NoSourceSince | No | |
| KnownVuln | No | Re-check dependencies at release. |

Before submitting: write the model license facts into decision 0037's follow-up list, or in a new decision, once `ml/` names the final weights.

## 6. After inclusion

- Releases: push a `v*` tag. F-Droid detects it in a day or more and builds it. It can take days.
- Keep `fastlane/metadata/android/*/changelogs/<versionCode>.txt` up to date: one per release.
- Keep `versionCode` strictly rising.
- F-Droid users get the `apk` flavor: ad lists on by default for that build (decision 0010), `AD_LISTS_ALLOWED = true`.
