# 0014. Close button on covered ads

- **Status:** Accepted (amended 2026-12-16: a flagged ad stays covered until it closes; an ad settles for 2 s before it shows, item 23; ways out when no close button is found, item 27; the Close ad button was removed the same day; amended by 0059: a late event of a gone window does not end a covered ad; amended by 0060: the ways out on Android 11 to 13)
- **Date:** 2026-12-15
- **Type:** Technical
- **Affects:** `core:policy` (`CloseButtonFinder`, `XShapeDetector`, `AdCoverController`), `feature:shield` (`CornerGlyphSearch`, `ShieldController`, `OverlayRenderer`), `app` settings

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

## Amended (2026-12-16, phone review item 27): ways out when no close button is found

A Vungle ad in CapCut stayed covered from 21:50:13 to 21:50:54 (log `phone-debug/item27-vungle-no-x.txt`). Two women made the cover sticky. Vungle draws its X inside a web view, so the element tree had no Close node. The corner X check did not match either. The only way out was the edges, after the 30 s delay. Ahmed approved four changes.

1. **Find the X better.**
   - Every capture under an ad cover runs the X check on all four corners. Android 14+ captures the ad's window without our cover. Android 11 to 13 captures show our cover, so they are not searched.
   - Each corner area is 112 dp square. Sizes are in dp, so every phone is searched alike.
   - The check compares each pixel with the mean of its neighbourhood, at three sizes (16, 28 and 44 dp), for light and dark glyphs. Then it tests each connected shape: both diagonals full, midlines empty, thin fill, 48 gray levels of contrast. A shape that fails is tried again on its inner part, for an X joined to a ring.
   - So an X in a filled circle or a ring, a thin anti-aliased X, and an X on a photo are found. Arrows, Skip chevrons, "Skip" text, play and menu icons are not. Synthetic test patches cover each case.
   - The cut-out covers the X and the circle around it: twice the X's size. A found X stays cut out until 3 checks in a row miss it.
   - Each capture under the cover also asks for an element-tree read (still at most two a second), for Close labels inside web views.
   - While a flagged ad has no close button, it is checked once a second for its first minute, also without screen events. The X often shows only after a countdown.
   - Debug mode logs each check: `ad x tl found 0.86 (980,120 64x64) tr none 0.31 bl none - br none - | tree none`. The score is the weaker diagonal's coverage times the empty share of the midlines.
2. **Corners open after 5 s.** 5 s after the ad opened, while it is covered, a 56 dp square opens at each corner of the ad window, inside the app area (off the system bars, item 14). They stay open until the ad ends. A corner that a hidden person's cover reaches into stays closed while the person is there (lean toward hiding). Rewarded ads open their corners too.
3. **The edges still open after the user's delay.** That stays the last way out.

**No actions.** The shield never taps, types, scrolls or sends Back or Home. It performs no accessibility actions at all. The user closes the ad with the ad's own close button (the cut-out or a corner peek) or with Android's own Back.

- Consequence: about one extra capture a second while a flagged ad has no close button, for at most a minute. The corner search costs about 0.5 ms per corner on a laptop JVM; not measured on a phone yet.
- Consequence: a person who moves into an open corner shows there until the next check closes it: the next screen event, or the once-a-second check while no close button is found. The open edges after the delay had the same gap, over a larger area.
- Emulator (2026-12-16, Pixel 7 image, a test app with Vungle's activity name and a portrait): the cover and the four corners showed; the delayed unlabeled X was found 0.35 s after it appeared and cut out.
- To verify on the phone with CapCut ads.

## Amended (2026-12-16, later): the Close ad button was removed

Item 27 first added a "Close ad" button that sent Back on the user's tap, and then Home. It was built and then removed at Ahmed's request (2026-12-16). Ghadd performs no accessibility actions: no `performGlobalAction`, `performAction` or gesture. The ways out are the X cut-out, the 5 s corner peek and the edge uncover after the user's delay. The better X detector, the four-corner search and its debug log stay. This replaces the "Never auto-tap" narrowing above: the rule is back to "Ghadd never acts".

## Amended by 0059 (2026-12-20): a late window event on a cold start

On the Android 16 emulator, a cold start of a test ad app ended the ad cover after 0.3 s.

- Android sent the app's starting window (`android.widget.FrameLayout`) after the ad's own window.
- The shield took it for another window coming to the front.
- With the switch on, person covers hid the portrait a moment later. With Hide people while scrolling off, nothing did.
- Now a window event of the covered ad's app is ignored when Android no longer lists its window, and still lists the ad's.
- Another listed window of the app still ends the ad. So does the ad's window leaving the list.
- Debug log: `ad window event ignored: window <id> is gone`.
- Unit test: `ShieldControllerTest`, a late event of a window Android no longer lists.

## Amended by 0060 (2026-12-20): ways out on Android 11 to 13

- A covered ad on Android 11 to 13 is checked by one or two peeks, not by captures under the cover.
- The corner peek after 5 s, the edges after the user's delay and Android's Back work as on Android 14.
- The cut-out over a Close button from the element tree works as on Android 14.
- The X search runs on the peek frames only. Item 27's "Android 11 to 13 captures show our cover, so they are not searched" no longer holds for them.
- No once-a-second X search there: a covered ad gets no capture after its peeks.
- An ad shown after its peek follows the sticky rule above: anyone who needs hiding covers it until it ends.

## Amended (2026-12-22): both ways out are always on

The hole over the ad's X and the corner peek have no switch any more (0047, amended).
