# 0040. Security review fixes: disclosures, Google libraries, notices, CI secrets, pinned models

- **Status:** Accepted
- **Date:** 2026-12-16
- **Type:** Policy
- **Affects:** `app` (Home, Keep running, About, licenses screen, shield-stopped notice, `build.gradle.kts`), `core:detection` (`build.gradle.kts`, `models.lock.json`), `.github/workflows/release.yml`, `.github/workflows/blocklists.yml`, `docs/store/fdroid.md`, `docs/store/play-console.md`. Amends 0026, 0029 and 0037.

## Context

The security review of 2026-12-16 (`docs/testing/2026-12-16-review-security.md`) found that Home could open the system VPN prompt and the accessibility settings with no disclosure (finding 1). It also found proprietary Google libraries inside LiteRT (3), no model notice in the app (4), signing secrets visible to every release step (5), a write token next to third-party list content (8) and unpinned release models (9). Findings 2, 6, 7 and 10 (DNS, VPN and list code) are out of scope here.

## Decision

### 1. Disclosures before every system step (amends 0026)

- One `DisclosureGate` guards each system step: the VPN prompt (`VpnService.prepare`) and Android's accessibility settings. Without the stored flag (`vpnDisclosureAccepted`, `shieldDisclosureAccepted`), a request shows the onboarding disclosure on its own screen. Only **Agree** stores the flag and opens the system step. **Not now** and Back open nothing.
- Gated entry points: Home's Start, Home's "Accessibility settings", and the same button on Keep running. Onboarding and the gate show the same disclosure text (`DisclosureBody`).
- The shield-stopped notification opens accessibility settings only after the shield disclosure. Before it, the tap opens Keep running, which shows the disclosure first.

### 2. No Google Play libraries in any build (section 3 of the review)

- LiteRT 2.4.2 pulls `ai-delivery`, `asset-delivery`, `core-common` (Play Core), `play-services-basement` and `play-services-tasks`. Only its `AiPackModelProvider` uses them. Ghadd never calls it: models ship as plain assets.
- `core:detection` excludes the groups `com.google.android.gms` and `com.google.android.play` from `litert` and `litert-gpu`. The merged manifests lose `com.google.android.gms.version`, `PlayCoreDialogWrapperActivity` and the asset-pack services. The app manifest still removes `FOREGROUND_SERVICE_DATA_SYNC`, which LiteRT's own manifest lists.
- R8 needs no `-dontwarn`: release builds strip `AiPackModelProvider` and the release dex has no `com.google.android.gms` or `com.google.android.play` reference.
- No trade-off was needed. On the emulator (Android 16, arm64) the models load (`models ready (BUNDLED)`), the GPU path still compiles and runs the detector (295 ms, so the CPU wins as before, 0039), and the shield still covers a portrait in Chrome. F-Droid: `NonFreeDep` stays "No".

### 3. Model notice and library notices on About (amends 0029)

- `fetchModels` also downloads `NOTICE.txt` into `models/`.
- `core:detection` copies LiteRT's `LICENSE` and `THIRD_PARTY_NOTICE.txt` out of its AAR into generated assets. The APK carries LiteRT's native code (Abseil, XNNPACK, FlatBuffers and more), so it carries these notices too. The LiteRT notices are 2 MB of text, about 360 KB compressed in the APK.
- The app ships the Apache-2.0 text (`assets/licenses/Apache-2.0.txt`).
- The app build writes `licenses/libraries.tsv` from each variant's runtime classpath: every external module with its license. A table in `app/build.gradle.kts` maps dependency groups to licenses. A new group fails the build until someone checks its license and adds it (AGENTS.md, section 7). Today every group is Apache-2.0.
- About shows the model credits: YOLO11n (AGPL-3.0), TinyCLIP ViT-8M/16 (MIT; ViT-39M/16 since decision 0043), Open Images V7 and COCO 2017 (CC BY). A new "Open-source licenses" screen lists the libraries and shows each full text.
- No license plugin: Google's `oss-licenses-plugin` needs a Play Services library, and AboutLibraries would add a plugin and a UI library for one list.

### 4. Signing secrets only where they sign (amends 0037)

- The four signing secrets are step env on "Prepare signing" and the Gradle build only. `setup-java`, `setup-android`, `setup-gradle` and the artifact actions never see them.
- The Gradle build runs with `--no-daemon`, so no process keeps the passwords after the step. The keystore file is removed right after the build.
- Actions stay pinned by major tag, not by commit SHA. SHA pins are stronger against a hijacked tag, but need a bot to stay current. Revisit if Dependabot or Renovate is added.
- Found while testing: with `assembleApkRelease` and `bundlePlayRelease` in one Gradle run, ABI splits (0030) are on for the bundle and it fails. The workflow now runs them one after the other.

### 5. Blocklists workflow split

- Workflow default `contents: read`. The `compile` job checks out with `persist-credentials: false` and runs `make lists`, which fetches third-party lists. It uploads `dist/release` as an artifact.
- The `publish` job has `contents: write`, no checkout and no third-party content. It downloads the artifact and runs `gh release` with `GH_REPO`.

### 6. Pinned models for release builds (amends 0029)

- `android/core/detection/models.lock.json` names a dated release (`models-YYYYMMDD`) and the sha256 of `models.json`, `detector.tflite`, `gender.tflite` and `NOTICE.txt`. It first pinned `models-20261216`. Dated tags are now `models-YYYYMMDD-<sha7>` and never change; the lock pins `models-20261216-7337392` (384 px int8 detector, full MIT notice).
- Release variants use `fetchPinnedModels`: they download exactly that tag and check every file against the lock. A wrong hash or a failed download fails the build.
- `-Pghadd.modelsDir=<path>` takes the files from a local folder instead, with the same checks. That is the path for an offline build such as F-Droid's (`fdroid.md`, section 3).
- `-Pghadd.fetchModels=false` (or Gradle offline mode) still skips the fetch. A release build then bundles no model file the lock does not vouch for, and warns.
- Debug variants keep `fetchModels` from `models-latest`, so developers test new models without a lock change.
- To ship new models: wait for the models workflow, then update the tag and the four hashes in the lock in one commit. Dated releases can be re-uploaded on the same day, so the hashes, not the tag, are the pin.

## Consequences

- A user who skipped a disclosure sees it again before any system step. Users who agreed see no extra screen.
- F-Droid's scanner should find no Play library. Debug builds (no R8) still hold dangling type names inside `AiPackModelProvider`, with no class behind them.
- A dependency in a new group needs one line in `licenseByGroup`. That is the point.
- Each release ties the APK to one model set in git. A model update is a reviewed commit.
- The APK grows by about 0.4 MB for the notices.
- The models NOTICE.txt shortens the MIT disclaimer to its first sentence. `ml/` should print the full MIT text in the next models release.

## Alternatives considered

- **Keep the Play libraries and add an AGPL section 7 exception plus `NonFreeDep`:** not needed, since excluding them works.
- **Only the CPU interpreter, without `litert-gpu`:** not needed; the GPU path works without Play.
- **Hide Start until the disclosure is agreed:** the user would not know how to turn the filter on. A gate keeps one button.
- **Curated, hand-written library list:** goes stale silently when a dependency changes. The generated list cannot.
- **Bundle the model files in git:** about 12 MB per model update in history. The lock gives the same pin for a few lines.
