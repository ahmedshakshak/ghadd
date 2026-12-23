# 0062. Babies are shown

- **Status:** Accepted 2026-12-23 (not shipped yet; measured on test pictures only, not tried on a real phone)
- **Date:** 2026-12-23
- **Type:** Business
- **Affects:** `core:detection` (`BabyHead`, `baby_head.json`, `FaceAwareGenderClassifier`, `FaceDetection.alone`), `core:policy` (`HideRule.BABY`, `Votes.baby`, `Tracker`), `feature:shield` (`FrameAnalyzer`, `report/CaptureLog`), `app` (`choice_babies_shown` in English and Arabic). Amends 0042 and 0053: a baby is shown in spite of a target answer.

## Context

The gender model calls a baby a woman or a man, like anybody else. So the shield hid babies. Ahmed asked for the shield to tell children from adults. After the benchmark he narrowed it: "it will only work for babies to reveal them, others still will be treated like adults".

## Decision

- **Only babies, 0 to 2 years, are shown.** Everybody older, children from 3 up included, follows the rules for adults.
- **All people still hides babies.** The user asked for everybody. No model runs then.
- **When not sure, the person is not a baby.** A missed baby is only hidden, as before. A wrong baby shows somebody the user wants hidden.

### The check

- A small age head reads the face encoder's output, which the shield already has. It gives 9 age groups. It adds 16 KB to the app and no new download.
- A face passes when the log-odds of 0-2 are above 1.0, and the log-odds of 0-9 are above 3.5. The first limit keeps out children. The second keeps out women.
- The face must pass on three views of one capture: the person box as it is, then trimmed by 5% and 10% on each side, with the face found again each time. A face that fails the first view costs nothing more.
- One capture is enough to show a baby. A still picture has no second capture, and would stay covered.
- The first capture with a usable face decides. A "no" stays for the track's whole life, so an adult gets one chance to look like a baby, not many. A later "no" hides a person shown as a baby, for good.
- A person hidden for good before any usable face was seen is not checked again. That is the cost rule of 0042.

### A mother who holds a baby

Her box can hold the baby's face. The baby's face must not uncover her. So a baby's face counts only when:

- it is the only face the detector finds in the person's search region, and
- it is near the top of the box: no more than one face height below it.

These two limits come from reasoning, not from a measurement.

### Order of the rules

All people, **baby**, target vote, then the rest as in 0053 and 0055. A baby who left is not remembered: their answers for a label must not hide who appears there next.

### The model files

- The weights ship in the app, in `baby_head.json`, not in the models release. They belong to an encoder file, named by sha256. With another encoder nobody is a baby. A unit test fails when `models.lock.json` pins a release the head was not checked on.
- Trained in GitHub CI on FairFace faces (CC BY 4.0) and Open Images V7 adults: branch `ml-child-head-2`, commit 7ed6cdd, run 51352227155, the linear head. Checked on the encoder for phone GPUs in branch `ml-baby-gpu`, run 51375477453.

## Numbers

FairFace validation pictures, never used for training. People shown as babies, all three views:

| Group | People | Normal faces | Small faces (picture shrunk to a quarter) |
|---|---|---|---|
| Babies 0-2 | 199 | 137 (69%) | 114 (57%) |
| Children 3-9 | 1,356 | 22 (1.6%) | 24 (1.8%) |
| Girls 10-19 | 632 | 0 | 0 |
| Boys 10-19 | 549 | 0 | 0 |
| Women 20+ | 3,839 | 1 | 1 |
| Men 20+ | 4,379 | 1 | 0 |

- Everyday photos (Open Images): 2 of 1,500 women, 0 of 1,500 men.
- The limits were chosen on half of the validation pictures. The other half gave the same rates: 68 of 97 babies, 8 of 668 children 3-9.
- The encoder for phone GPUs, on 4,676 of the same pictures: 137 of 199 babies, 23 of 1,356 children 3-9, no teenager or adult. 136 of the 137 babies are the same.
- A larger head (134,665 weights) was no better at these limits.
- FairFace gives ages in groups. No picture set here can show how the head treats a child just under or over 3.

Android 16 emulator, target Women, photos opened full width in Chrome (2026-12-23):

- All 5 babies the person detector found and the head could judge from the start were shown. A man next to a baby was shown. A woman facing a baby and a woman alone were covered.
- Two of these babies were covered when their photo opened right after another one in the same app. One kept the track of the woman in the photo before (0042). The other got a "no" on its first capture. With a fresh start both were shown.
- One baby lying on her side was not found as a person, so nothing covered her. The same goes for small thumbnails.

## Consequences

- About 3 in 10 babies stay hidden, and more when the face is small, turned away or not found.
- About 1 in 60 children from 3 to 9 is shown.
- A baby costs two more face and encoder runs per checked capture. Nobody else does.
- Debug reports get a `baby` object in a person's answer: the verdict and the two scores.
