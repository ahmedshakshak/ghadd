# 0014. Close button on covered ads

- **Status:** Accepted
- **Date:** 2026-12-15
- **Type:** Technical
- **Affects:** `core:policy` (`CloseButtonFinder`), `feature:shield` (`OverlayRenderer`), `app` settings

## Context

A covered ad must still be closable. Play bans accessibility apps that act on their own, so the app must never tap Close for the user. Accessibility overlays pass taps through, even when fully opaque.

## Decision

While an ad is covered:

1. Watch the element tree for a clickable element labeled "Close", "Skip ad" or "×". Cut a hole exactly over it.
2. If the button has no label (common in Unity ads), check the corners for an X shape.
3. If no button is found, uncover the edges after a user-set delay: 10, 20 or 30 seconds. **Default 30.**

Rewarded ads stay covered, with a countdown, until they end. The back gesture keeps working. **Never auto-tap.**

## Consequences

- Users can close most ads at once.
- The X-shape check needs its own tests and test images.

## Alternatives considered

- **Auto-tap Close:** banned by Play.
- **No reveal:** users get stuck in ads and turn the shield off.
