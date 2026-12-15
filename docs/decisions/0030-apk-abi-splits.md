# 0030. One APK per ABI for the `apk` release

- **Status:** Accepted
- **Date:** 2026-12-16
- **Type:** Technical
- **Affects:** `android/app/build.gradle.kts`, GitHub Releases, F-Droid metadata

## Context

LiteRT (decision 0024) adds about 9 MB of native code for each ABI. One APK with every ABI is about 32 MB. Most phones need only one ABI.

## Decision

- The `apk` flavor's release build makes four APKs: `arm64-v8a`, `armeabi-v7a`, `x86_64`, and a universal APK with every ABI.
- Measured on 2026-12-16: arm64-v8a 12.8 MB, armeabi-v7a 9.7 MB, x86_64 15.9 MB, universal 32.0 MB (unsigned, with models).
- AGP sets splits for the whole module. So splits are on only when the requested Gradle task names an apk release (`assembleApkRelease`, `packageApkRelease`) or is `assembleRelease`. Debug builds keep one APK each, with the usual file names.
- All four APKs share one `versionCode`. GitHub Releases lists them with the ABI in the file name. Users who are not sure take the universal APK.
- The `play` build uses an Android App Bundle (AAB). Google Play splits it per device by itself, so no ABI splits are configured for Play.

## Consequences

- A typical phone (arm64) downloads about 13 MB instead of 32 MB.
- The release page has four APK files. The README must say which one to pick.
- A user who installs one ABI APK and later the universal one gets a normal update, because the `versionCode` is the same.
- F-Droid builds from source and may build per ABI itself. Its metadata must name the split it wants.

## Alternatives considered

- **Universal APK only:** simplest, but every phone pays for three unused ABIs.
- **Per-ABI `versionCode` offsets:** needed only when a store serves several APKs for one app. GitHub Releases does not, and Play uses the AAB.
- **Splits on for every build:** debug builds would produce four APKs with new file names, which breaks install scripts and slows builds.
