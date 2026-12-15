# 0015. Release plan: Prototype, v1, v2

- **Status:** Accepted
- **Date:** 2026-12-15
- **Type:** Business
- **Affects:** roadmap, `docs/HANDOVER.md`

## Context

The detection quality on real feeds is unknown. We need real data before building the full shield.

## Decision

1. **Prototype (about a week):** Android, own phone. Domain filter with default lists and safe search. Blur-only shield with ready-made models and the gender setting. Collect every miss and every wrong hide as the test set.
2. **v1 (a few weeks):** full Android on Play and APK. Smart Strict, close-button reveal, Strict everywhere beta, per-app blocks, disclosures and Play declarations. APK first.
3. **v2:** filtered browser on Android, then iOS (Screen Time + filtered browser).

A model fine-tuned on collected misses ships later as a model update, with no new app version.

## Consequences

- The main advantage over HaramBlur (Smart Strict) is in v1, not later.
- The app must load models from a downloadable file, not only from bundled assets.

## Alternatives considered

- **v1 with Blur only, Smart Strict in v2:** launches without the main advantage.
