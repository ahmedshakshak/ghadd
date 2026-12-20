# 0049. Sponsored posts: cover the post, not the window

- **Status:** Accepted (amended 2026-12-17 after phone test build 10: Instagram's rows, each post checked once, no sticky covers. Amended 2026-12-18: the ads-only mode. Amended by 0059: with Hide people while scrolling off, people are checked inside the post only)
- **Date:** 2026-12-17
- **Type:** Technical
- **Affects:** `core:policy` (`RiskEvaluator`, `SponsoredFrames`, `SponsoredLabel`, `RiskEvent.TreeSnapshot`, `UiNode.isScrollable`, `UiNode.isVisibleToUser`), `feature:shield` (`ShieldController`, `PostCover`, `PostKey`, `UiSnapshot`, `ShieldRuntime`, `OverlayScene`, `OverlayRenderer`), `docs/store/play-console.md` sections 3 and 8, `docs/testing/real-phone-test-guide.md` (S4). Amends 0009 and 0021.

## Context

On Ahmed's phone, a Sponsored post in Facebook or Instagram covered the whole app window. The label made the risk HIGH (`SPONSORED_POST`). The shield then covered the window first, checked it, and revealed it. Ahmed wants only the ad's own frame covered. The rest of the feed must stay visible and usable.

## Decision

**Find the frame** (`SponsoredFrames`, in the one tree walk of `RiskEvaluator`):

- The walk keeps the ancestors of each node. It does not stop at the first label: it finds every label.
- The list is the nearest ancestor that Android marks scrollable.
- With no such ancestor, it is the nearest ancestor at a view that sent scroll events. The bounds must overlap by an IoU of 0.8 or more.
- The label's row is its ancestor that is a direct child of the list.
- Some feeds split one post into rows: a header, the media, the buttons. Instagram's rows have no view id.
- The post's marker is the label's outermost ancestor inside its row that has a view id. The row itself counts.
- On Instagram the marker is `row_feed_profile_header`.
- With a marker, the post also takes the rows after its row. It stops before the next row that holds a view with the marker's id.
- That row is the next post's header. A post takes at most 6 rows.
- With no marker, the post is the label's row alone.
- The frame is the visible bounds of those rows. It is clipped to the draw area (the front window inside the app area) and to the list.
- No rule uses class names. View ids are only compared with each other.

**Labels off screen.** A list keeps rows that are partly on screen. Their parts off screen stay in the tree.

- A label shows when Android says the user sees it (`isVisibleToUser`). It must also lie inside the list and the draw area.
- A label that does not show still counts while a part of its post shows. Only that part is covered.
- A label that does not show, with no part of its post on screen, raises no risk and keeps no cover.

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
- If one label has no frame, the window is covered, as before. The shield leans toward hiding.

**Risk.** When every Sponsored label has a frame, the labels raise no window-wide risk. `RiskEvaluator.sponsoredFrames` gives the frames. `RiskEvaluator.sponsoredLabels` gives every label on screen, framed or not. The other triggers keep their order: a full-screen ad first, then the start of a Reel or Short.

**One cover per post** (`ShieldController`, `PostCover`):

- Each Sponsored post gets one cover over its frame. It has the cover-first look and the text "Checking this for you…" when it fits. Else it shows only the icon.
- Nothing veils the rest of the window. People elsewhere are hidden by the normal rules.
- The cover follows the post's view, as covers follow photos (decision 0039).
- That view is the post's largest row on screen. It is the last part of the post to leave the list.
- The tree copy keeps each node's Android view on Android 13 and up (`SnapshotNode.handle`). So no second tree walk finds the view.
- Each round of the anchor loop reads every post's view, at most 4. The cover moves with the view.
- A side of the frame that the list cut at the tree read stays at the list's edge. So the part of the post that enters is covered too.
- A move that the list does not explain is the view changing size. The cover then covers both places.
- The post leaves the list: its cover goes in the same display frame.
- The view goes from the list's edge: the post left with it, so its cover goes at once.
- The view is lost inside the list while the cover is up: the cover stays where it is. The shield asks for a tree read.
- A tree read without the label: the cover goes.
- While a Sponsored post is on screen, each scroll asks for a tree read too. Trees are still read at most twice a second (decision 0029).

**Tell posts apart** (`PostKey`):

- A post's key is its label's view and the sponsor's name.
- The sponsor's name is the first text in the post's header that is no label. With no such text, the first such description.
- The header is the marker's view, else the label's row. With no list, it is the label's parent.
- A list reuses its row views for other posts. The label's view alone cannot tell them apart. The sponsor's name can.
- The label's view tells apart two posts of one sponsor on screen at once.
- A post with neither part has no key. Each structural change then covers it again, as in the first version.

**Check each post once** (decisions 0009, 0021, 0036):

- A tree read finds a new post. Its cover goes up at once.
- The check of the first capture that started after that reveals it. It does not wait for the feed to stop.
- A post that a check saw is checked. Scrolls, structural changes and other screens of the app do not cover it again.
- People in a checked post are hidden by the normal person covers.
- A list row reused for another sponsor is a new post. It is covered first.
- A checked post off screen for more than 3 s is forgotten. Back on screen, it is a new post.
- Another app, a pause, or Hide people switched off forgets every post.
- With no frame, the window is covered instead. The first check after it rose reveals it, also while the screen keeps changing.
- After that check, the same posts do not cover the window again. A new post does.
- Failed captures are retried. A cover with no check lifts after the user's close-button delay (decision 0036).
- Then nothing is covered first until a check works. A lifted cover marks no post as checked.
- A capture under a post cover never falls back to the whole display. That capture would show our cover.
- A full-screen ad drops the post covers. Their posts are found again when it ends.

**Unchanged:**

- Full-screen ads cover the window (option B, decisions 0011 and 0014).
- The start of Reels and Shorts covers the window, and waits for the check of the newest change.
- "Cover every change first" (Strict everywhere) covers every change of the window.
- With `AD_COVER_ALLOWED` false, a Sponsored label stays a hint (decision 0011, amended).
- The Sponsored posts switch (decision 0047) turns the post covers off.
- Android 11 to 13 cover nothing first (decision 0005).

**Debug log** (decision 0046, tag `GhaddDebug`, only while "Help improve detection" is on):

- `sponsored frame (0,1200 1080x1000)`: the left and top, then the width and height, of each post's frame. Posts are joined by `; `. A post of more than one row adds ` rows 3`.
- `sponsored frame none: <reason>`: the window is covered instead. The reasons are in the table above.
- The same kind of line comes at most every 2 s.
- `sponsored chain <reason> "<label>": …`: the label's ancestors from the list down, then the list's rows, at most 12.
- Per node, the chain names its index in its parent, view id, class and bounds. It adds `scroll` and `unseen` where they apply.
- Per row, it names the view id and bounds. The chain holds no text but the label. It comes at most every 2 s.
- `sponsored post covered: <key>` and `sponsored post revealed: <key>`: a post's key when its cover first goes up, and when a check reveals it.
- `sponsored window covered: <keys>` and `sponsored window revealed: <keys>`: the same, for the window cover.
- A key is two hashes: the label's view, then the sponsor's name. `-` marks a part that is unknown. The log holds no names.

**Budgets** (decision 0035): no extra tree walk. Finding a post's rows and its sponsor reads at most 200 nodes per row, in at most 6 rows. While a feed scrolls, each display frame reads at most 4 post views. Each read is one call into the app.

## Consequences

- In Facebook and Instagram, the feed around a Sponsored post stays visible and usable.
- A post is covered for about one capture, 200 to 400 ms. A capture that started before the tree read found the post does not count. The post then waits for the next one.
- A post revealed while partly on screen stays revealed. Its rest scrolls in without a cover first. Normal checks hide the people in it.
- A post flung past before its first check loses its cover when it leaves. It was never checked.
- A second Sponsored post that scrolls in stays uncovered until a tree read finds it. That takes up to about 0.5 s.
- A side that the list cut stays covered to the list's edge until the next tree read. For a moment, a little of the next post is covered too.
- The tree copy keeps Android's node objects while the walk runs. It costs memory for a moment and no extra calls.
- Unit tests use trees shaped like the Facebook feed and like Instagram's real view hierarchy (`SponsoredFramesTest`, `PostCoverTest`, `ShieldControllerTest`).
- Risks on real trees:
  - A label below the post's first row leaves the rows above it uncovered.
  - Before the first scroll event, a feed list that Android does not mark scrollable gives `no list`.
  - Facebook may draw a post as many list rows without ids. Then the window is covered, as before. The chain line shows its tree.
  - A sponsor's first text that changes on screen, such as a timer, gives the post a new key. It is then covered again.

## Alternatives considered

- **Find the post's view with a second walk of the live tree:** it doubles the tree work per read. The task asks for no extra walk.
- **Cover from the post's top to the bottom of the list:** simpler for posts split into rows. But it covers the next posts too.
- **Keep the window cover for the time of the check only:** the feed is still unusable while it scrolls.
- **Match the class names of Facebook's and Instagram's views:** they change often. The rules must work without them.
- **Read post views in turn, 2 a round, as person covers do:** covers of large posts would trail them. A feed shows few posts at once.
- **Group rows by an id on the row itself (first version):** Instagram's rows have no ids. Every frame was the 137 px header, so it failed as `short`.
- **Reveal on the check of the newest change only (first version):** while the feed scrolls, that check never comes.
- **Cover every post again on each structural change (first version):** the cover came back on every scroll.
- **Key a post by its label's view only:** a reused row shows another ad behind the same view.
- **Key a post by its position:** it changes on every scroll.
- **Reveal a post only when its check finds nobody in it:** a post with a person would stay covered. Person covers already hide them.
- **Forget a post as soon as a tree read misses it:** a post scrolled out and back at once would be covered again.

## Amended 2026-12-17: phone test build 10

Ahmed scrolled Instagram for 3 minutes. He said most of the screen was covered whenever an ad was on.

- `sponsored frame none: short` came 34 times. The whole window was covered in 185 captures. Post covers ran in only 40.
- Every frame found touched a list edge. A post fully inside the list always failed as `short`.
- Instagram's view hierarchy showed why. A photo post is a header row, a photo row, a buttons row, and sometimes a 31 px row.
- A video post is one row with the video and the header, then a buttons row. The rows have no view id.
- A revealed post was covered again on the next structural change, often in under 1 s.
- While the feed scrolled, no check was of the newest change, so the cover stayed. The window cover did the same.
- Rows partly on screen kept their headers in the tree, far above the screen. Their labels kept the risk HIGH.

This amendment changes the grouping, the reveal rule and the off-screen rules above. It adds post keys and the chain line.

## Amended 2026-12-18: the ads-only mode

Ahmed's report (Play build, Android 17): with Hide people off and Cover full-screen ads on, no Sponsored post was covered. Frames and post covers ran only with Hide people on, in "Cover risky moments first".

- In the ads-only mode the post covers run in every mode (decision 0047, amended 2026-12-18).
- Nothing checks a post then. No capture reveals it, and no deadline lifts it. The cover stays while the post shows.
- The cover follows the post's view, as above. Scrolls read the post views and ask for tree reads, at most twice a second.
- Scroll events also name the list for `SponsoredFrames`, as with Hide people on.
- The cover goes when the post leaves the list or its label goes. A post back on screen is covered again.
- A label without a frame covers nothing. The window cover would block the feed, and no check could reveal it.
- The debug log still says `sponsored frame none: <reason>` and `sponsored post covered: <key>`.
- The cover says "Sponsored post covered", not "Checking this for you…".
- "Hide people switched off forgets every post" still holds. The next tree read then covers each post again.
- A capture under a full-screen ad cover looks only for the X. It marks no post as checked.
- Unit tests: `SponsoredFramesTest`, `RiskEvaluatorTest`, `ShieldControllerTest`.

## Amended by 0059 (2026-12-20): Hide people while scrolling off

The ads-only amendment of 2026-12-18 is replaced. With "Hide people while scrolling" off, a Sponsored post is a special case in Cover risky moments first.

- The post is covered first at its frame and checked, as with the switch on. "Checking this for you…" shows on it.
- Only people mostly inside a post's frame are checked: half their box or more. People in the rest of the feed are not.
- A checked post stays in the shield's list, shown, so its frame follows the feed. Back on screen, it asks for a capture.
- A label with no frame covers the window first and checks it, as with the switch on. The whole window is checked while the label shows.
- In Blur after it shows and Cover every change first, a Sponsored post is no special case with the switch off.
- The "Sponsored post covered" label is gone.
- Unit tests: `SponsoredFramesTest`, `FrameAnalyzerTest`, `ShieldControllerTest`.
