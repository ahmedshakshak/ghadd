# 0054. Reset settings for the screen shield and the site filter, each on its own

- **Status:** Accepted (amended by 0055: Light mode and Cover the rest reset too; by 0058: the floating pause button resets too; amended by 0061: the cover look resets too)
- **Date:** 2026-12-18
- **Type:** Business
- **Affects:** `core:model` (`FilterSettings.resetShield`, `FilterSettings.resetSiteFilter`), `app` (Settings: `ResetSettings.kt`, `SettingsScreen`, `SettingsViewModel`; `strings_reset.xml` in English and Arabic). Refines 0045 (Settings by feature) and 0047.

## Context

Ahmed asked for a way to put the settings back (2026-12-18). The screen shield and the site filter are separate features, so each gets its own reset.

## Decision

- Settings has a last row in the Screen shield group, "Reset screen shield settings". The Site filter group has "Reset site filter settings".
- Each row opens a dialog. It says what goes back to its defaults. A checkbox "Also clear my lists" starts unchecked. The buttons are Reset and Cancel.
- The defaults are those of a fresh install: the values of `FilterSettings(genderTarget)`.

**Screen shield reset** (`resetShield`):

- Back to defaults: Sensitivity (and "never chosen"), How the shield hides, Apps that block screenshots, every Advanced shield setting (Hide people, Cover full-screen ads, the ad choices, the close-button delay, Sponsored posts, Reels and Shorts), Safety check first (back to "follows the mode", 0053), Light mode (back to Automatic, 0055) and Cover the rest (back to "follows the mode", 0055).
- With the checkbox: Apps the shield ignores is emptied.
- **Who to hide stays.** First run asks for it and has no default (`OnboardingViewModel`: Continue waits for a choice). Any value picked here could show the people the user hides.
- The shield's pause stays: it is not a setting.

**Site filter reset** (`resetSiteFilter`):

- Back to defaults: the block list choices (list overrides and app blocks), YouTube Restricted Mode, the DNS server (the built-in servers, 0048) and Record recent activity (on, 0033).
- With the checkbox: Apps the filter ignores and the sites the user always allows are emptied.
- Safe search has no setting: it is always on.

**Never reset:** the Recent activity list, Diagnostics counts, the developer view, reports and their switch, the theme, the language and the first-run state.

**Applying it:** the reset is one settings change through the settings store. The shield (`ShieldRuntime`) and the filter (`FilterReloader`) follow the settings flow, as for any change. Nothing restarts. A change of block lists opens a new tunnel, as 0044 says.

## Consequences

- One tap undoes many choices. The dialog says which, and Cancel changes nothing.
- Users who set Safety check first by hand get the mode's default again.
- Arabic follows 0050: «إعادة ضبط إعدادات ستر الشاشة» and «إعادة ضبط إعدادات حجب المواقع».

## Alternatives considered

- **One reset for all of Ghadd:** the two features are separate, and a user who fixes one should keep the other.
- **Reset Who to hide to All people:** safe, but a silent change of whom the shield hides. First run asks for it, so the user should choose it again by hand.
- **Clear the lists always:** the lists are the user's own work. They are cleared only on request.

## Amended by 0058 (2026-12-20): the floating pause button

- "Reset screen shield settings" puts the Floating pause button switch back on.
- A button hidden with its X shows again. Its saved place stays.
- The dialog's text names "the floating pause button" (Arabic: «زر عائم للإيقاف المؤقت»).

## Amended by 0061 (2026-12-21): the cover look

- "Reset screen shield settings" puts How covers look back to the mode's default, and the strength back to 50.
- The dialog already names "How the shield hides", the screen where the look sits. Its text does not change.
