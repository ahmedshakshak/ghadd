# 0021. Shield policy thresholds and the ad rules format

- **Status:** Accepted (hide policy and re-classification amended by 0042: a reveal needs two agreeing votes; Sponsored trigger amended by 0049: it covers each post at its own frame, not the window; amended by 0059: Reels with Hide people while scrolling off; amended by 0060: full-screen ads on Android 11 to 13)
- **Date:** 2026-12-15
- **Type:** Technical
- **Affects:** `core:policy`, `feature:shield`, `android/feature/shield/src/main/assets/ad_rules.json`, `docs/architecture/ad-rules-format.md`

## Context

Decisions 0006, 0009, 0011, 0012 and 0014 say what the shield does. They leave the numbers open. `core:policy` needs concrete thresholds, durations and a rules file format.

## Decision

**Hide policy** (`HidePolicy`):

- Show a person only if the classifier is at least **0.85** confident they are outside the target.
- Body-only gender is about 81% accurate overall (0006), so only the confident tail may reveal.
- The track must also be seen in at least **2 frames**. One frame can be a partial view mid-scroll.
- Everything else is hidden: new, unknown, uncertain, or in the target.
- `BOTH` and "hide all people" hide every person.

**Tracker** (`Tracker`):

- Greedy best-IoU matching, threshold **0.3** (the usual SORT value).
- A track expires after **3** missed frames in a row: about 1 s at 3 fps.
- Re-classify after **9** frames (about 3 s), or on the next frame if confidence is below 0.85.
- Ties go to the older track. Ids are never reused.

**Smart Strict triggers** (`RiskEvaluator`), strongest first:

| Trigger | HIGH lasts |
| --- | --- |
| Full-screen ad window | Until another window comes to the front |
| Sponsored label on screen | Until a snapshot without it |
| Reel or Short starts | **2 s** (about 6 frames at 3 fps) |
| DNS ad-domain lookup | **3 s**, a hint only (0004) |

- A Reel or Short starts when its player appears, and on each scroll while it shows.
- Blur never raises risk. Strict everywhere is always HIGH.
- Below API 34, **both** cover-first modes fall back to Blur. Cover-first needs `takeScreenshotOfWindow` (0005).

**Ad cover** (`AdCoverController`):

- Precedence: ended, revealed, close-button cut-out, rewarded countdown, edges uncovered, covered.
- A flagged check is final. A later safe check does not reveal.
- A rewarded ad with no known length counts down from **60 s**. Then the normal rules apply.
- Close buttons: whole-label match, the nearest clickable element, at most **5%** of the screen, ranked by corner distance plus area.

**`ad_rules.json` is a contract** (`docs/architecture/ad-rules-format.md`):

- `version` is the rules revision. `minAppVersion` is the lowest app `versionCode` that can read the file.
- Parsing is strict. Unknown fields or a bad value reject the whole file. The app keeps its current rules.
- Labels match whole strings after one shared normalization (case, Arabic marks, Turkish ı, bidi marks).

## Consequences

- Non-target people are hidden for at least one frame. Expect brief over-hiding.
- Uncertain people are re-classified every frame. This costs one crop classification per frame each.
- Strict everywhere acts like Blur on Android 11 to 13. The settings screen should say so, or hide it.
- New SDKs, labels and Reels signals ship as data. A field change needs a new `minAppVersion`.
- Most entries in `ad_rules.json` are not checked on a device yet. The format doc lists the least certain ones.
- `AdRulesTest` parses the shipped file, so a bad edit fails the build.

## Alternatives considered

- **Reveal on the first confident frame:** fewer blur flashes, but single partial views get revealed.
- **Lower reveal threshold (0.7):** less over-hiding, but more wrong reveals. Body-only accuracy is only about 81% (0006).
- **Strict everywhere HIGH on Android 11 to 13:** the screenshot would capture our own cover, so nothing could be checked.
- **Longer DNS window (10 s):** catches slow ads, but ad pings are frequent and scrolling would turn choppy.
- **Substring label match:** catches "Sponsored · Paid partnership", but also user text that mentions "sponsored".
- **Lenient parsing (ignore unknown fields):** simpler updates, but an old app could misread a newer file.

## Amended by 0059 (2026-12-20): Reels with Hide people while scrolling off

- The triggers and their times do not change.
- With "Hide people while scrolling" off, a shown Reels or Shorts player is a special case. It counts while the player shows and fills half the window or more.
- Each start and scroll still raises HIGH for 2 s. Changes are checked for as long as the player shows.
- When a tree read no longer finds the player, checks stop and covers go.
- `RiskEvaluator.specialCase` names the special case on screen.

## Amended by 0060 (2026-12-20)

- "Below API 34, both cover-first modes fall back to Blur" keeps one exception: a full-screen ad window is HIGH (`AD_SCREEN`) on Android 11 to 13 too, in both cover-first modes.
- `AdCoverController` takes `settleChecks`: 1 on Android 11 to 13, where one peek decides. The 2 s still hold.
