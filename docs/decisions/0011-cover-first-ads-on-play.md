# 0011. Cover-first for ads on Play too

- **Status:** Accepted (amended 2026-12-16: the cover lasts until the ad closes)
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

## Amended (2026-12-16, phone review item 15)

- **Stronger cover.** A full-screen ad stays covered until its screen closes (decision 0014, amended). The shield no longer reveals an ad that a check found safe. Only the close-button cut-out and the uncovered edges show parts of it.
- **Higher Play review risk.** A cover for the whole ad is easier to see as interference than "cover, check, reveal". The Play declaration and video must now show the cut-out over the close button and the edges that uncover after the delay, not a reveal.
- **The fallback stays the same.** If Play rejects it: in `play`, ad signals only make the shield check sooner, and it covers only the people it detects. A DNS ad hint already works this way in every build (item 15c, decision 0009 amended).
