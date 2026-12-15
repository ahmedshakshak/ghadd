# 0035. Shield performance budgets and time-to-cover measurement

- **Status:** Accepted
- **Date:** 2026-12-16
- **Type:** Technical
- **Affects:** `feature:shield` (`ShieldMetrics`, `ShieldController`, `ShieldRuntime`), `app` (Diagnostics screen)

## Context

Late and flickering blur is the top complaint about HaramBlur (`docs/research/competitors.md`, lesson 1). The research asks for "time to cover" as a release gate. The shield had no numbers: nobody could say how long a person shows before the cover.

## Decision

**What the shield measures** (`ShieldMetric`), on the `SystemClock.uptimeMillis` clock:

| Metric | From | To | p95 budget |
| --- | --- | --- | --- |
| `COVER_FIRST` | The accessibility event (`getEventTime`) | The cover-first shroud is handed to the overlay | **100 ms** |
| `COVER_AFTER_CHECK` | The oldest event the check covers | Blur or cover for a person new in that frame, or a shroud a tree check raised | **400 ms** |
| `CAPTURE_TO_RESULT` | The capture starts | The detection result is back | **250 ms** |

- Budgets are for a mid-range Android 14+ phone: for example a Pixel 6a or a Galaxy A54.
- The event time includes Android's dispatch delay. Our service batches events for up to 50 ms (`notificationTimeout`), so `COVER_FIRST` has 100 ms, not one frame.
- The end point is the overlay update. The display shows it at the next refresh, up to 17 ms later at 60 Hz.
- `COVER_AFTER_CHECK` counts only changes the user could see: no shroud was up when they happened. A person already covered in the last frame adds no sample.
- The 400 ms budget adds up: 80 ms debounce (0029), up to 250 ms for capture and models, and about 70 ms for dispatch and drawing.

**How it is kept:**

- The newest **200** samples per metric, in memory, in the app's process. p50 and p95 use the nearest rank.
- Every **50** samples of a metric, a p95 over budget logs one warning (`GhaddShield`).
- Never stored, never sent. A restart clears them.
- A hidden **Diagnostics** screen shows them: long-press the version on About.

**Release gate:** before v1 ships, run a 10-minute session on one mid-range Android 14+ phone (feed scroll, Reels or Shorts, one full-screen ad). Every p95 must be within budget.

**Pure pipeline cost:** `PipelineBenchmarkTest` times `FrameAnalyzer` and one event through `ShieldController` with fake models. It fails only when the shield's own code gets many times slower. It cannot time real models, screenshots or drawing.

## Consequences

- "Time to cover" is now a number on every test phone, not an impression.
- The budgets are guesses until the first device session. Change them here after it.
- The JVM benchmark bounds are loose (5 ms per frame, 10 ms per event), so slow CI machines pass.
- Battery cost is not measured yet. The research (lesson 4) still asks for a battery budget.

## Alternatives considered

- **Time from our own receipt of the event:** hides Android's dispatch delay, which users feel.
- **One histogram for all paths:** cover-first takes about 0 ms and would hide the slow detection path.
- **Store samples for later export:** needs a privacy review (0006). In memory is enough for test phones.
- **Microbenchmark library (JMH, AndroidX Benchmark):** heavier setup; a device benchmark still has to wait for real models.
