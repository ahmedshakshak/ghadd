# 0039. Shield overlays after motion, screenshot mapping and stage timings

- **Status:** Accepted (amended 2026-12-16 after the final emulator run: system UI in front, patch margin; amended by phone review items 14 and 16: system bars, covers that follow scrolling; amended by items 19, 22 and 24: covers follow scrolling in every app; amended by 0061: blurred covers move their blur with them; amended 2026-12-21: a person's cover stays inside their photo or video; then cover box tuning: split, giant weak boxes, trailing edge; amended 2026-12-22: a missed person is followed by their picture)
- **Date:** 2026-12-16
- **Type:** Technical
- **Affects:** `feature:shield` (`ShieldController`, `CaptureScheduler`, `FrameAnalyzer`, `FrameMotion`, `FrameMemory`, `CaptureGeometry`, `FrameReader`, `ShieldRuntime`, `ShieldMetrics`, `ShieldWindows`, `OverlayLayout`, `ViewAnchors`, `ScrollPredictor`, `ImageShift`, `CaptureLog`, `PersonClip`, `accessibility_service_config.xml`), `core:policy` (`Tracker`), `core:detection` (`TensorRunner`, `Preprocessor`, `PersonDetector`), `app` (Diagnostics). Amends 0029.

## Context

The emulator report (`docs/testing/2026-12-16-emulator-shield.md`) found five bugs. A and B: blur patches and covers stayed where a photo used to be after a scroll, for 17 s and more. C: time to cover was 2 to 3 times over the 0035 budgets. D: patches drew over the status bar. E: boxes were about 10 px off. Causes: the tracker kept missed people at their old place and no capture followed; window bounds were cached from Chrome's opening animation; patches were clipped to the screen, not the window; the detector ran on the emulator's slow GPU path.

## Decision

**Motion** (decision 0029 said known scrolls move patches; this extends it):

- Known scroll deltas move patches at once, and the analyzer gets the content motion since the last analyzed frame. The tracker moves its tracks with it and drops tracks pushed off the screen.
- A scroll with no distance waits 100 ms for a known scroll of the same view. Chrome sends both: the WebView without a distance, a content view with one. Such views are remembered per app.
- Still unknown: blur patches in that view go at once (they show old pixels); covers stay until the next check.
- A move of a third of the view or more, or an unknown move, drops tracks missed in the last frame and releases held boxes (Android 11 to 13).
- A person the detector missed keeps the cover for one frame, unconfirmed, only when no move was reported and the pixels under the box changed by at most 10 gray levels on average. Scroll events lag the pixels, so "no move reported" alone is not enough.
- An unconfirmed cover asks for a confirming capture. Without one, it goes after **1 s**.
- After a change, boxes go when no capture starts for **1.5 s**. Failed captures are retried until then.

**Captures** (amends 0029):

- A scroll owes a settle capture at least **300 ms** after its last event. A fling keeps moving without events.
- A burst of changes is captured at most **160 ms** after its first change (was 340 ms). A long scroll is then captured every 340 ms, the Android limit.

**Mapping:**

- Window bounds are read for every capture, never cached across captures.
- `CaptureGeometry` places a window screenshot so that the window contains its visible bounds and lies on the screen. The buffer is the whole window surface; Android's bounds can be smaller or stale.
- Patches are clipped to the front window's bounds, so they never cover the status bar.
- The frame scale comes from the long side of the screenshot.

**Latency:**

- `ShieldMetrics` adds stages with no budget: screenshot, frame scaling, detector input, detector, classifier per crop, overlay update. Diagnostics shows them. Budgets stay as in 0035.
- Each model runs on the faster of GPU and CPU, timed on a blank input when the models open. The GPU keeps ties up to 1.2 times the CPU time.
- An identical frame reuses the last detections and answers.
- A track classified at 0.95 or more is classified again only when its box grows or shrinks 1.5 times.
- The float32 detector input is filled through per-channel lookup tables. A test pins it to the general path.

## Consequences

- On the emulator, capture to result went from p50 301 / p95 428 ms to p50 61 / p95 152 ms. The detector went from 234 ms (320 px, GPU path) to 12 ms (384 px, CPU).
- Cover after check went from p50 731 / p95 827 ms to p50 452 / p95 544 ms. It stays over 400 ms while scrolling: the oldest unchecked event waits up to 340 ms for the next allowed screenshot. The 0035 budget assumes a free capture slot.
- During a fast fling, covers can lag the photo by a few hundred pixels until the next result. Chrome's scroll events arrive in batches about 100 ms apart.
- A person the detector misses after a scroll is uncovered until it finds them again. Before, a stale box often covered them by chance, and text by mistake.
- Opening the models takes up to about one second longer on a slow GPU, once per service start.
- Debug logs (`adb shell setprop log.tag.GhaddShield DEBUG`) print capture geometry, scroll deltas, each analysis and a metric summary every 20 captures.

## Alternatives considered

- **Draw no missed person at all:** a detector flicker on a still screen would show the person until the next change.
- **Keep missed people while the motion is known:** on the emulator they drew a second cover over text during flings.
- **Estimate motion from the frames:** more exact than events, but more code; left for later if real phones still show lag.
- **Scale the screenshot straight to the detector input on the GPU:** one bilinear step from 2,264 to 384 px aliases without mipmaps, and the classifier still needs the 1,024 px frame. The CPU letterbox now costs 1 ms p50.
- **Always prefer the GPU (0029):** on the emulator its path ran the int8 detector about 40 times slower than XNNPACK (221 ms against 5 ms at load).

## Amended (2026-12-16, final emulator run)

`docs/testing/2026-12-16-emulator-final.md` found two more bugs. A: with the notification shade down over Chrome, the cover stayed on top of the shade for 9 s and more and hid its buttons. B: a 23 px sliver of a portrait showed above its cover.

- **Never draw over system UI.** The shield also listens for window list changes (`typeWindowsChanged`). When a System UI window over half the screen is the top window above every app window (the shade, quick settings, the lock screen, the power menu), or a keyboard over half the screen is, the overlay draws nothing at once. Nothing is captured or checked under it. Boxes and tracks stay.
- When the app is in front again, its covers come back at once (decision 0006) and a capture confirms them. The return counts as a change, so the 1.5 s rule above still applies.
- Another app's full-screen overlay does not count. It must not switch the shield off.
- **Margin.** Every hide box grows by 10% of its size on each side, and by at least 8 px, inside the captured window. This holds for blur and cover. It replaces the 6% of decision 0029. Detector boxes often start below the top of the head.
- Consequences: while the user pulls the shade, the part of the app below it shows uncovered for a moment, because Android lists the shade window as full screen. A cover can still overlap a keyboard under half the screen, a heads-up notification or another small system window. Covers hide a little more of the page around a person.

## Amended (2026-12-16, phone review item 14): never over the system bars

On the phone, a full-screen cover also hid the status bar and the 3 navigation buttons. Ahmed confirmed twice: by default no cover goes over them.

- The **app area** is the screen minus the status bar and the navigation bar: the 3 buttons, or the gesture handle area. It comes from `WindowMetrics` insets for the system bars, ignoring whether they show (`getInsetsIgnoringVisibility`). So it holds in portrait and landscape, and when an ad hides the bars.
- `ShieldController.render` clips everything in one place. Patches and developer marks stay inside the front window and the app area. A shroud (cover-first, ad, protected screen) covers the app area. The edges an ad uncovers after the delay are measured from the app area.
- A shroud no longer uses the window's bounds: Android can report a smaller window during an opening animation (bug E above), and a shroud goes up on the window event, in that animation. In split screen a shroud now also covers the other app until the check.
- The runtime reads the screen and the app area together, in one call. It reads them again after a capture starts, a window change or a windows change, and at least once a second.
- Tests use a Galaxy S942B-like screen (1080 x 2340, status bar 0 to 110, 3 buttons 126 px, also in landscape) and the Pixel 7 emulator (1080 x 2400, status bar 136).

## Amended (2026-12-16, phone review item 16): covers that follow scrolling

On the phone, women in Facebook's feed showed while scrolling. Captures come about every 343 ms (Android's limit). Facebook's list reports scrolls with no distance: `onScrollChanged(0, 0, 0, 0)` gives the event a move of (0, 0). The shield took that as "no move", so covers stayed where the photo was, and new people entered uncovered until the next check.

**A scroll that reports (0, 0) has an unknown distance.** Unknown scrolls follow the rules above, but the views on screen now measure them.

**Covers follow views** (`ViewAnchors.kt`, `ShieldController`):

- After a check, each hidden person without one gets an **anchor**: the smallest visible image or video view, or list item, that holds at least 60% of the person's box and is under 90% of the window. One bounded walk (400 nodes) finds all of them on an anchor thread. It reads only subtrees that touch the boxes.
- The shield keeps the node to refresh it, never its old data. A view that is not found is not looked for again for that person in this window. At most 8 anchors.
- On each scroll or content change, at most 20 times a second, the anchor thread refreshes at most 4 anchors, the others in turn. One loop serves a burst of events: no tree walk and no new coroutine per event.
- Android reports visible bounds. A view cut by its list shrinks on that side, and that side does not move. So the side that moved the most gives the move. The cover is clipped on the cut side.
- While measuring, a cover moves with its own view. A cover whose view was not read in this round, and a cover with no view, moves with the median move of the views read in the same list.
- A view that is gone, off the screen, of another class, or that jumped more than half the screen in one round (a reused list item) loses its cover at once. A capture is asked for.
- Covers follow their views only while a scroll with no distance is measured. A scroll with a known distance moves covers by that distance, as before; a view read then only says whether it is still there. Chrome updates its views' bounds late: on the emulator, covers that followed Chrome's views trailed the photos during a drag.
- With no anchored cover in the list, one child of the scrolled list (the probe) measures the scroll.
- A measured scroll counts as a known move for 500 ms after its last event: the tracker shifts its tracks, and boxes from a check still running move with the content.

**The entering strip is veiled:**

- While the list scrolls, a veil hides the band of new content at its leading edge: content moving up enters at the bottom. Its height is the move since the capture of the last check started, measured by event distances or by the anchors.
- A check removes what its capture saw. When the scroll stops, the settle capture's check removes the rest.
- The veil is the cover's slate at 90%: a faint shadow of the motion shows, no detail.

**Fallback when nothing measures the move** (no views, custom drawing):

- The unknown scroll waits up to 3 more grace periods of 100 ms while an anchor read is running.
- Then covers and blur patches in that list stay (before: blur patches went). A veil hides the whole list until the check of a capture that started after the last scroll event.
- With no cover in the list, a fixed band of 25% of the list veils both ends of its long side instead.

**Measured:** `MotionStats` counts covers moved by anchors, covers dropped, and veils with their total time. The runtime logs it with the metric summary (`adb shell setprop log.tag.GhaddShield DEBUG`). Each `GhaddDebug` capture line and report entry adds "anchored N veils M" when there are some. The Diagnostics screen does not show `MotionStats` yet: that is an `app` change left for later.

**Consequences:**

- On a list with readable views, a cover stays on its photo while it scrolls, about 50 ms behind, and new content shows only under the veil until a check.
- Each refresh is one call into the app's process per view. Up to 100 a second while scrolling, against the app's main thread. Not measured on the phone yet.
- A view that loses its node in a content change (a photo replaced by a video) loses its cover until the next check, about 0.5 s.
- Lists with custom drawing are veiled whole while they scroll.

## Amended (2026-12-16, phone review items 19, 22 and 24): covers follow scrolling in every app

On the phone, Facebook covers stayed at the old place while the feed scrolled, then jumped. In 110 of 167 captures no view held a cover ("anchored 0"), and Facebook reports no scroll distance. So nothing moved the covers between captures, about 340 ms apart. Ahmed: this must work in every app that scrolls. On the emulator, Chrome covers also trailed the photos during a fling (item 19).

Three layers now move covers between captures. None depends on one app.

**Layer 1: any view that moves with the content** (`ViewAnchors.kt`):

- A cover follows the smallest visible view that holds at least 60% of its box and is under 90% of the window, whatever its class: a photo, a list row, a post, a plain view group. This replaces "photo, video or list item" of item 16.
- The view must move with the content: it lies inside a scrolling view, at any depth, or it is a photo or video. The scrolling view itself never carries a cover: its bounds stay while its content moves.
- A view that sent scroll events counts as scrolling, also when the app does not mark it so.
- The walk reads at most 400 nodes, 64 levels deep (was 40).
- A miss has a reason: no tree, walk budget, no view holds the box, or only views that do not move hold it. Debug mode logs it with the closest view's class and size ("no view #12 FIXED_ONLY (android.webkit.WebView 77% scrolls)").
- A cover whose view is gone, scrolled off or reused stays. It moves with the other views of the list, or by the prediction, and a check is asked for. This replaces "loses its cover at once" of item 16: lean toward hiding.

**Layer 2: views read once per display frame** (`ShieldController`, `FramePacer`):

- While a list scrolls (a scroll event in the last 300 ms), a `Choreographer` frame callback runs, up to 60 times a second. It drops to 30 when one frame's work costs over 8 ms on average. It stops when the scroll has stopped and nothing is left to move.
- Each frame reads at most 2 views; the others move with the median move of the views read. This replaces the 20-a-second loop of item 16.
- With a known scroll distance, views only say they are still there, at most 20 times a second.
- A list with no child to probe is not asked again for 500 ms.

**Layer 3: the scroll measured on the frames, and covers predicted** (`ImageShift.kt`, `ScrollPredictor.kt`):

- When a scroll came with no known distance, the analyzer compares the frame with the one before, of the same window. It averages each row's gray level inside the scrolled view, and finds the shift that fits best (a coarse search on profiles 4 times shorter, then a fine one, then a sub-pixel step). Columns, after the vertical move, give a sideways move.
- The shift is used only when it is clear: enough texture, one best match well below any other (a list of equal rows matches many shifts), and a small difference. Frames with our own covers in them (Android 11 to 13) are not compared.
- A clear shift turns an unknown move into a known one for the tracker, so tracks and their votes follow the content.
- The shift, over the time between the two screenshots, gives the velocity. Two scroll distances in a row give it too, by their event times. A view that reports distances never takes the velocity from the frames.
- Between measurements, covers move at that velocity. The move is held for 130 ms after the last scroll event, then fades out (time constant 60 ms). It stays under 75% of the list.
- A predicted cover stretches back to where it came from by the move since the last scroll event, and reaches 40 ms of motion ahead. A list that stops sends no more events: the cover then still holds the photo. Both at most the cover's own size. The cover is clipped to its list.
- Views read in the last 50 ms pause the prediction: they measure the move themselves.
- A scroll distance arrives 50 to 230 ms after its event time (Chrome, YouTube on the emulator). It reports the move since the event before it. After a check, distances count from their event times, so the part the screenshot already shows is not added twice.
- With no velocity yet and no view, covers in the scrolled list grow along it, both ways, as fast as a calm scroll (0.6 px per ms since the scroll began), up to 60% of their size.

**Veils** (item 22, Ahmed): the entering-strip veil and the whole-list veil show only in **Strict everywhere**. In Smart Strict and Blur there is no veil; covers follow by the three layers.

**Measured** (`MotionStats`, Diagnostics "Covers while scrolling", `GhaddDebug` "follow"):

- The **lag**: how far a photo stuck out of its cover when a screenshot was taken during a scroll. The check gives where the photo was; the cover drawn at that moment is compared. 0 means covered.
- Per check, what had moved each cover: its view, a scroll distance, the prediction, or nothing.
- Frame updates per second and the cost of one update. Frame shifts measured, clear ones, and their cost. Views found and missed.
- Two adb switches measure each layer on a test phone: `setprop log.tag.GhaddMotionBaseline DEBUG` (item 16 alone: 20 reads a second, no prediction) and `setprop log.tag.GhaddMotionFramesOnly DEBUG` (no distances, no views: only the frames measure).

**Consequences** (emulator, Pixel-like 1080 x 2400, apk debug test build, 9 gestures per run: slow drags, flings, a fling back):

| App | How it moves covers | Lag before: mean, p50, p95 | Lag after: mean, p50, p95 |
| --- | --- | --- | --- |
| Chrome, Commons portraits | scroll distances | 46, 39, 145 px (65 samples) | 11, 0, 70 px (110) |
| Chrome with only the frames (like Facebook) | frame shift | 137, 98, 611 px (57) | 73, 0, 536 px (99) |
| YouTube search results | scroll distances, views | 52, 28, 180 px (9) | 12, 0, 63 px (21) |

- During a steady drag the lag is 0 at most checks. The remaining tail is the first capture of a fast fling (2,500 to 5,000 px/s): no velocity exists yet, and the content moves more than a cover's size between two screenshots.
- Frame updates ran 30 to 44 times a second on the emulator; one update costs p50 6 to 19 µs, p95 0.2 to 1.6 ms. Reading a view costs 1 to 57 ms on the emulator (YouTube is slow); this is one call into the app per view.
- The frame shift costs p50 4 to 6 ms per check on the inference thread.
- Covers are taller while they move: up to twice their size at the end of a fast scroll, until the settle check.
- Chrome's web views were not found as anchors on the emulator: only Chrome's `WebView` and its frame held the boxes. Chrome covers follow the scroll distances.
- Not measured on the phone yet: Facebook's tree with the new rule, and the cost of per-frame view reads there.


## Amended by 0061 (2026-12-21): blurred covers and motion

- Covers still follow motion in the overlay window, frame by frame. Nothing here changes.
- A person's blur moves with its cover: by known distances, by anchors and by the predictor.
- A Sponsored post cover's blur moves with the post since the capture it was cut from.
- A window cover does not move. Its blur waits for the next check.
- Veils stay 90% slate, so the motion of unchecked content still shows.

## Amended (2026-12-21): a person's cover stays inside their photo or video

**Bug.** Galaxy S26, Facebook. A close-up selfie video of a woman filled the screen's width. The detector returned two boxes:

- Her head and shoulders: (35, 290) to (955, 1072). Score 0.25 to 0.50, missing from 2 of 7 captures.
- From the top of the video to the navigation bar: (7, 290) to (1074, 2323). Score 0.72 to 0.89, in all 7 captures.

NMS kept both: the small box is about a third of the big one. The face path found her face in the big box (F 0.97). It was hidden for good. The whole app area was covered for about 2 s.

**Root cause.**

- YOLO11n carries a body below a close-up face. The big box ran through the caption, the buttons and the navigation bar.
- Nothing kept a cover inside the picture the person is in. The margin then added 10% more on each side: 203 px here.
- Dropping the big box is not safe. In 2 of the 7 captures it was the only box.

**Rule** (`PersonClip`, `ShieldController.render`):

- A person cannot reach past the photo or video they are in. Each person's cover, with its margin, is clipped to that view.
- The media view is the smallest visible view that shows a photo or video and holds the person.
- It must hold half the person's box or more, and 80% of the face when one is known.
- A view shows a photo or video by its class: image, video, texture or surface view, or a web image.
- A content description with "image", "photo", "picture", "video", «صورة» or «فيديو» counts too.
- Size alone never counts. A clear view over part of a picture would cut the person.
- Android gives visible bounds. A side of the view at the edge of its list or window may be cut there. That side limits nothing.
- With no media view, the face limits the cover: 13 face heights below the face, 4.5 face widths beside it. Nothing limits it above.
- The face is the track's last usable face. It keeps its place in the box as the box moves and grows.
- A limit only shrinks a cover. It never removes a cover, and never cuts the face box plus its margin.
- A limit that misses the cover leaves the cover whole.
- Window covers do not change: risky moments, ads, Reels, protected screens, Sponsored post frames and veils.

**Face factors.** Ahmed approved about 3 face heights below and 1 face width beside. Real crops refute both:

| Debug reports with a usable face (S26 2026-12-21, A13 2026-12-18) | People | Over 3 face heights below | Over 1 face width beside | Most below | Most beside |
| --- | --- | --- | --- | --- | --- |
| Instagram and Facebook feeds and Reels | 155 | 32% | 51% | 11.7 | 4.2 |

- Standing people reach about 12 face heights below their face. A limit of 3 would show their legs.
- 13 and 4.5 cut no real crop. They only cut boxes carried far past any body.
- They do not help the Facebook case. Its big box ends 2 face heights below the face. The media view fixes it.

**When the tree is read:**

- The item 24 anchor walk finds the media view in the same pass. It reads no extra nodes. The content description is a local field of a node already read.
- The walk runs after a check, for covers not looked up yet. A cover with no view found gets one more look after each scroll.
- A media view counts only on a still screen. No scroll event came since the check's capture, nor in the 300 ms before it, and no prediction moves covers.
- A fling moves on after its last event, and Chrome reports bounds late. A clip from moving bounds could show part of a person.
- A cover is drawn whole first. It shrinks when the walk finds its view.
- After each still check, each clipped cover's view is read again. That is one call into the app per clipped cover.
- A view that is gone, or no longer holds the box and face, leaves the cover whole. It is looked up again after the next still check.
- Display frames read nothing new.

**Motion.**

- The media view's bounds and the face move with their cover: by known distances, anchors and the median move of a list.
- The prediction stretches them as it stretches the cover.
- While the content moves, a cover can trail or lead its photo. The margin hides that. So the photo's limit keeps the cover's margin then.
- Moving means a scroll event in the last 300 ms, a prediction still moving, or a scroll nothing measured. When it ends, the covers are drawn again, tight.
- The first emulator build clipped moving covers tight. During a slow drag a cover led its photo, and 130 px of the photo showed below it.

**Covers over the text above a post while scrolling.** Ahmed saw this in feeds. There are three causes:

1. The margin. A box that starts at a photo's top reaches 10% of its height above the photo. Fixed at rest: the clip cuts it at the photo's edge. Not fixed while the list moves: the margin stays, to hide a cover that trails or leads.
2. A box that reaches past its picture, as in the Facebook case. Fixed. While the list moves the cover reaches only the margin past the picture.
3. Motion. A predicted cover reaches 40 ms of motion ahead, and stretches back to where it came from. After a scroll nothing measured, covers grow along the list both ways, up to 60% of their size. Their limits stretch with them. Not fixed: the cover leans toward hiding while its place is unknown. A cover that trails its photo is not fixed either.

Emulator check (Pixel-like 1080 x 2400, Android 16, apk debug test build, Smart Strict, solid covers, Women). Chrome showed a local page: 7 Commons portraits at 78% of the width, a line of text right above and below each. YouTube showed search results.

- At rest, every cover stayed inside its photo. Logcat said `clipped #1 media 77%`. The installed 1.0.1 build spilled 70 px past each side, over the line below the photo.
- A photo entering at the bottom got a limit with an open bottom. After a drag up, the part below the old edge stayed covered.
- During a drag the covers kept their margin, over the line above the photo, as in 1.0.1.
- Once, with the margin kept, a cover led its photo during a slow drag. About 300 px of the photo's lower part showed. That is the motion layer, not the clip. It is not fixed.
- In YouTube results, the thumbnails limited the covers. A person the detector missed stayed uncovered, as before.
- No real Facebook or Instagram tree was read: neither app is on the emulator.

**Debug reports** (decision 0046): each hidden person gets `clip`: `by` (`media`, `face` or `none`), `areaBefore` and `areaAfter`. The logcat capture line adds `clipped #98 media 64%`: the share of the area kept.

**Consequences:**

- Facebook fixture: the big box's cover was the whole app area, 1080 x 2104. It is now the video, 1080 x 1350: 64%. The head cover loses only its 78 px margin over the post header.
- The fixture assumes a 4:5 video below a 175 px header. No real Facebook tree was read for this case.
- If Facebook draws its video in a view the walk does not know, the cover stays as before.
- Photos drawn without views, or without a class or description that marks them, keep today's covers.
- A person found during a scroll keeps a whole cover until the settle check.
- The cost of the extra view reads was not measured on a phone.
- Tests: `PersonClipTest`, `ViewAnchorsTest`, `FacePathTest`, `ShieldControllerTest` ("facebook selfie").

## Amended (2026-12-21, later): cover box tuning

Ahmed approved three fixes the same day. They build on the clip above.

**Evidence.** Galaxy S26, Facebook, 13:37:56 to 13:38:04 (debug captures 415 to 430).

- The detector returned one box from a man's video at the top, through the next post's header, into its photo.
- The box was about (7, 129) to (1075, 2246) on a 1080 x 2340 screen: 89% of the screen.
- It came in 12 captures. Its score was 0.28 to 0.31 in 6, 0.43 to 0.47 in 3, and 0.54 to 0.74 in 3.
- The detector's threshold is 0.25.
- Once (#255) it stayed NOT_SURE_YET and covered almost the whole app area for 1.5 s.
- No single media view held half of the box and the face. So the clip did nothing (`clip by: none`).
- While scrolling, Ahmed saw a photo's cover over the comments and shares row below the photo.

**Rule 1: split a box that spans several pictures** (`PersonClip.parts`, `PersonClip.cover`, `ShieldController.render`).

- A real person cannot stand across two posts.
- A part is a photo or video view that holds at least 15% of the box (`PART_MIN_BOX`).
- The view that holds the face is a part too, however little of the box it holds.
- Two views whose shares of the box overlap more than 25% (`PART_MAX_OVERLAP`) are one picture. The larger share counts.
- At most 4 parts (`MAX_PARTS`).
- With two parts or more, the person gets one cover per part: the cover with its margin, cut to that picture.
- Nothing between the pictures is covered: headers, captions, buttons.
- The face box plus its margin stays covered. A face on no picture keeps its own cover.
- A part that meets no picture is dropped only when another part exists. A cover is never dropped this way.
- The split only changes what is drawn. The person's votes stay as they are.
- The item 24 walk finds the parts in the same pass (`AnchorFinder`). It reads no extra nodes.
- The walk keeps up to 8 candidate views per box (`MAX_PART_CANDIDATES`).
- After each still check, each part's view is read again, as a clipped cover's view is.
- A split stays only while every picture is there and still a part. Else the cover is whole again until the next still check.

**Rule 2: a giant weak box over several pictures gets no cover** (`GiantBoxes`, `FrameAnalyzer`, `PersonClip.cover`).

- A giant weak box covers over 60% of the screen's area (`MIN_SCREEN_SHARE`) and scores under 0.5 (`MIN_SCORE`).
- `FrameAnalyzer` marks it, after the detector. The detector does not know the screen.
- It is tracked, classified and votes as any box.
- When rule 1 finds it on two or more pictures, it gets no cover at all. It does not get one cover per part.
- A known face keeps its own cover: the face box plus its margin. Not when another cover already holds it.
- On one picture, or with no picture found, it is kept and clipped as usual.
- Like any split, this waits for the walk after the check. Until then the cover is whole.
- In the S26 and A13 reports, giant boxes alone in a frame scored 0.71 to 0.95.
- The first version dropped giant weak boxes before the tracker. Ahmed changed it the same day (see Instagram below).

**Rule 3: trim the trailing edge while scrolling** (`PersonClip.cover`, `ShieldController.direction`).

- While the content moves one known way, the cover keeps its margin only on the edge the content moves toward.
- For a feed scrolling up, that is the top edge. The bottom is the trailing edge.
- The trailing edge ends at the media view's moved bounds, or at the box's own edge with no media view.
- The side edges keep their margin.
- The direction comes from the last measured move of this scroll: a distance, the views, or a clear frame shift.
- A new scroll, 400 ms or more after the last event (`ScrollPredictor.QUIET_MILLIS`), forgets it.
- Unknown direction keeps today's margins. That is a scroll nothing measured, or none measured yet.
- The prediction also keeps today's margins. A predicted cover can lead its photo: the photo's trailing part then shows.

**The s04 leak was the trailing edge.** In `s04-slow-5.png` the page moved up. The cover's top was 53 px above the photo's top. Its bottom was 135 px above the photo's bottom. The cover led its photo, so the trailing edge showed the photo. So a trailing edge clipped tight is not safe when the cover leads. The leading edge kept its margin.

**Emulator check** (Pixel-like 1080 x 2400, Android 16, apk debug test build, Smart Strict, solid covers, Women; Chrome on the local page of 7 portraits).

- At rest the cover stayed inside its photo: `clipped #1 media 77%`.
- The first build trimmed predicted covers too. During a slow drag the photo's lower 242 px showed below its cover.
- Logs showed why: in Chrome, a cover moved by both the content view's distances and the WebView's anchors. It led the photo by up to 380 px before a check.
- With predicted covers left whole, 8 drags (slow and medium) and 40 screenshots each: build with rule 3: 6 screenshots showed a photo, 485 px in all. Build without it: 5, 496 px.
- Every one of those leaks was at the leading edge (the photo's top): the cover trailed after a check. No trailing-edge leak.
- The debug line said `trimmed #1 x15` during a drag: frames drawn with the trailing edge trimmed.
- No two-post Facebook layout and no giant weak box were seen on the emulator. Rules 1 and 2 are covered by tests only.

**Debug reports** (decision 0046):

- `log.json`, per hidden person, `clip` adds `parts` (covers drawn) and `trims` (frames drawn trimmed since the last check).
- `clip.by` can be `split`. `areaAfter` is the sum of the parts.
- `clip.by` can be `skipped`, with `reason` "spans 2 pictures". Then `parts` is the pictures it spans.
- Each capture adds `giantWeakSkipped`: giant weak boxes drawn with no cover.
- The logcat capture line adds `skipped giant #12 spans 2 pictures`, `clipped #12 split 2 78%` and `trimmed #12 x5`.
- The "analysis:" line adds `giant weak [12]`: the hidden people with a giant weak box.

**Consequences:**

- 13:38 fixture at 0.6: the cover was the whole app area. It is now the video and the photo: 78% of it. The 470 px header between them shows.
- 13:38 fixture at 0.31: no cover. Its track and votes stay. With the man's face known, only his face is covered.
- Rule 2 skips the box in 9 of its 12 captures. Rule 1 splits it in the other 3.
- The fixture's view bounds were read off the screenshot. No real Facebook tree was read for this case.
- Instagram, S26 2026-12-21 (#206, #234, #236): a woman's close-up had a giant box at 0.28 to 0.46 and a smaller one.
- Dropping that box would show her body below the smaller box. So rule 2 acts only on boxes over several pictures.
- Such a box inside one photo stays, clipped to the photo.
- A Facebook cover the prediction moves keeps its bottom margin while scrolling. Rule 3 then does not fix Ahmed's comments row.
- Chrome's double move (distances plus anchors) is a motion bug. It is not fixed here.
- A split person shows several covers, each with the shield icon.
- Tests: `PersonClipTest` (rules 1 to 3, the 13:38 fixture, Instagram #206), `ViewAnchorsTest`, `FrameAnalyzerTest`, `ShieldControllerTest` ("facebook two posts", a giant weak box in one photo, trims, unknown direction).

### Rule 3 turned off (2026-12-21, after the S26 test)

- On the S26 a little of a woman showed while scrolling with the trailing edge trimmed.
- Ahmed: while scrolling, covers keep their full margin, as before rule 3.
- `ShieldController.TRIM_TRAILING_EDGE` is false. The trim code stays, behind that switch. Its tests are skipped while it is off.
- A still screen is still clipped to the picture.

## Amended (2026-12-22): a missed person is followed by their picture

**Why.** Ahmed's report `20261222-171342` (S26, Facebook, 1.0.2): two women in a post were covered and uncovered while he scrolled. Every check that found them said hide. But the detector lost them in some captures: their scores were 0.26 to 0.47 and the threshold is 0.25. A cover then went at once, because a miss during a move was never kept.

**What.**

- After a move, a person the detector missed is looked for by their picture: 16 x 16 samples of their box in the frame before, compared along the scroll in this frame (`FrameMemory.follow`).
- Found: the track moves there (`Tracker.follow`) and keeps its cover and votes.
- The match must be close (mean gray difference up to 20) and clearly better than any other place (twice as different, and at least 15). A plain or repeating picture is not followed.
- The scroll events only give the direction and widen the search. They were off by up to 380 px in the report: 618 px told, about 240 px moved.
- At most 5 captures in a row, about 2 s. Then the cover goes.
- If another visible person is found at that place, the missed track is not kept, so nobody gets two covers.
- Not after a move of a third of the view, or of unknown distance. Not on Android 11 to 13, where our own cover is in the picture and the held boxes do this job.
- A still screen keeps the old rule: one capture.

**Checked.** On the report's own frames, by a script with the same rule: the right place differed by 6 to 19, any other place by 28 or more. Both women stay covered in captures 8 and 9. In captures 2 to 5, one passes behind the app's bar and is lost, and the other is lost in capture 4. `FollowMissedTest` and `TrackerTest` cover the rule. Not tried on a phone yet.

**Not solved.** A person the detector never found has no cover to keep. A lower detector threshold would find more people, and more things that are not people.
