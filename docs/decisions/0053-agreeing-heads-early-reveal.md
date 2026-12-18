# 0053. Agreeing face and body heads show a new person at once

- **Status:** **Proposed**, pending the models CI wrong-reveal numbers for this rule
- **Date:** 2026-12-18
- **Type:** Technical
- **Affects:** `core:policy` (`HidePolicy`, `HideRule`, `Votes`, `Tracker`), `feature:shield` (`FrameAnalyzer`, `report/CaptureLog`, `ShieldController` doc). Amends 0042 for a track's first capture only.

## Context

Ahmed scrolled a feed with target Women. Each new man was covered for a moment, then shown. It looks like a flash.

The cause is 0042. A person is shown only after two sure votes from two different captures. Every new track starts hidden. While scrolling, new tracks come all the time, so each new man is covered for about two captures.

The face path (0043) gives two answers per capture: the face head on the face crop, the body head on the person crop. When both are sure of the same label, one capture holds two agreeing answers.

## Decision

**The rule** (`HideRule.AGREEING_HEADS`, decision SHOW):

- It applies to the **first classified capture of a new track** only.
- The face path found a usable face (0043).
- The face answer and the body answer both give the non-target label.
- Each is at least `HidePolicy.EARLY_REVEAL_CONFIDENCE`, **0.92** for now. The weaker answer decides.
- The track has no target vote. `TARGET_VOTE` runs first, so this always holds.
- Then the person is shown on that capture.

**Provisional:**

- A person shown this way is provisional. The debug report says `"provisional": true`.
- Each new, changed capture classifies them again. This is the existing 0042 rule: fewer than two sure votes means "ask again".
- A second sure vote for the non-target label makes them a normal `TWO_SURE_VOTES` track. The 0042 and 0039 re-check rules apply from then on.
- A target vote at the user's sensitivity, at any time, hides them for good. `TARGET_VOTE` is unchanged.
- A weak or unknown answer keeps them shown. The next changed capture checks again. A weak answer does not cover them again, because covers would flicker (0042).

**Never an early reveal:**

- The body alone, or the face alone, however sure.
- No face, or a face too small or unsure to use. Then the 0042 rule applies.
- Face and body for different labels. The fused answer may still be a sure vote (0043).
- A later capture of the track. Only the first one counts.

**Order of the rules:** all people, target vote, two sure votes, agreeing heads, not sure yet.

**Switch:** `HidePolicy.AGREEING_HEADS_ON` (true). It is the `Tracker` default. False means the tracker records no agreeing heads, so every decision is the 0042 decision.

**Data path:**

- `FrameAnalyzer` reads `FaceAwareGenderClassifier.last`. When a usable face and the body both give the fused label, it passes the weaker probability to `Tracker.classify` as `agreement`.
- `Tracker` keeps `agreement` only on the track's first classification. `Votes` stores it per label as `bothFemale` and `bothMale`.
- `HidePolicy.rule` compares it with `EARLY_REVEAL_CONFIDENCE`.
- Debug logs show it after the votes, for example `F0 M1@97 both M@95`.

**Why 0.92:** it is the 0042 sure-vote value. Here two heads must each reach it on one capture. The models report must add this rule and show its wrong-reveal rate at 0.90, 0.92 and 0.95. Change the value, or turn the switch off, when those numbers say so.

## What is unchanged

- An identical frame reuses the last answer. It is not a new vote.
- Found again (0042): memory passes the sticky strongest answers only. Sure votes and agreeing heads are not passed on. A re-found track may use agreeing heads on its own first capture, like any new track.
- Sticky target votes still pass to a re-found track.
- `BOTH` and "hide all people" hide everyone.
- Target Men is the mirror image.
- The face and body fusion rule (0043) and every threshold of 0042 and 0044.

## Consequences

- A man (target Women) whose face is usable and sure shows on his first capture. No flash for him while scrolling.
- People with small, turned or covered faces still wait for two captures, as before.
- Wrong reveal: if both heads are wrong at 0.92 or more on one capture, a woman is shown. She stays shown until a target vote. On a still screen no new capture comes, so she stays shown. Before, she needed a second wrong capture.
- The two heads share one encoder (0043). Their errors are not independent. Only the CI numbers can tell the real rate.
- No extra cost: a track with fewer than two sure votes was already classified on each changed capture.
- Ad checks: a person shown on agreeing heads counts as shown, so an ad check can count as safe one capture sooner. The ad still settles for 2 s and 3 checks (0011).
- Debug reports show `AGREEING_HEADS` and `provisional` per person.
- Not checked on a phone or the emulator yet.

## Alternatives considered

- **Agreeing heads on any capture before two sure votes:** more reveals. But Ahmed asked for new people only, and an earlier weak or conflicting answer is a reason to doubt.
- **Cover a provisional person again on a weak answer:** safer by a little, but covers would flicker. 0042 rejected "the last two answers must agree" for that reason.
- **One sure answer from the face alone:** one head on one crop. The Marie Curie case (0042) shows one confident wrong answer.
- **A higher single threshold for the fused answer:** still one answer, the rule 0042 forbids.
