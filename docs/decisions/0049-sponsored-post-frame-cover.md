# 0049. Sponsored posts: cover the post, not the window

- **Status:** Accepted
- **Date:** 2026-12-17
- **Type:** Technical
- **Affects:** `core:policy` (`RiskEvaluator`, `SponsoredFrames`, `RiskEvent.TreeSnapshot`, `UiNode.isScrollable`), `feature:shield` (`ShieldController`, `PostCover`, `UiSnapshot`, `ShieldRuntime`, `OverlayScene`, `OverlayRenderer`), `docs/store/play-console.md` sections 3 and 8. Amends 0009 and 0021.

## Context

On Ahmed's phone, a Sponsored post in Facebook or Instagram covered the whole app window. The label made the risk HIGH (`SPONSORED_POST`). The shield then covered the window first, checked it, and revealed it. Ahmed wants only the ad's own frame covered. The rest of the feed must stay visible and usable.

## Decision

**Find the frame** (`SponsoredFrames`, in the one tree walk of `RiskEvaluator`):

- The walk keeps the ancestors of each node. It does not stop at the first label: it finds every label.
- The list is the nearest ancestor that Android marks scrollable.
- With no such ancestor, it is the nearest ancestor at a view that sent scroll events. The bounds must overlap by an IoU of 0.8 or more.
- The post is the label's ancestor that is a direct child of the list.
- Some feeds split one post into rows: a header, a photo, the buttons. Then the post's row has a view id.
- With an id, the frame also takes the rows after the post's row. It stops before the next row with the same id: the next post's header.
- The frame is the visible bounds of those rows. It is clipped to the draw area (the front window inside the app area) and to the list.
- No rule uses class names. View ids are only compared with each other.

**Sanity checks.** A label that fails one gets no frame:

| Check | Reason in the log |
| --- | --- |
| No list above the label | `no list` |
| The frame is narrower than 40% of the draw area | `narrow` |
| The frame is shorter than 15% of the draw area, and the list does not cut it | `short` |
| The label shows, but no part of its post does | `off screen` |
| More than 4 Sponsored posts | `too many` |
| The shield cannot follow the post's view | `no view` |

- A post the list cuts at its edge is entering or leaving. It may have any height.
- A label whose post and label are both off screen needs no cover. It raises no risk.
- If one label has no frame, the window is covered, as before. The shield leans toward hiding.

**Risk.** When every Sponsored label has a frame, the labels raise no window-wide risk. `RiskEvaluator.sponsoredFrames` gives the frames. The other triggers keep their order: a full-screen ad first, then the start of a Reel or Short.

**One cover per post** (`ShieldController`, `PostCover`):

- Each Sponsored post gets one cover over its frame. It has the cover-first look and the text "Checking this for you…" when it fits. Else it shows only the icon.
- Nothing veils the rest of the window. People elsewhere are hidden by the normal rules.
- The cover follows the post's view, as covers follow photos (decision 0039).
- The tree copy keeps each node's Android view on Android 13 and up (`SnapshotNode.handle`). So no second tree walk finds the view.
- Each round of the anchor loop reads every post's view, at most 4. The cover moves with the view.
- A side of the frame that the list cut at the tree read stays at the list's edge. So the part of the post that enters is covered too.
- A move that the list does not explain is the view changing size. The cover then covers both places.
- The post leaves the list: its cover goes.
- The view is lost while the cover is up: the cover stays where it is. The shield asks for a tree read.
- A tree read without the label: the cover goes.
- While the feed scrolls, each scroll asks for a tree read too. Trees are still read at most twice a second (decision 0029).

**Reveal: the same rule as before, per post** (decisions 0009, 0021, 0036):

- Before: a structural change raised the window cover first. The check of a capture that started after the newest change dropped it. There was no settle time and no count of safe checks.
- Now: a structural change covers every Sponsored post on screen first.
- A new post that a tree read finds is covered alone. Posts already shown stay shown.
- The check of the newest change reveals the posts. People in them keep their normal covers.
- Failed captures are retried. A cover with no check lifts after the user's close-button delay. Then nothing is covered first until a check works (decision 0036).
- A capture under a post cover never falls back to the whole display. That capture would show our cover.
- Another screen of the same app covers its posts first. Its tree read keeps them or drops them.
- Another app or a full-screen ad drops the post covers.

**Unchanged:**

- Full-screen ads cover the window (option B, decisions 0011 and 0014).
- The start of Reels and Shorts covers the window.
- "Cover every change first" (Strict everywhere) covers every change of the window.
- With `AD_COVER_ALLOWED` false, a Sponsored label stays a hint (decision 0011, amended).
- The Sponsored posts switch (decision 0047) turns the post covers off.
- Android 11 to 13 cover nothing first (decision 0005).

**Debug log** (decision 0046, tag `GhaddDebug`, only while "Help improve detection" is on):

- `sponsored frame (0,1200 1080x1000)`: the left and top, then the width and height, of each post's frame. Posts are joined by `; `. A post of more than one row adds ` rows 3`.
- `sponsored frame none: <reason>`: the window is covered instead. The reasons are in the table above.
- The same kind of line comes at most every 2 s.

**Budgets** (decision 0035): no extra tree walk. While a feed scrolls, each display frame reads at most 4 post views. Each read is one call into the app.

## Consequences

- In Facebook and Instagram, the feed around a Sponsored post stays visible and usable.
- A second Sponsored post that scrolls in stays uncovered until a tree read finds it. That takes up to about 0.5 s. Before, the window cover hid it at once. A check still hides the people in it.
- A side that the list cut stays covered to the list's edge until the next tree read. For a moment, a little of the next post is covered too.
- The tree copy keeps Android's node objects while the walk runs. It costs memory for a moment and no extra calls.
- Unit tests use trees shaped like the Facebook and Instagram feeds (`SponsoredFramesTest`, `PostCoverTest`, `ShieldControllerTest`).
- Not checked on a phone. The real trees can differ from the test trees. The debug lines show which rule applied.
- Risks on real trees:
  - A post split into rows without view ids gets the header row only. The check then says `short`, and the window is covered.
  - A row wrapped in a view without an id has the same result.
  - A label below the post's first row leaves the rows above it uncovered.
  - Before the first scroll event, a feed list that Android does not mark scrollable gives `no list`.
  - Facebook may draw a post as many list rows without ids. Then the window is covered, as before.

## Alternatives considered

- **Find the post's view with a second walk of the live tree:** it doubles the tree work per read. The task asks for no extra walk.
- **Cover from the post's top to the bottom of the list:** simpler for posts split into rows. But it covers the next posts too.
- **Keep the window cover for the time of the check only:** the feed is still unusable while it scrolls.
- **Match the class names of Facebook's and Instagram's views:** they change often. The rules must work without them.
- **Read post views in turn, 2 a round, as person covers do:** covers of large posts would trail them. A feed shows few posts at once.
