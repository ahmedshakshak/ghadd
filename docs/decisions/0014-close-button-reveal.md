# 0014. Close button on covered ads

- **Status:** Accepted (amended 2026-12-16: the cover lasts until the ad closes)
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

## Amended (2026-12-16, phone review item 15b)

In CapCut the cover lifted before the ad ended. The first capture of the ad showed nobody yet, and a safe check revealed the ad (decision 0011's "reveal if safe"). Ahmed decided: keep a full-screen ad covered until the ad screen closes.

- A capture that looks safe never lifts an ad cover. The ad's first frames are often blank, and a person can come later.
- The cover ends when the ad screen closes: another window comes to the front, or the ad's window leaves Android's window list.
- Steps 1 to 3 above stay: the cut-out over the close button, the X-shape check, and the edges uncover after the user's delay.
- Rewarded ads keep the countdown, at most 60 s, then their edges uncover.
- The back gesture keeps working. Never auto-tap.
- Consequence: an ad with nobody in it stays covered too. The user closes it through the cut-out or the uncovered edges.
