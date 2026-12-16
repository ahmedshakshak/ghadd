# 0037. Release channels, signing and store submission

- **Status:** Accepted (secret scope and Play libraries amended by 0040)
- **Date:** 2026-12-16
- **Type:** Policy
- **Affects:** `.github/workflows/release.yml`, `android/app/build.gradle.kts` (signing), `docs/store/**`, `fastlane/**`

## Context

Decisions 0007, 0011, 0015 and 0030 set the channels and the order: APK first, then Play. Nothing yet said how releases are built, signed and described for each store. Releases must need no secret in the repo, and a missing secret must never produce a half-signed release.

## Decision

- **Order:** GitHub APK, then F-Droid (optional), then Google Play.
- **GitHub release:** a tag `v*` runs `.github/workflows/release.yml`. It builds `assembleApkRelease` (three ABIs and a universal APK, decision 0030) and `bundlePlayRelease`. It publishes the APKs and `SHA256SUMS.txt` to a GitHub release. The AAB is a workflow artifact only: Ahmed uploads it to Play by hand.
- **Tag check:** the tag must equal `v` plus `versionName`, or the workflow fails.
- **Signing:** four secrets: `GHADD_KEYSTORE_BASE64`, `GHADD_KEYSTORE_PASSWORD`, `GHADD_KEY_ALIAS`, `GHADD_KEY_PASSWORD`. The workflow decodes the keystore to a runner temp file and sets `GHADD_KEYSTORE_FILE`. Gradle reads these environment variables in a `signingConfigs` block that exists only when the keystore file exists. Without secrets, the build runs, warns, and publishes nothing, because an unsigned APK cannot be installed.
- **Keys:** one keystore signs the GitHub APKs and the AAB. For v1 it is also the Play upload key. Play App Signing holds the Play app signing key. F-Droid signs its own build. So the three channels have three signatures and cannot update each other. A separate upload key is possible and described in `docs/store/signing.md`.
- **Play submission text** lives in `docs/store/play-console.md`. It supersedes section 6 (Data safety) of `play-disclosures.md`.
- **Data safety:** declare the DNS lookups as web browsing history, sent to a service provider (Cloudflare or Quad9), processed ephemerally, optional. The shorter "no data collected" answer is documented as the alternative. A form that is stricter than needed carries no removal risk. A form that hides a data flow does.
- **F-Droid:** Fastlane metadata in `fastlane/metadata/android/{en-US,ar}`, a build recipe draft in `docs/store/fdroid.md`, flavor `apk`.
- **No secret, key or account is created by an agent.** Ahmed makes them (`docs/store/signing.md`).

## Consequences

- A release is one tag push once the secrets exist.
- A missing or wrong secret fails safe: no published release.
- Users cannot update between GitHub, Play and F-Droid builds. The README must say so.
- The merged `play` manifest carries a `dataSync` foreground-service permission and a disabled service from the LiteRT asset-pack library. Remove them in the app manifest before the first Play upload, or declare them (`play-console.md`, section 4).
- F-Droid inclusion is not certain. Open questions: how the model files enter an offline build, the Play asset-pack classes inside LiteRT, prebuilt native libraries, the weights license of the gender classifier, and whether F-Droid asks for `NonFreeNet` because of the hard-coded DoH resolvers and GitHub (`fdroid.md`, sections 3 and 5).
- The privacy policy needs a public URL before Play or the in-app link can ship (`release-checklist.md`, section C).

## Alternatives considered

- **Sign in Gradle with `keystore.properties`:** puts a secrets file on disk in every dev setup. Environment variables are simpler and CI-friendly.
- **Publish unsigned APKs when secrets are missing:** users could not install them, and the name would suggest a real release.
- **Upload the AAB to Play from CI:** needs a Play service-account key, a new secret. Not worth it for a few releases a year.
- **Separate upload key from day one:** better key hygiene, but a second secret set and a local AAB build. Kept as an option.
- **Play-only launch:** a rejection of cover-first would block launch (decision 0011).
