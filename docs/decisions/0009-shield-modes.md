# 0009. Shield modes: Blur, Smart Strict (default), Strict everywhere (beta)

- **Status:** Accepted (amended 2026-12-16: DNS ad hints check sooner, no cover; amended by 0049, 2026-12-17: a Sponsored post is covered at its own frame, not the window; amended by 0060: Android 11 to 13 cover full-screen ads first, with a peek; amended by 0061: how covers look, Solid or Blurred)
- **Date:** 2026-12-15
- **Type:** Business
- **Affects:** `core:model` (`ShieldMode`), `core:policy` (`RiskEvaluator`), `feature:shield`, `app` settings

## Context

Blur after display can flash content. Covering every screen change first is safest, but makes scrolling choppy and costs battery. Most risk comes at known moments.

## Decision

Three modes:

- **Blur:** content shows, is checked, then people are blurred.
- **Smart Strict (default):** Blur in normal use. Cover first at high-risk moments: full-screen ads, Sponsored posts, the start of each Reel or Short, and DNS ad-domain events.
- **Strict everywhere (beta, off by default):** every change is covered, checked, then the safe parts are revealed.

Cover-first needs Android 14+ (see 0005). On Android 11–13, Smart Strict falls back to Blur.

## Consequences

- Best balance of safety and smoothness by default.
- High-risk signals (ad class names, Sponsored labels) are fragile. They live in an over-the-air rules file (`ad_rules.json`).

## Alternatives considered

- **Blur only:** same weakness as HaramBlur.
- **Strict everywhere as default:** choppy scrolling, higher battery use.

## Amended (2026-12-16, phone review item 15c)

In CapCut a DNS ad lookup raised a full cover and dropped it twice within 3 s, with no ad on screen. A DNS lookup says an ad may load, not where or when.

- A DNS ad-domain event no longer makes the risk HIGH. It never raises a shroud by itself.
- For 3 s after it, the shield checks the screen at once and checks each change without the 80 ms wait. Android's limit of about 3 captures a second stays.
- A known ad screen in front is still covered first (`AD_SCREEN`). People a check finds are covered as usual.

## Amended by 0060 (2026-12-20): full-screen ads on Android 11 to 13

- On Android 11 to 13 both cover-first modes cover a full-screen ad first, then peek at it once or twice.
- Everything else falls back to Blur there, as before: Reels, Shorts, Sponsored posts, DNS hints and Strict everywhere.
- Blur after it shows covers no ad, on any phone.

## Amended by 0061 (2026-12-21): how covers look

- "How covers look" sits under the modes: Solid or Blurred, with a strength slider.
- Blur after it shows is Blurred by default. The cover-first modes are Solid by default.
- Blurred shows what is behind a cover heavily blurred, from the shield's own screenshots, on every phone.
- The modes themselves do not change.
