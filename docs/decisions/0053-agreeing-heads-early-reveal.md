# 0053. New people: agreeing heads show them at once; Safety check first

- **Status:** Accepted 2026-12-18 (not shipped yet). Threshold 0.92 for both targets, chosen by Ahmed after the models run below. Amended by 0055: light mode adds the rest to the rule order. Amended by 0059: the Safety check first row is no longer dimmed with Hide people while scrolling off. Amended by 0062: a baby is shown in spite of a target answer.
- **Date:** 2026-12-18
- **Type:** Technical
- **Affects:** `core:policy` (`HidePolicy`, `HideRule`, `Votes`, `Track`, `Tracker`), `core:model` (`FilterSettings.safetyCheckFirst`), `feature:shield` (`FrameAnalyzer`, `ShieldController`, `report/CaptureLog`), `app` (`AdvancedShieldScreen`, `SettingsViewModel`, `strings_safety_check.xml` in English and Arabic). Amends 0042 for a track's first capture, and 0047 (a new Advanced row).

Part 1 shows a clear non-target person after one capture. Part 2 lets the user choose how a person not decided yet is treated.

# Part 1: agreeing heads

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

**Order of the rules:** all people, target vote, two sure votes, agreeing heads, then not sure yet (or checking, part 2). In light mode (0055) the rest come before not sure yet, and agreeing heads never happens: there is no body answer.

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

# Part 2: Safety check first

## Context

Ahmed asked for a switch in Advanced shield settings (2026-12-18). With it off, new people show while Ghadd checks them. In Blur after it shows, people should not be blurred until checked. The cover-first modes should keep covering first. A user who flips the switch keeps that choice.

## Decision

**The switch** (`FilterSettings.safetyCheckFirst`, read through `safetyCheckFirstEffective`):

- On: today's rule. Each new person is covered until checked (`NOT_SURE_YET`). Part 1 still applies.
- Off: a person not decided yet is shown while checked (`HideRule.CHECKING`, decision SHOW).
- Off: only a target vote at the user's sensitivity covers a person. It hides them for good, as today.
- Off: weak or unknown answers never cover.
- Re-checks are unchanged. A person not decided yet is classified on each changed capture until two sure non-target votes. So a later target vote still covers them.
- "All people" hides everyone at once, with no check. The switch does nothing there.

**Defaults:** null means "follow How the shield hides".

| How the shield hides | Default |
| --- | --- |
| Blur after it shows (`BLUR`) | Off |
| Cover risky moments first (`SMART_STRICT`) | Off since 2026-12-22 (was On) |
| Cover every change first (`STRICT_EVERYWHERE`) | On |

- A flip stores the user's choice. It stays when the mode changes.
- Settings saved before this field load as null, so they follow the mode.

**Not changed:** the cover-first shroud at risky moments (Smart Strict), and the every-change cover of Strict everywhere. Each covers the screen first, as before. After the check, the switch decides who stays covered.

**Screen:** a row in the first group of Advanced shield settings, under Hide people. English "Safety check first", Arabic «الفحص قبل الإظهار» (0050). While the user has not flipped it, a hint names the mode's default. The row is dimmed under All people ("Needs Women or Men in Who to hide") and with Hide people off ("Needs Hide people.").

**Debug reports:** the `settings` object gets `safetyCheckFirst`. A person shown while checked has the rule `CHECKING`.

## Consequences

- Off: a woman can show for about one check before her cover. That is about 0.3 s, and longer on slow phones (up to about 0.6 s on a mid-range phone, 0043).
- Off: a woman whose answers stay below the sensitivity, or whose face and body disagree (no answer, 0043), is never covered.
- Blur after it shows changes for users who never flipped the switch. Before, it blurred each new person until two sure votes. Now it blurs only after a target vote.
- Off, in a cover-first mode: a full-screen ad check counts a person not decided yet as shown. So the ad can be shown after it settles, unless a target vote comes first.
- On is the safer choice. The default keeps it in the cover-first modes.

## Alternatives considered

- **One default for every mode:** Ahmed wants Blur after it shows to feel like normal use, and the cover-first modes to stay strict.
- **Store the value, not an override:** a mode change could then not move the default.
- **Cover again on a weak target answer when off:** weak answers are near chance, so covers would flicker.

## Measured (2026-12-18, models run 50384111262)

`ml/eval/early_reveal.py` simulated two captures per person: the crop as cut, then the crop trimmed 5% per side. Each set has 500 women and 500 men.

| Set | Target | Rule | Wrong reveal at capture 1 | Wrong reveal, any capture | Others shown at capture 1 |
| --- | --- | --- | --- | --- | --- |
| Open Images crops | Women | current | 0 | 0 | 0 |
| Open Images crops | Women | agreeing heads 0.92 | 0 | 0 | 147 (29%) |
| FairFace portraits | Women | current | 0 | 1 | 0 |
| FairFace portraits | Women | agreeing heads 0.92 | 0 | 1 (the same person) | 327 (65%) |
| Open Images crops | Men | current | 0 | 2 | 0 |
| Open Images crops | Men | agreeing heads 0.92 | 0 | 2 (the same people) | 198 (40%) |
| FairFace portraits | Men | current | 0 | 5 | 0 |
| FairFace portraits | Men | agreeing heads 0.92 | 1 | 5 | 308 (62%) |

- With target Women, 0.92 adds no wrong reveal.
- With target Men, 0.92 adds one man shown at capture 1 in the FairFace set (1 in 500). At 0.95 that one goes; others shown at capture 1 drop to 29% and 38%.
- No person was shown and then covered again.
- Ahmed chose 0.92 for both targets.
- "0 of 500" bounds the true rate at about 0.6%, not at 0.

## Amended by 0059 (2026-12-20)

- With "Hide people while scrolling" off, people are still checked in special cases. Safety check first applies there.
- So the row is no longer dimmed with the switch off. It is still dimmed under All people.

## Amended (2026-12-22): off by default in Cover risky moments first

- Ahmed asked for it after phone tests: too many men stayed covered as "not sure yet". On the Galaxy S26, 103 of 235 first decisions were "not sure yet".
- Only Cover every change first (`STRICT_EVERYWHERE`) now has the switch on by default. A user's own choice stays.
- Users who never flipped the switch get the new default with the update.
- Risky moments still cover first: full-screen ads, the start of Reels and Shorts, Sponsored posts.
- After that first check, the switch decides about people Ghadd is not sure of. Off: they show. Risky moments are an exception (next section).
- Cover the rest (0055) is unchanged: in light mode, the people beyond the 2 biggest stay covered in the cover-first modes.
- The cost: a woman shows for about one check before her cover, and a woman Ghadd stays unsure about is never covered outside a risky moment.
- The council of 2026-12-22 (UX, UI, business, audience) advised keeping it on. Its condition for off: the mode description and the store text change in the same release. Both are changed here. The store first dropped "Ghadd leans toward hiding"; Ahmed asked for it back the same day, and it is restored.
- Paste the new full descriptions in Play Console only with the release that has this change. 1.0.2 still has the switch on.

## Amended (2026-12-22): not-sure people stay covered at risky moments

Ahmed chose this (change 24), so that the store's "leans toward hiding" is true where it matters most.

- With Safety check first off, a person Ghadd is not sure about stays covered at a risky moment: a full-screen ad, the start of Reels and Shorts, a Sponsored post. Everywhere else they show.
- The rule sticks to the person. Someone covered at the start of a Reel stays covered after the start window, until a check decides. Someone who comes in later shows.
- An ad with only not-sure people keeps its full cover, and the checks go on. It is never kept covered for good because of them alone. Once the ad shows, only the not-sure person keeps a cover.
- On Android 11 to 13, a second not-sure peek keeps the ad covered (0060).
- With the switch on, nothing changes. For All people, nothing changes.
- The cost: ads stay covered more often. On the Galaxy S26, 103 of 235 first decisions were "not sure yet". Not measured on a phone yet.
- The Safety check first row moved from Advanced to How the shield hides, under the modes (change 25). It says "On by default in this mode" or "Off by default in this mode", and in Cover risky moments first it names this rule. Since 2026-12-23 it no longer says that; the switch shows the state (0050).
