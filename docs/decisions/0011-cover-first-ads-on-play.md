# 0011. Cover-first for ads on Play too

- **Status:** Accepted (amended 2026-12-16: a flagged ad stays covered until it closes; an ad settles for 2 s first, item 23; a user-tapped "Close ad" button, item 27)
- **Date:** 2026-12-15
- **Type:** Policy
- **Affects:** `feature:shield`, `core:policy` (`RiskEvaluator`, `AdRules`), `play` flavor, Play declarations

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

- A covered ad now shows a "Close ad" button. Only the user's tap on it sends Android's Back; if the ad stays, a second button offers Home (decision 0014, amended). The corners open after 5 s.
- Play review: this makes "the user can always leave" easy to show. It also means the service sends a global action, on the user's tap only. The declaration and the reviewer notes in `docs/store/play-console.md` say so, and the demo video shows the tap.
- Fallback if Play objects to the button: hide it in `play`. The corners and the edges after the delay stay. The ad fallback above is unchanged.
