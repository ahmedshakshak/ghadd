# 0009. Shield modes: Blur, Smart Strict (default), Strict everywhere (beta)

- **Status:** Accepted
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
