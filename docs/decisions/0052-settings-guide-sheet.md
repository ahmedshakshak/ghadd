# 0052. A short guide before Android settings open

- **Status:** Accepted
- **Date:** 2026-12-18
- **Type:** Business
- **Affects:** `app` (`ui/guide`: `SettingsGuideHost`, `SettingsGuideSheet`, `settingsGuide`, `SystemScreen`; `MainActivity`, Home, first run, Keep Ghadd running, `AndroidShieldStoppedNotifier`), `strings_settings_guide.xml` (en, ar), `docs/testing/2026-12-18-test-phase-change-requests.md` (row 5). Refines 0036 (battery steps) and 0045 (Keep Ghadd running).

## Context

Ghadd sends the user to Android settings for the shield, battery, always-on VPN and Private DNS. Users may not know what to tap there. Ahmed saw other apps show the steps first, and asked for the same (change request 5, 2026-12-18). The steps must match the phone maker and the Android version, in the app's theme.

## Decision

- Before Ghadd opens a settings page, a bottom sheet lists the taps, in order. "Open settings" opens the page and closes the sheet. "Not now" closes it. It shows each time.
- The sheet is a Material 3 `ModalBottomSheet` inside `GhaddTheme`, so it follows the Appearance setting.
- `settingsGuide(topic, phone)` picks the steps. It uses Samsung's One UI names or the AOSP names (Pixel and others). Android 11 says "services" where Android 12+ says "apps".
- Four guides: Accessibility (first run, Home, Keep running), battery, always-on VPN, Private DNS. The VPN consent and the notification prompt are Android dialogs, so they get no guide.
- On Samsung with Android 12+, the battery guide opens App info and picks Unrestricted. Elsewhere it opens the battery optimization list.
- The `apk` build on Android 13+ adds the "Restricted setting" help, with an "Open App info" button. Play installs do not need it.
- Accessibility settings get the `:settings:fragment_args_key` extras with the service's flattened name. Where Settings supports it, it highlights Ghadd's row. The shield-stopped notice uses the same intent.
- Each page has a fallback intent. A phone without the page opens the next one, or nothing, with no crash.
- The banking help on Home opens Accessibility settings with no guide. Its dialog already says to switch Ghadd off.
- English menu names are Android's English labels. Arabic names Samsung's menus in plain words, with no «», because its Arabic labels are not checked yet (0050).

## Consequences

- No new permission. Ghadd still performs no accessibility actions.
- Samsung and Pixel steps are from AOSP and One UI knowledge, not checked on each phone. Check them on Ahmed's Samsung and the emulator.
- Android shows "Allow restricted settings" only after the user met the block once. So the help sits after the steps, as "Is the switch grey?".
- The Keep running battery hint moved into the guide, so the Samsung route does not contradict it.
- The Play demo video may now show the sheet. A new take is not needed for this alone.

## Alternatives considered

- **Draw the steps over Settings with "Display over other apps":** an extra permission that Play reviews closely, and more setup for the user.
- **Draw over Settings with the shield's accessibility overlay once it is on:** must be checked against the Play Accessibility declaration first. Out of scope for now.
- **Only the Settings highlight:** helps on Pixel, but Samsung keeps Ghadd one page deeper, in Installed apps.
