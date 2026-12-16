# 0014. Close button on covered ads

- **Status:** Accepted (amended 2026-12-16: a flagged ad stays covered until it closes; an ad settles for 2 s before it shows, item 23)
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

## Amended (2026-12-16, phone review item 15b: option B)

In CapCut the cover lifted before the ad ended. The ad's first frame showed nobody, so the check revealed it. Then two women appeared and a cover-first shroud and the ad cover came and went. Ahmed chose option B:

1. Cover the ad the moment its screen opens (unchanged).
2. Check it. With nobody to hide (no people, or only people shown after two sure answers under the current target and sensitivity), lift the cover and show the ad.
3. As soon as any person in the ad gets a hide decision, cover the whole ad again and keep it covered until the ad screen closes. A later frame that looks safe never lifts it.

- Before the first reveal, a target answer, a person still unsure after two frames, or anyone under All people flags the ad. A person seen once (for example a man with one sure answer) asks for one more frame first.
- After a reveal, any hidden person flags the ad at once, also one seen for the first time.
- While the ad shows, the shield checks it as often as Android allows (about 3 times a second), even without screen events. A shown ad gets no cover-first shroud on its changes; the fast checks cover it.
- The ad screen closes when another window comes to the front, or when the ad's window leaves Android's window list.
- Steps 1 to 3 of this record stay whenever the ad is covered: the cut-out over the close button, the X-shape check, and the edges uncover after the user's delay. Rewarded ads keep the countdown, at most 60 s.
- The back gesture keeps working. Never auto-tap.
- Consequence: between two checks of a shown ad, a person can show for up to about half a second before the cover comes back.

## Amended (2026-12-16, phone review item 18): the cover says why

A full-screen cover with no word looks like a broken phone. Every ad cover now shows a small, calm label in its middle: the shield icon and one short line, from fixed app strings (English and Arabic).

- While the first check runs: "Checking this ad…". Once a person in the ad needs hiding: "An ad is playing. It stays covered until it ends."
- A second, smaller line says how to get out: "Close button below" while the cut-out is open, "Edges open in 24 s" while the user's delay runs (it counts each second), or a rewarded ad's "Ad ends in 24 s".
- The label never sits on the cut-out: it moves just below or above it. It stays inside the cover, so never on the system bars. A cover too small for it shows the icon only.
- TalkBack reads a new label once (a polite live region). The ticking seconds are not read.

## Amended (2026-12-16, phone review item 23): an ad settles before it shows

A Vungle ad in CapCut showed for about half a second (log `phone-debug/item23-vungle-ad.txt`). It opened at 20:12:46.37 with the cover up. The check at 46.61 found nobody: it was the ad's loading frame. Option B revealed the ad. The check at 47.18 found two women (F 0.96 and 0.97) and covered it again.

- An ad stays covered for its first **2 s** and at least **3 checks**.
- It is revealed only after 3 checks in a row found nobody to hide. The last of them comes 2 s or more after the ad opened.
- A check of a blank frame is not safe. Blank means 95% of the frame sits in one band of 24 gray levels: black, white, one colour, or a small spinner on a plain background.
- A person seen once is not safe either. A blank frame or such a person starts the 3 safe checks again.
- While the ad settles, and after the reveal, the shield checks it as often as Android allows, about 3 times a second.
- The sticky rule above is unchanged: a person who needs hiding covers the ad until its screen closes.
- The label says "Checking this ad…" while the ad settles (item 18).
- Consequence: an ad with nobody in it shows about 2 s later than before.
- Consequence: an ad that stays blank stays covered. The cut-out over the close button and the open edges after the user's delay still let the user out.
- Tests replay the logged sequence in `AdCoverControllerTest` and `ShieldControllerTest`. The controller test fails on the old code.
