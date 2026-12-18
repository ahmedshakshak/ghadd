# 0026. App onboarding, disclosures, settings and languages

- **Status:** Accepted (disclosure gate on Home and Keep running added by 0040; first run, Home, Settings, three choices, language and theme replaced by 0045; amended 2026-12-18: app tiles show real app icons)
- **Date:** 2026-12-15
- **Type:** Technical
- **Affects:** `android/app`, `docs/store/play-disclosures.md`, Play declarations

## Context

Google Play requires a prominent in-app disclosure before an app asks for the VPN permission or the Accessibility permission. The app must also follow 0007 (no ad lists on Play), 0012 (gender setting), 0013 (no PIN, on by default) and 0017 (`minSdk` 30).

## Decision

- **Onboarding order:** welcome, VPN disclosure, Accessibility disclosure, whom to hide, start the VPN (system prompt), enable the Accessibility service (system settings), done. Each disclosure has an explicit **Agree** button and a **Not now** button. Not now skips that feature, and the later system prompt for it. The app never requests a permission the user did not agree to. Both system steps also have **Skip for now**.
- **Disclosure approach:** plain text, on its own screen, before the system prompt. It says what the app reads, why, that nothing leaves the device, that the shield never taps or acts for the user, and how to turn it off. The same text is in `docs/store/play-disclosures.md` for the Play forms. If a disclosure changes, change both. The app never sets `isAccessibilityTool`.
- **Choosing whom to hide:** four options: women, men, both, all people (no gender check). "All people" saves `GenderTarget.BOTH` and `hideAllPeople = true`. There is no default; the user must choose.
- **Home:** status of the domain filter and the shield, mode, last list update, one-tap Stop or Start. Warning cards: another VPN took over, Private DNS set to a provider (best-effort read of `Settings.Global private_dns_mode`), Android 11 to 13 with a cover-first mode (Smart Strict falls back to Blur, 0009).
- **Settings:** whom to hide, shield mode (Strict everywhere is marked Beta), close-button delay, YouTube level, block lists grouped by category with license and attribution (0010), per-app blocks (off by default), shield allowlist, about and licenses.
- **Ads on Play:** the `ads` category is hidden in the UI when `BuildConfig.AD_LISTS_ALLOWED` is false. The list resolver also drops lists the build may not use (0007).
- **Allowlist without `QUERY_ALL_PACKAGES`:** the manifest has a `<queries>` entry for the launcher intent (`MAIN` plus `LAUNCHER`). The allowlist shows apps that appear in the launcher. Play restricts `QUERY_ALL_PACKAGES`, and the shield only needs apps the user can open.
- **Languages:** English and Arabic (`values-ar`, Modern Standard Arabic), full RTL (`supportsRtl`). The app follows the system language. `locales_config.xml` lists both, so Android 13+ offers a per-app language.
- **No people imagery:** the app shows no photos or drawings of people anywhere, by design. A screen shield app that displays people would defeat its own purpose. The launcher icon is an abstract closed eye.
- **Theme:** Material 3, dynamic color on Android 12+, a fixed teal palette otherwise, dark theme.
- **Architecture:** one activity, Navigation Compose, ViewModels with `StateFlow`, a manual `AppContainer`, no DI framework.
- **Integration seam:** `ProtectionController` (VPN start, stop, state flow) and `ShieldStatus` (accessibility-enabled flow) are interfaces in the app. All wiring is in `AppContainer`. `ShieldStatus` is real: it reads `ENABLED_ACCESSIBILITY_SERVICES` for `com.ghadd.feature.shield/.GhaddAccessibilityService`. `ProtectionController` has only an in-memory implementation until `feature:vpn` provides one.
- **Dependencies (all Apache-2.0, AGPL-compatible):** Navigation Compose, Lifecycle ViewModel Compose, Lifecycle Runtime Compose, WorkManager (daily list refresh, 0023).

## Consequences

- Users who decline a disclosure get a working app with that layer off, and can finish setup from the home screen.
- Two copies of the disclosure text (app strings and the store doc) must stay in step.
- Android 13+ restricts accessibility for sideloaded apps ("Restricted setting"). The shield step explains the fix.
- The allowlist cannot list apps without a launcher icon. That is fine for a shield.
- The home screen shows the VPN as running only after `feature:vpn` replaces the in-memory controller.

## Alternatives considered

- **One combined disclosure:** the two permissions have different data and risks. Two screens are clearer, and each can be declined alone.
- **`QUERY_ALL_PACKAGES`:** Play restricts it and the app does not need it.
- **PIN or lock on Stop:** rejected by 0013.
- **DI framework (Hilt, Koin):** more build cost than a six-object container needs.

## Amended (2026-12-18): app tiles show the app's own icon

App tiles now show the app's own launcher icon, for example the WhatsApp logo.
Ghadd reads the icon on the phone from Android's PackageManager. Nothing is downloaded.
The coloured letter tile stays as the fallback: the app is gone, hidden from Ghadd, or its icon fails to load.
Home shows them on the "Last app the shield saw" card and in "Let the shield ignore <app>".
Both "Apps it ignores" lists show them too.
The icon reuses the `<queries>` launcher entry above. Ghadd still does not hold `QUERY_ALL_PACKAGES`.

- **Why:** Ahmed's choice (change request 1, `docs/testing/2026-12-18-test-phase-change-requests.md`). A real icon is easier to find than a letter.
- **Accepted risk:** a few app icons show a person. This breaks the "No people imagery" rule above for those apps. The tiles are small, 20 to 34 dp.
- **Memory:** icons load off the main thread. The last 64 stay in memory, so lists do not load them again.
