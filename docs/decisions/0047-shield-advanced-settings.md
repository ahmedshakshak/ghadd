# 0047. Advanced shield settings: the user chooses the shield's parts

- **Status:** Accepted (amended by 0059: Hide people becomes Hide people while scrolling, the ads-only mode is gone. Amended 2026-12-17: the ads-only mode ships on Play too; rows in a build with `AD_COVER_ALLOWED` false. Amended 2026-12-18: the ads-only mode covers Sponsored posts. Amended by 0053 (proposed): a Safety check first row. Amended by 0055: Light mode and Cover the rest rows. Amended by 0058: a Floating pause button switch on the main Settings screen; amended by 0060: the ad rows work on Android 11 to 13; amended by 0061: How covers look sits with the mode, not here)
- **Date:** 2026-12-17
- **Type:** Business
- **Affects:** `core:model` (`FilterSettings`, `AdWithNobody`), `core:policy` (`RiskEvaluator`, `AdCoverController`), `feature:shield` (`ShieldController`, `FrameAnalyzer`, `SkipLog`), `android/app` (Settings, Advanced shield settings, Home). Refines 0009, 0011, 0014 and 0021.

## Context

The screen shield does several jobs at once: it hides people, covers full-screen ads, and covers first at risky moments. Ahmed wants users to choose the parts. For example, a user may want only the ad cover and no person hiding. Ahmed approved the list below on 2026-12-16.

## Decision

A new screen: **Settings, Screen shield, Advanced** ("Advanced shield settings"), in English and Arabic, grouped by feature like the other Settings screens (0045). Every part is on by default, so nothing changes for current users. Settings saved by older builds load with every part on.

| Row | Default | What it does |
| --- | --- | --- |
| Hide people | On | Off: the shield hides no person. |
| Cover full-screen ads | On | Off: a full-screen ad is a screen like any other. People in it are still hidden by the chosen mode. |
| When an ad has nobody to hide | Show it | "Show it" is option B (0014): the ad shows after its settle checks; once anyone in it needs hiding, it stays covered. "Keep it covered to the end" never shows it. |
| Hole over the ad's X | On | The four-corner X search and the cut-out over a close button (0014, item 27). Off: no X search, no element-tree read for Close, no cut-out. |
| Corner peek after 5 s | On | The corners open after 5 s, never over a hidden person (item 27). Off: they stay closed. |
| Open a covered ad's edges after (until 2026-12-23: Show an ad's close button after) | 30 s | Moved here from the main Settings screen. Same values and behaviour (0014). |
| Sponsored posts | On | Smart Strict covers first when a Sponsored label shows (0009, 0021). |
| Start of Reels and Shorts | On | Smart Strict covers first when a Reel or Short starts (0009, 0021). |

Rules:

1. **Both off is refused.** The shield would then do nothing. If the user turns off Hide people while Cover full-screen ads is off, or the other way round, the app does not save it. A dialog says "The shield would do nothing" and offers "Pause the shield" (the pause until the user turns it back on, 0045) or "Keep it on". The switch stays on.
2. **Hide people off, Cover ads on.** Nothing checks for people, so every full-screen ad stays covered until it ends, as with "Keep it covered to the end". The X hole, the corner peek and the delay still apply. Outside a covered ad the shield takes no screenshots and runs no models. Under an ad cover it captures only for the X search, and runs no model. The mode does not apply: ads are covered in every mode, also Blur.
3. **Hide people off, in the app.** "Who to hide", "Sensitivity", "How the shield hides", "Apps that block screenshots" and the risky-moment rows are dimmed, not hidden, with the note "Needs Hide people". Home's shield row says "On. Covers full-screen ads." instead of whom it hides.
4. **Cover ads off.** `RiskEvaluator` raises no HIGH for an ad window, and no ad cover starts. Strict everywhere still covers every change first: that is the mode, not the ad feature.
5. **Risky moments** apply only in "Cover risky moments first" (Smart Strict). In the other modes the rows are dimmed with a note. When a switch is off, the shield also stops reading element trees for that trigger.
6. **Both ways out off.** With the X hole and the corner peek off, the open edges after the delay and Android's own Back remain.
7. **No actions.** The shield still performs no accessibility actions.
8. **Debug mode** logs a `GhaddDebug` line when a part is skipped because it is off, rate-limited like the other skip lines: `skip people_off`, `ad_cover_off`, `x_hole_off`, `corner_peek_off`, `sponsored_off`, `short_video_off`.

Two cases the approved list did not name, decided the same way:

- **Blur after it shows** never covered ads (0009). With Hide people on, the ad rows stay dimmed with a note in that mode.
- **Android 11 to 13** cannot cover first (0005, 0009), so no ad is covered there. The ad and risky-moment rows are dimmed with "Needs Android 14 or newer". Hide people cannot go off on those phones: the shield would do nothing, so rule 1 applies.

## Consequences

- A user can run an ads-only shield. It costs less battery: no screenshots outside ads.
- A user who switches parts off is less protected. The defaults stay the safest choice.
- With "Keep it covered to the end", the Play reviewer may see an ad with nobody in it covered for its whole length (0011). This is the user's choice, not the default.
- More settings combinations to test. Unit tests cover each rule: `FilterSettingsTest`, `SettingsRepositoryTest`, `RiskEvaluatorTest`, `AdCoverControllerTest`, `ShieldControllerTest`, `SettingsViewModelTest`, `AdvancedShieldScreenTest`, `HomeScreenTest`.
- Emulator (2026-12-17, Android 14 image, the item 27 test app with Vungle's activity name): defaults kept the ad with a portrait covered; with Hide people off, a photo screen got no cover and the ad stayed covered with its X cut out and no model run; with Cover ads off, only the person in the ad was covered.
- Arabic wording needs a native review, like the rest of 0045.

## Alternatives considered

- **A switch for the text on covers:** Ahmed said no. Cover labels stay as they are (0014, 0029).
- **Hide the rows that do nothing now:** the user would not see why a setting disappeared. Dimmed rows with a note explain it.
- **Allow both parts off:** a shield that does nothing still holds the accessibility service. Pausing is clearer, and Home then says it is paused.
- **Keep the close-button delay on the main Settings screen:** it only matters for ads, so it sits with the other ad rows.

## Amended (2026-12-17): ads-only mode on Play; the rows without ad covering

**Ads-only mode ships on Play too.** Ahmed decided that `play` is the `apk` build in every way except DNS ad blocking (decisions 0007 and 0011, amended).

- Rule 2 (Hide people off, Cover ads on) ships on Play. It is an accepted risk, the highest one for the ad review.
- `docs/store/play-console.md` section 3 describes it in the declaration. Section 8 says what to tell the reviewer.

**The fallback switch exists.** Decision 0011 (amended) adds the BuildConfig boolean `AD_COVER_ALLOWED`. It is true in both flavors. With it false, the screens change as follows:

- Advanced hides the "Full-screen ads" group and the Sponsored posts row. "Start of Reels and Shorts" stays.
- These rows are hidden, not dimmed. They never work in such a build, so no note could help the user.
- Hide people cannot go off, as on Android 11 to 13 (rule 1). The dialog says "This copy of Ghadd does not cover ads".
- The screens and the shield read the settings with Hide people on and Cover full-screen ads off (`FilterSettings.withAdCoverAllowed`). The stored settings keep the user's choices.
- The Advanced row in Settings says "Hides people. Does not cover ads.".
- Home never says "On. Covers full-screen ads.". It says whom the shield hides.
- "Cover risky moments first" names the start of Reels and Shorts as its example, not full-screen ads.
- Debug mode logs `skip ad_cover_not_allowed` (rule 8) when an ad window or a Sponsored post is not covered.
- New strings, English and Arabic: `advanced_both_off_body_no_ads`, `mode_smart_strict_desc_no_ads`. The Arabic needs a native review.

## Amended (2026-12-18): the ads-only mode covers Sponsored posts

Ahmed's report (Play build, Galaxy S942B, Android 17): in the ads-only mode, no Sponsored post in Instagram or Facebook was covered. The post covers of decision 0049 ran only with Hide people on.

- Rule 2 now covers Sponsored posts too, each at its own frame (decision 0049). The Sponsored posts switch must be on.
- This works in every mode, also Blur, like the full-screen ad cover. It needs Android 14 or newer.
- Nothing checks a Sponsored post for people. Its cover stays while the post shows. No deadline lifts it.
- The cover goes when the post leaves the screen or its label goes. A post back on screen is covered again.
- A label without a frame covers nothing. A window cover would block the feed, and no check could reveal it.
- The cover says "Sponsored post covered" when the text fits. Else it shows only the icon.
- Outside a covered full-screen ad the shield still takes no screenshots and runs no model.
- Rules 3 and 5 change for the Sponsored posts row. It stays usable with Hide people off, in every mode.
- "Start of Reels and Shorts" still needs Hide people and "Cover risky moments first". Each row shows its own note.
- Home's shield row says "On. Covers full-screen ads and Sponsored posts." while the Sponsored switch is on.
- The Advanced row in Settings says "Covers only full-screen ads and Sponsored posts" then.
- With `AD_COVER_ALLOWED` false nothing changes. A Sponsored label stays a hint, and Hide people cannot go off.
- New strings, English and Arabic: `shield_label_sponsored_covered`, `home_shield_on_ads_sponsored`, `settings_advanced_ads_only_sponsored`.

## Amended by 0055 (2026-12-19): Light mode and Cover the rest

Two rows join the first group, under Safety check first:

| Row | Default | What it does |
| --- | --- | --- |
| Light mode | Automatic | For slower phones: checks faces only, and only the 2 biggest people. Automatic turns it on when one gender-model run takes more than 150 ms. |
| Cover the rest | Follows the mode | In light mode, people outside the 2 biggest are not checked. On: they stay covered. Off: they show. |

Both rows are dimmed with Hide people off and under All people. Cover the rest is also dimmed with Light mode Off.

## Amended by 0058 (2026-12-20): the Floating pause button switch

- Settings, Screen shield has a new switch, "Floating pause button". It sits above the Advanced row, not on the Advanced screen.
- It is on by default. Off: the button never shows.
- It is never dimmed. The button pauses the whole shield, so it also works with Hide people off (rule 2).
- Rule 1 is unchanged. "Pause the shield" in its dialog uses the same pause, so the button then shows the paused look.

## Amended by 0059 (2026-12-20): Hide people while scrolling

Ahmed decided that users must not switch person hiding off completely.

- The switch is now "Hide people while scrolling". Off stops the checks during normal scrolling only.
- Full-screen ads, Reels and Shorts, and Sponsored posts are still checked for people, while their rows are on. Inside them the shield works as with the switch on.
- The stored field and its key stay. Users who had it off now get person checks in those special cases.
- Rule 1 changes. Off is refused when no special case can happen in this mode, on this phone, in this build. Blur after it shows always refuses. So does Android 11 to 13.
- Rule 2 and its 2026-12-18 amendment are gone. No ad and no Sponsored post is covered without a person check.
- Rule 3 changes. No row is dimmed for the switch. Home says "On, hiding women at risky moments only."
- Rule 5 stays: the risky-moment rows work only in Cover risky moments first, on Android 14 or newer.
- Rule 8 changes. `skip people_off` means no special case is on screen. A new line says `capture people_off <ad|short_video|sponsored> <package>`.
- The table of each mode, the dialog texts and the strings are in decision 0059.

## Amended by 0060 (2026-12-20): the ad rows on Android 11 to 13

- The ad rows are no longer dimmed on Android 11 to 13: Cover full-screen ads, When an ad has nobody to hide, Show an ad's close button after, Corner peek and Hole over the ad's X.
- Cover full-screen ads gets a note there: "On Android 13 and older the shield lifts the cover for a moment to check the ad. The ad may flash."
- Sponsored posts and Start of Reels and Shorts stay dimmed with "Needs Android 14 or newer."
- "Keep it covered to the end" there means no peek at all.

## Amended by 0061 (2026-12-21): How covers look

- "How covers look" (Solid or Blurred, with a strength slider and a preview) sits on How the shield hides, not on Advanced. The mode decides the default look.
- Blurred covers keep every label, the corner peek and the hole over the X.

## Amended (2026-12-22): fewer switches

- "Hole over the ad's X" and "Corner peek after 5 s" are gone (change 28). Both are always on, so a user can always find the way out of an ad. Cover full-screen ads names them in one line. Rule 6 and the skip lines `x_hole_off` and `corner_peek_off` no longer apply.
- The stored fields `adCloseHole` and `adCornerPeek` stay, and the shield ignores them. A user who had turned one off sees a note in Advanced until OK. OK sets both back to on.
- Safety check first moved to How the shield hides (change 25, 0053).
