# 0031. Pausing the filter and the shield

- **Status:** Accepted (amended by 0044: a change of block lists also opens a new tunnel; 0045 adds a filter pause with no end and a custom time; 0058 adds the floating pause button)
- **Date:** 2026-12-16
- **Type:** Technical
- **Affects:** `feature:vpn` (`FilterPause`), `feature:shield`, `app` Home and notification. Replaces the pause rule in 0028.

## Context

Users need a quick way out: banking apps refuse to run while an accessibility service is on, and covers are sometimes wrong (see `docs/research/competitors.md`). The emulator test showed a bug: Android caches DNS per network. With the tunnel kept up during a pause, unfiltered answers stayed cached for minutes after Resume.

## Decision

- **Filter pause:** close the tunnel, so the VPN network disappears. Resume, or the end of the pause, builds a new tunnel. Android then starts with an empty DNS cache.
- **Exception, always-on lockdown** ("Block connections without VPN"): closing the tunnel would cut the network. Keep the tunnel up, forward unfiltered and uncached, and cut TTLs to 30 s.
- **Shield pause:** 15 min, 1 h, or until resumed, from Home and from the filter notification. It stops capture and removes every overlay. Android does not let an app turn its own accessibility service off, so the UI says so and links to accessibility settings.
- **"Let the shield ignore this app":** one tap on Home adds the last foreground app to the shield allowlist, with Undo.
- Blocked answers keep a 60 s TTL (0022).

## Consequences

- Resume takes effect at once outside lockdown. Under lockdown it can take up to 30 s.
- The notification shows "Paused until …" with a Resume action.
- Not yet checked on a device: the cache drop on tunnel rebuild, and any "Always-on VPN disconnected" notice during a pause.

## Alternatives considered

- **Keep the tunnel up and lower TTLs only (0028):** cached answers from before the pause still lived for minutes.
- **No pause, stop only:** users would stop the filter and forget to restart it.

## Amended by 0058 (2026-12-20): the floating pause button

- The shield has a third place to pause: a floating button over other apps. It is on by default.
- One tap pauses the shield for 15 minutes. That is the same quick pause as the notification's button.
- A tap on a paused shield resumes it at once. That holds for every pause, also "Until I turn it back on".
- The button uses the same pause as Home and the notification. So all three show the same state.
- The button stays while the shield is paused. Hiding it with its X does not end a pause.
