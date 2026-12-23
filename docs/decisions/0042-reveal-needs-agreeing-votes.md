# 0042. A reveal needs two agreeing votes; a target vote hides for good

- **Status:** Accepted (sticky-hide threshold amended by 0044: the user's sensitivity, default 0.60). Amended by 0053 (proposed): agreeing heads on a first capture. Amended by 0055: light mode checks only the 2 biggest people Amended by 0062: a baby is shown in spite of a target answer.
- **Date:** 2026-12-16
- **Type:** Technical
- **Affects:** `core:policy` (`HidePolicy`, `Votes`, `Track`, `Tracker`), `feature:shield` (`FrameAnalyzer`, debug log), `ml/eval/reveal.py`, `ml/export` (`classifier.py`, `package.py`, `config.py`). Amends 0021. Changes one re-classification rule of 0039.

## Context

On the emulator (Chrome, Wikipedia "Marie Curie", target Women, Smart Strict), the detector found the portrait again as a new track. The classifier said MALE at 0.88. Decision 0021 reveals at 0.85 after two frames, so her portrait showed uncovered (`docs/testing/2026-12-16-emulator-final.md`). The classifier is right on about 90% of test crops (0025), so one answer can be confidently wrong. Showing a person in the target is the harmful error (0006). One wrong answer must never reveal a person.

## Decision

**Votes** (`HidePolicy`, `Votes`):

- Each classifier answer for a new capture is one vote. A track keeps its votes as counts.
- A person is shown only when **two** votes from different captures give the non-target label at least **0.92** each.
- One vote that gives the target label **0.5** or more hides the person for the whole life of the track.
- Weaker votes for the non-target label (0.5 to 0.92) do not count and do not block.
- An identical frame reuses the last answer. That is not a new vote. Two answers for one capture count once.
- An unknown answer carries no vote.
- `BOTH` and "hide all people" hide every person, as before.

**Why 0.92:**

- It is above the wrong 0.88 answer, with a margin.
- On the emulator, Obama's 11 answers were 0.95 to 0.99. Curie's 20 answers were MALE 0.54 to 0.80 or FEMALE 0.60 to 0.97.
- The second vote and the sticky target vote do most of the work. The threshold only sorts out the confident tail.
- The models report now shows the rates at 0.90, 0.92 and 0.95. Change the value when those numbers say so.

**Re-classification** (amends 0021 and one rule of 0039):

- Until a track has two sure votes for one label, each new capture asks the classifier again.
- A person hidden for good is not classified again. This saves a crop per frame.
- After two sure votes, the old rules apply. A new answer below 0.92 asks again on the next frame. At 0.95 or more, only a box 1.5 times larger or smaller asks again (0039). Else, after 9 frames.

**Found again as a new track** (`Tracker`):

- A track that leaves keeps its sticky votes in memory for **10 s**. It leaves when it misses 3 frames, scrolls off the screen, or is dropped after an unknown move.
- Remembered boxes move with known scrolls, also off the screen.
- A track born after that person was last seen takes over the sticky votes when its box overlaps the remembered box by IoU **0.3** or more. This is the tracker's own match value. The check runs on every frame, so a box that grows into view also takes them over.
- Reveal votes are not passed on. A new track never starts revealable. It needs two votes of its own.
- A new app in front forgets every track and every memory.
- Time, not frames: on the emulator, one scroll away and back took 16 captures in about 5 s.

**Measuring** (`ml/eval/reveal.py`):

- For each target, it reports the wrong-reveal rate (people in the target who are shown) and the over-hide rate (other people kept hidden). It covers the old rule and the new one.
- The classifier job writes each test crop's answer for the crop as cut and for the crop trimmed 5% per side. The trimmed view stands for a box a little off on the next capture.
- "Same answer twice" counts the first view twice. This is the worst case for wrong reveals.
- `report.md` gets the table on the next models run. The per-crop answers exist only in CI, so this record has no dataset numbers yet.

## Consequences

- Emulator, apk debug build: Curie stayed covered in all 16 screenshots, over 5 scroll cycles and 3 address-bar cycles. Her new tracks took over her FEMALE vote and were not classified again.
- Obama, target Women: shown on 5 of 5 returns. Each return kept him covered for one capture, about 0.3 s.
- Men show one capture later than before. A man seen in only one changed capture stays covered: a still screen gives no second vote.
- A woman whom the classifier reads as a man at 0.92 or more, twice, with no vote for woman, is still shown. The models report measures how often.
- An uncertain person is classified on each new capture until two sure votes agree or one target vote arrives.
- Ad checks: "settled" still means seen in two frames. A man in an ad with one sure vote then counts as hidden, so the ad is flagged. This is over-hiding.
- A different person who appears where a target-voted person left, within 10 s, is hidden for good. This is over-hiding.
- Debug logs show each analysis's answers and votes, for example `3 MALE 95% F0 M!1`. `!` marks a sticky vote; the number counts sure votes.

## Alternatives considered

- **Raise the single threshold to 0.95:** one wrong answer at 0.96 still reveals.
- **Average the answers:** a few confident wrong answers can outweigh a correct weak one. A sticky target vote is simpler and safer.
- **Require the last two answers to agree:** a weak re-check would hide a shown man again and make covers flicker.
- **Pass reveal votes to the new track:** faster reveals, but a different person in the same place could inherit them.
- **Memory of 15 frames:** it ran out during one scroll away and back.
- **TinyCLIP ViT-39M/16 (94.5%, 0025):** fewer wrong answers, but 31 MB more. It adds to this rule; it does not replace it.

## Amended by 0055 (2026-12-19): light mode

- In light mode, "each new capture asks the classifier again" holds only for the 2 biggest people on screen.
- The rest are never asked while they stay outside the 2 biggest. Their rule is `REST_COVERED` or `REST_SHOWN`, set by "Cover the rest".
- Their votes from before still count: a target vote keeps them hidden for good, and two sure votes keep them shown.
- The answers come from the face head alone. A reveal still needs two sure votes from different captures.

## Amended 2026-12-20: a person partly gone keeps her track

- Galaxy S26 test: a woman hidden for good lost her cover when her head scrolled off the top. The box of the rest was much smaller, so its overlap with her track fell below 0.3. The tracker started a new person, checked from the body alone, and the body was visible until that check ended.
- 11 such cases in 4 minutes of Instagram. The body answers leaned "man" (0.51 to 0.94).
- Now a box left over after the overlap match, with at least 80% of it inside a live track's box, is that track (`Tracker.matchContained`, `CONTAINED_SHARE`). The smallest such track wins.
- A remembered track that left gives its votes to a new box that lies mostly inside its old box, also below 0.3 overlap.
