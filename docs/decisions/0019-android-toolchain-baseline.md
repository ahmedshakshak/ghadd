# 0019. Android toolchain baseline

- **Status:** Accepted
- **Date:** 2026-12-15
- **Type:** Technical
- **Affects:** `android/gradle/libs.versions.toml`, `android/gradle/wrapper/`, every Android module's `build.gradle.kts`

## Context

The scaffold pinned versions from mid-2025 (AGP 8.10, Kotlin 2.1, Gradle 8.14) and was never compiled. We need a current, green baseline before writing code.

## Decision

- **JDK 17** runs Gradle and compiles all modules (`jvmToolchain(17)`).
- **Gradle 9.9.4**, pinned by `distributionSha256Sum` in the wrapper.
- **AGP 9.5** with its **built-in Kotlin**. Android modules do not apply `org.jetbrains.kotlin.android`.
- **Kotlin 2.5.0**, Compose BOM 2026.12.00.
- **`compileSdk = 37.2`** (Android 17, minor level 2), **`targetSdk = 36`**: the level Play requires since August 2026. `minSdk` stays 30 (see 0017).
- **JUnit 6** (Jupiter) for JVM modules; JUnit 4 + Robolectric for Android modules.
- **OkHttp 5**, with `mockwebserver3` for tests.
- **ktlint Gradle plugin 15** on every module.

## Consequences

- Moving `targetSdk` to 37 is a separate change: Android 17 behavior changes need review first, such as Advanced Protection Mode and accessibility limits.
- `tensorflow-lite` 2.17.0 is the last release under that name; Google now ships it as LiteRT. Moving `core:detection` to LiteRT needs its own decision record before detection work starts.
- Every Android module repeats the same `android {}` block. Convention plugins can remove this later.

## Alternatives considered

- **Keep AGP 8 with the `kotlin-android` plugin:** older toolchain; Play and Android Studio move on.
- **`targetSdk = 37` now:** more behavior changes to handle before the prototype, with no store requirement yet.
