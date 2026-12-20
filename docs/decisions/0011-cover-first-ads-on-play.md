# 0011. Cover-first for ads on Play too

- **Status:** Accepted (amended 2026-12-16: a flagged ad stays covered until it closes; an ad settles for 2 s first, item 23; corners and an X search, item 27; the Close ad button was removed. Amended 2026-12-17: the ads-only mode ships on Play too; the fallback switch `AD_COVER_ALLOWED` exists. Amended by 0059: the ads-only mode is gone)
- **Date:** 2026-12-15
- **Type:** Policy
- **Affects:** `feature:shield`, `core:policy` (`RiskEvaluator`, `AdRules`), `play` flavor, Play declarations. Since 2026-12-17 also `app/build.gradle.kts` (`AD_COVER_ALLOWED`), `core:model` (`FilterSettings.withAdCoverAllowed`), `android/app` (Advanced shield settings, Home)

## Context

Smart Strict covers full-screen ads before they show (see 0009). Play bans apps that interfere with other apps' ads. A brief cover may count as interference. This is the biggest product risk on Play.

## Decision

Ship **cover-first for ads on Play too**, and accept the review risk. Describe it as "cover, check, reveal if safe": only flagged ads stay covered.

**Fallback if Play rejects it:** in `play`, ad signals only make the shield scan sooner. The shield covers only when it detects a person.

Release the APK first, so a Play rejection does not block launch.

## Consequences

- Same protection on both Android builds while Play accepts it.
- The fallback must be a small switch in `play`, not a separate code path.
- The Play declaration and video must show the reveal step.

## Alternatives considered

- **Fallback behavior on Play from day one:** safer review, weaker protection. Ahmed chose to take the risk.

## Amended (2026-12-16, phone review item 15: option B)

- **Still "cover, check, reveal if safe".** An ad with nobody to hide is revealed after its check, as before. Decision 0014 (amended) adds the sticky rule: once a person in the ad needs hiding, the whole ad is covered until its screen closes, and a later safe frame never lifts it. While the ad shows, the shield checks it about 3 times a second.
- **Play review risk.** A reviewer can now see an ad covered for its whole length when a person is in it. That is easier to read as interference than a short check. The Play declaration and video must show both cases: an ad with nobody in it revealed, and an ad with a person kept covered with the cut-out over the close button and the edges that open after the delay.
- **The fallback stays the same.** If Play rejects it: in `play`, ad signals only make the shield check sooner, and it covers only the people it detects. A DNS ad hint already works this way in every build (item 15c, decision 0009 amended).

## Amended (2026-12-16, phone review item 23)

- "Cover, check, reveal if safe" now checks for at least 2 s before the reveal. The ad needs 3 safe checks in a row; a blank loading frame does not count (decision 0014, amended).
- Play review: an ad with nobody in it is covered for about 2 s, not a fraction of a second. The Play notes and the reviewer sentence in `docs/store/play-console.md` say "a short check of about 2 seconds". The demo video must show that wait, then the reveal.
- The fallback stays the same.

## Amended (2026-12-16, phone review item 27)

- The corners open after 5 s. The Close ad button added first was removed the same day (decision 0014, amended): Ghadd performs no accessibility actions.

## Amended (2026-12-17): ads-only mode on Play; the fallback switch is built

**Ads-only mode ships on Play too.** Ahmed decided that `play` is the `apk` build in every way except DNS ad blocking (decision 0007, amended). So the ads-only mode of decision 0047 ships on Play: Hide people off, Cover full-screen ads on.

- It is an accepted risk, and the highest one for the ad review.
- In that mode every full-screen ad stays covered until its screen closes. No person check runs, so no ad is revealed.
- A reviewer can read it as an app that interferes with ads. `docs/store/play-console.md` sections 3 and 8 describe it, and give the sentence for the reviewer.
- It is off by default. The user gets it by turning Hide people off in Settings, Screen shield, Advanced.

**The fallback switch now exists.** It is the BuildConfig boolean `AD_COVER_ALLOWED`, one per flavor, in `android/app/build.gradle.kts`.

- It is true in both flavors.
- The Gradle property `-Pghadd.adCoverAllowed=false` builds either flavor with it false, for tests.
- It reaches the code the way `AD_LISTS_ALLOWED` does: `AppContainer.adCoverAllowed`, then `ShieldHost.adCoverAllowed` for the shield and the view models for the screens.

**With the switch false:**

- The shield never covers a whole full-screen ad. It never covers a Sponsored post first.
- Ad signals only make the shield check sooner: DNS hints, ad windows and Sponsored labels.
- An ad window or a Sponsored label is a hint (`RiskReason.AD_HINT`), like a DNS hint. The next capture skips its short wait.
- The shield covers only the people it detects, as Hide people does in any app.
- Hide people stays on. The shield and the screens read the settings through `FilterSettings.withAdCoverAllowed`.
- The stored settings do not change. If the switch is true again, the user's old choices come back.
- The start of Reels and Shorts still covers first in "Cover risky moments first". It is not an ad signal.
- "Cover every change first" (beta) still covers every change first, ad screens too. That is the mode, not an ad feature.
- Debug mode logs `skip ad_cover_not_allowed <package>` when it does not cover an ad window or a Sponsored post.
- The screens: decision 0047, amended 2026-12-17.

**To use it:** set `AD_COVER_ALLOWED` to false in the `play` flavor only. The APK keeps it true. Then follow the fallback steps in `docs/store/play-console.md` section 8.

- The switch removes all ad covering on Play, not only the ads-only mode. No narrower switch exists.
- Tests with the switch false: `FilterSettingsTest`, `RiskEvaluatorTest`, `ShieldControllerTest`, `SettingsViewModelTest`, `AdvancedShieldScreenTest`, `HomeScreenTest`.
- The release checklist builds `play` with the switch off and tests it on a phone before each Play release.

## Amended by 0059 (2026-12-20): the ads-only mode is gone

- "Hide people" became "Hide people while scrolling". Off no longer keeps every ad covered to its end.
- With the switch off, a full-screen ad is covered first and checked for people, as with the switch on. It shows after its checks unless "Keep it covered to the end" is on.
- So every ad cover is again part of a person check. The highest Play risk of the 2026-12-17 amendment is gone.
- "Keep it covered to the end" stays, off by default. It is now the only way to keep an ad with nobody in it covered.
- With `AD_COVER_ALLOWED` false nothing changes: the switch stays on.
- `docs/store/play-console.md` sections 3, 6 and 8 and `play-disclosures.md` section 4 were updated. Ahmed updates the Accessibility declaration in Play Console.
