# 0045. UX redesign: first run, Home with per-feature pause, Settings by feature

- **Status:** Accepted (amended 2026-12-16 by phone review items 13 and 17: slider direction, default 0.60; item 12: about credits; Home loading state; 2026-12-17: Appearance setting; 2026-12-18: real app icons; by 0058: a Floating pause button switch in Settings)
- **Date:** 2026-12-16
- **Type:** Business
- **Affects:** `android/app` (first run, Home, pause sheet, Settings, block lists, ignored apps, Keep Ghadd running, theme, language), `feature:vpn` (`FilterPause`, `FilterIntent`, `VpnState.Paused`, notification), `docs/store/*`, `fastlane/metadata`. Amends 0012 and 0026; refines 0031.

## Context

The UX review (`docs/ux/2026-12-16-ux-review.md`) found that Home did not answer "Am I protected?", first run took 7 screens and ended with a false "You are set", and Settings opened on expert choices. Ahmed's phone review (`docs/testing/2026-12-16-phone-review-notes.md`, items 1, 4 to 10) asked for three gender choices, a Sensitivity slider, an easy undo for ignored apps, list descriptions, one verb for ignore lists, and an in-app language. Ahmed approved the final mockups in `docs/ux/final-design.html`, including the designer's open choices.

## Decision

**First run, Direction A (4 screens).** Welcome with an English / العربية switch and three choices; the site filter disclosure; the screen shield disclosure with three pictures (Tap Ghadd, Switch it on, Tap Allow); Done, which shows the truth about each part. Continue stays off until a choice is made. Each disclosure sits just before its Android step: "Agree and turn on" asks for notifications, then the VPN; "Agree and open settings" opens accessibility settings. Both go through the `DisclosureGate` (0040), now with `agree(step)` for disclosures shown as first-run screens, so no system prompt can come before Agree. Ghadd brings itself back to the front once the shield is on (Android allows it while the accessibility service is bound). "Turn on" on Done goes back to that part's disclosure.

**Home: one status, one control per part.** One headline: amber wins ("Something needs attention"), then grey ("Protection is paused"), then teal ("You are protected"). One row per part with its state and one button:

| Row state | Words | Button | Colour |
| --- | --- | --- | --- |
| On | "On. Blocks harmful sites." / "On, hiding women." | Pause | Teal |
| Paused by the user | "Paused until 3:40 PM" / "Paused until you turn it back on" | Turn back on | Grey |
| Stopped by the phone, Android settings or another VPN; Private DNS; no models | What happened, one sentence | The one fix | Amber |
| Never set up | "Not set up" | Turn on (disclosure first) | Amber |

A part that never ran reads as "Not set up" (`AppPrefs.filterSetUp`, `shieldSetUp`). Lists not downloaded yet, Android 11 to 13 and always-on VPN are no longer Home warnings: the first is a teal row line, the others move to "How the shield hides" and "Keep Ghadd running".

**Pause sheet.** For 15 minutes, For 1 hour, Until I turn it back on, Custom… (two wheels: hours 0 to 23, minutes in steps of 5; Pause stays off at 0 h 0 min; TalkBack reads each wheel as a slider). The shield sheet links to "A banking app will not open?". There is no Stop in the UI any more: "How to turn it off" in the disclosure says Pause, or the VPN switch in Android settings.

**Filter pause with no end (refines 0031).** "Until I turn it back on" uses the pause path, never Stop, so always-on lockdown keeps the internet. `FilterPause.pause(null)` runs no timer. `FilterIntent.pausedUntil = UNTIL_RESUMED` keeps it across a kill (0038). `VpnState.Paused.untilMillis` is null; the notification says "Paused until you turn it back on." with "Turn back on".

**Settings, Direction B (grouped by feature).** Screen shield: who to hide, Sensitivity, Apps the shield ignores, How the shield hides, Show an ad's close button after, Apps that block screenshots. Site filter: Block lists and apps, Apps the filter ignores, YouTube Restricted Mode. App: Language / اللغة, Keep Ghadd running (the always-on VPN steps and the battery steps on one page), About. Recent activity is last and opens on blocked sites only.

**Three gender choices (amends 0012 and 0026).** Women, Men, All people. "Women and men" already hid everyone without a gender check, so a stored `BOTH` reads as All people, with either `hideAllPeople` value. Choosing All people stores `BOTH` with `hideAllPeople = true`. No data migration is needed: the shield treats both the same.

**Sensitivity.** A slider bound to `FilterSettings.hideSensitivity` (0044) with five stops, 0.90 to 0.50, default 0.60 (amended below; "Balanced" is 0.70). Ends read "Hide less" (left) and "Hide more" (right); no number is shown (amended below). Hidden for All people.

**Naming (item 8).** One verb: "Apps the shield ignores", "Apps the filter ignores", "Apps it ignores". "Site filter" replaces "Domain filter". "How the shield hides" replaces "Shield mode" (Blur after it shows, Cover risky moments first, Cover every change first). "Show an ad's close button after" replaces "Close-button delay". The same words are in notifications, disclosures, `docs/store/*` and `fastlane/metadata`.

**Block lists (items 6, 10).** One row per category with one plain line on what it blocks. A category with several lists (gambling, bypass, ads) shows its current option and opens a choice. Sources, counts and licenses move to "Sources and licenses" (0010 attribution kept). "Block single apps" says "Stops the app from going online. It still opens, but loads nothing." and "After you switch one on, close that app and open it again."

**Ignored apps (item 5).** Ignored apps on top, each with "Stop ignoring" and a short Undo; the rest below with a search. Reached from each Home row ("Apps it ignores (2)"), from the "The shield now ignores Gmail. Undo · Manage" bar, and from Settings.

**Language (item 9).** `AppCompatDelegate.setApplicationLocales`: `LocaleManager` on Android 13+, so the choice shows in Android's app settings; AppCompat's own storage (`AppLocalesMetadataHolderService`, `autoStoreLocales`) on 11 and 12, which needs `MainActivity` to be an `AppCompatActivity` with an AppCompat theme. Phone language is the default: Arabic if the phone is Arabic, else English. The screen recreates at once and flips to right to left. Dates and times follow the app language and keep Latin digits.

**Disclosure text.** Every fact of the old text stays, regrouped under "What it does", "What it never does", "How to turn it off", with "tap Pause" in place of "tap Stop". `docs/store/play-disclosures.md` sections 1 to 3 are generated from the string files. A new Play demo video is needed (`docs/store/play-console.md`, section 3).

**Theme.** Fixed teal palette, no dynamic colour, so teal, grey and amber mean the same on every phone. Line icons from the design, drawn as vectors; app tiles use letters, not icons.

**New dependency.** `androidx.appcompat:appcompat` 1.8.0 (current stable on Google Maven, 2026-12-16), Apache-2.0, AGPL-compatible. It is in the `androidx` group of the license table.

## Consequences

- One glance answers "Am I protected?". Pausing one part takes two taps; there is no "pause both" button.
- A user who skipped a part on purpose sees amber until it is set up. Ahmed accepted this.
- The Play demo video and the store screenshots must be recorded again.
- Arabic wording needs a native review.
- Not checked on a real phone: the return to Ghadd after the accessibility switch on OEM skins, and the per-app language on Android 11 and 12.

## Alternatives considered

- **Direction B Home (two cards with switches):** a switch that cannot really switch the shield off is misleading, and "pause everything" would take four taps.
- **"Pause both" in one sheet:** fewer taps, but hides that there are two parts. The design keeps one button per part.
- **Stop for "Until I turn it back on":** under always-on lockdown it cuts the phone's internet (0031).
- **Keep "Women and men" as a fourth choice:** it did the same as All people (item 1).
- **Own locale handling without AppCompat:** `LocaleManager` alone does not work below Android 13 (`minSdk` 30).

**Amended 2026-12-16 (items 13, 17).** The slider starts at "Hide less" (0.90) and ends at "Hide more" (0.50); stored values keep their meaning. RTL mirrors it. The default is 0.60, one stop from the "Hide more" end ("Hides more"); "Balanced" stays the name of 0.70. About credits are built from the bundled `models.json` and `NOTICE.txt` (item 12).

**Amended 2026-12-16 (loading state).** Home started from a default that read as "Something needs attention" for 1 to 2 seconds. Until settings and the filter and shield states arrive, Home now shows a calm spinner and "Checking your protection…", with no headline, part rows or buttons. `HomeUiState.loading` is true only before the first real state.

**Amended 2026-12-17 (Appearance).** Settings has an Appearance row next to Language: Phone's setting (default), Light or Dark. The choice lives in `AppPrefs`, not in `FilterSettings`. Old installs read as Phone's setting. `GhaddApp` applies it at start with `AppCompatDelegate.setDefaultNightMode`, so it holds after a restart. The shield overlay and the notifications keep their look.

**Amended 2026-12-18 (app icons).** "App tiles use letters, not icons" under Theme no longer holds. App tiles show the app's own launcher icon, read on the phone through PackageManager. Nothing is downloaded. The letter tile stays as the fallback: the app is gone or hidden, or its icon fails to load. Why: Ahmed's choice (change request 1). Accepted risk: a few app icons show a person; they are small, 20 to 34 dp. Details are in 0026, amended.

**Amended by 0058 (2026-12-20).** Settings, Screen shield has a "Floating pause button" switch above Advanced. The floating button is a third way to pause the shield, next to Home and the notification. Its paused look is amber, not Home's grey: grey is too quiet over other apps. The button, its X target and its message follow the Appearance choice. The shield's covers and the notifications keep their look.

**Amended 2026-12-22 (changes 26 and 27).** Home has a permanent "Someone was missed?" link next to "Wrong cover?". It opens a sheet with two fixes: turn on Safety check first (0053), or move Sensitivity one stop toward hiding more. The link is hidden for All people, when the shield was never set up, and when this copy cannot find people. The last first-run screen says that a person can show for a moment before the cover (not for All people, nor with Safety check first on), and what the floating pause button does (0058). Both lines need the shield on. Since 2026-12-23 the sheet can also save a report (0046).

**Amended 2026-12-23 (changes 42 to 44).** From the design council's review, approved by Ahmed.

- "Someone was missed?" shows only while the shield is on or loading. Off or paused explains the miss, and a sensitivity change would do nothing then. The amber or grey row says what to do.
- The slider ends read "Least" and "Most" (Arabic: «الأدنى», «الأقصى»). The sheet's button reads "Increase hiding" («زيادة الإخفاء»). Before, the level, the slider end and the button all said «إخفاء أكثر» at the default, which looked like the maximum but is stop 4 of 5. The five level names stay.
- "Show an ad's close button after" is now "Open a covered ad's edges after" («كشف أطراف الإعلان المغطّى بعد»). The delay opens the edges (0014). The corners and the hole over the X can open earlier.
