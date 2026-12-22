# 0055. Light mode for slow phones

- **Status:** Accepted 2026-12-19 (not shipped yet). Amended by 0057: Automatic follows the gender model in use. Amended by 0059: the rows apply with Hide people while scrolling off
- **Date:** 2026-12-19
- **Type:** Technical
- **Affects:** `core:model` (`LightMode`, `FilterSettings.lightMode`, `FilterSettings.coverRest`), `core:policy` (`HidePolicy`, `HideRule.REST_COVERED`, `HideRule.REST_SHOWN`, `BiggestPeople`, `Track`), `core:detection` (`GenderClassifier.classifyFaceOnly`, `FaceAwareGenderClassifier`, `TensorRunner.openFastestTimed`, `TensorRunner.timeOneRun`, `DetectionModels.genderModelMillis`), `feature:shield` (`FrameAnalyzer`, `ShieldController`, `ShieldRuntime`, `ShieldStatus.genderModelMillis`, `ShieldModels.lightModeLine`, `report/CaptureLog`, `report/ShieldReportState`), `app` (`AdvancedShieldScreen`, `SettingsViewModel`, the `ShieldStatus` seam, `strings_light_mode.xml` in English and Arabic). Amends 0042, 0043, 0044, 0046, 0047, 0053 and 0054.

## Context

On slow phones the gender check is slow. Measured on a Galaxy M31:

- One gender-model (TinyCLIP encoder) run takes about 1.6 s on the processor.
- One person check is a body crop and a face crop: two encoder runs, 1.2 to 1.6 s.
- One capture with 9 people took 3.9 s.

A Galaxy S942B checks a person in about 39 ms (face only) to 75 ms (body and face).

Ahmed asked for a way to make slow phones usable, even if less accurate. He approved a light mode for slow phones only. Fast phones keep today's checks.

## Decision

### When light mode runs

A new Advanced setting, `FilterSettings.lightMode`: **Automatic** (default), **On** or **Off**.

- **Automatic:** the shield times one gender-model run each time it opens its models. It uses the accelerator the shield runs on. Over **150 ms** (`LightMode.SLOW_GENDER_MODEL_MILLIS`), light mode is on for that shield session.
- **On:** always light mode. **Off:** never.
- Not measured yet (no models): normal mode.
- The shield reads the setting on each capture, so a change applies at once. The Automatic verdict changes only when the models open again.

**How the time is measured** (`DetectionModels.genderModelMillis`):

- `TensorRunner.openFastest` already times the GPU and the CPU when it tries both: 1 warm-up run and 3 timed runs each (0039). Light mode reuses the median of the one it keeps.
- When only the CPU is tried, nothing was timed: no GPU, a GPU that failed, or `preferGpu` false. Then the shield times it once: 1 warm-up run and 1 timed run (`TensorRunner.timeOneRun`).
- That costs two extra runs at start, about 3.2 s on an M31, and only in that case.
- The timing uses a blank input, as `openFastest` does.

### What light mode does

1. **Faces only** (`GenderClassifier.classifyFaceOnly`). BlazeFace looks for a face at the top of the person box. A usable face goes through the shared encoder and the face head (0043). The body head never runs.
2. **A face answer that hides counts as it is. A face answer that would reveal needs `faceSure` (0.95).** A target answer at the user's sensitivity hides for good (0044), even below 0.95. An answer for the other label counts only at `faceSure` or more, as a face alone does in normal mode (0043). So a face never reveals more easily than in normal mode. A reveal still needs two sure votes from different captures (0042).
3. **No usable face: no answer and no vote.** The person stays "not checked yet": `NOT_SURE_YET` (covered) with Safety check first on, `CHECKING` (shown) with it off (0053). Each later changed capture looks again. That costs only BlazeFace.
4. **Only the 2 biggest people are checked** (`BiggestPeople.LIGHT_MODE_PEOPLE`). The shield ranks the people on screen by box area on every capture. Ties go to the older track. "On screen" means seen in this capture, or missed once on a still screen (the one frame a cover stays, 0039).
5. **The rest are never classified** while they stay outside the 2 biggest. After a scroll, a person who enters the 2 biggest is checked on that capture.
6. **Rule order:** all people, target vote, two sure votes, agreeing heads, **the rest**, then not sure yet or checking. So a target vote from before still hides a person for good when they fall into the rest. Two sure votes from before still show them.
7. **Agreeing heads (0053) cannot happen** in light mode: there is no body answer.
8. **Face path off** (face models missing or broken): light mode checks the body of the 2 biggest people. That is one encoder run per person, as a face crop would cost.

### Cover the rest

A new Advanced switch, `FilterSettings.coverRest`. It copies Safety check first (0053): null follows the mode, read through `coverRestEffective`.

| How the shield hides | Default | The rest |
| --- | --- | --- |
| Blur after it shows (`BLUR`) | Off | Shown (`HideRule.REST_SHOWN`) |
| Cover risky moments first (`SMART_STRICT`) | On | Covered (`HideRule.REST_COVERED`) |
| Cover every change first (`STRICT_EVERYWHERE`) | On | Covered (`HideRule.REST_COVERED`) |

- A flip stores the user's choice. It stays when the mode changes.
- Settings saved before this record load as Automatic and null.

### Normal mode

Unchanged. Everyone is checked, face first and then body, as in 0043 and 0053.

### Screen

Advanced shield settings, first group, under Safety check first:

- **Light mode:** Automatic, On, Off. The row says "For slower phones: checks faces only, and only the 2 biggest people." Once the shield measured the phone, it adds a line such as "Light mode is on now. One gender check takes 1614 ms on this phone." The time reaches the app through `ShieldStatus.genderModelMillis`.
- **Cover the rest:** a switch. While not flipped, a hint names the mode's default.
- Both rows are dimmed with Hide people off ("Needs Hide people.") and under All people ("Needs Women or Men in Who to hide."). Cover the rest is also dimmed with Light mode Off ("Light mode is Off, so Ghadd checks everyone.").
- Arabic follows 0050: «الوضع الخفيف» (تلقائي، مفعّل، متوقف) and «تغطية باقي الأشخاص». Milliseconds are «ملّي ثانية», in `<plurals>`.

**Reset (0054):** "Reset screen shield settings" puts Light mode back to Automatic and Cover the rest back to the mode's default.

### Debug reports and logs

- `report.json`, `shield` object (0046): `genderModelMs`, `lightModeActive`, and in `settings`: `lightMode`, `coverRest`, `safetyCheckFirst`.
- `log.json`, per capture: `settings.lightMode` (light mode ran for this capture), `settings.coverRest`, `genderModelMs`. People in the rest have the rule `REST_COVERED` or `REST_SHOWN`. The logcat line says `light` after the people count.
- One logcat line when the models open (tag `GhaddShield`), for example `light mode on: gender model 1614 ms (line 150 ms, setting AUTOMATIC)`.

## Consequences

- A capture runs the encoder at most twice, once per checked face. Before, it ran up to twice per new person.
- People with no usable face get no answer in light mode: turned away, small, or with a covered face. With Safety check first on they stay covered. With it off they show.
- The rest are never checked. With Cover the rest off (the Blur default) they show, whatever they are. Small people in a crowd stay uncovered. Ahmed chose this.
- Wrong reveals rest on the face head alone. It was right on 96.5% of FairFace faces, and on 98.7% of its sure answers (0043). Two sure votes are still needed. `ml/eval` does not simulate the face-only rule yet.
- No agreeing heads: in light mode each new man (target Women) waits for two captures. The scroll flash of 0053 returns on slow phones.
- Ad checks: a covered person in the rest counts as hidden, so after two frames it flags the ad. A shown one does not.
- Not measured on an M31 yet. The emulator has no real GPU, so it only shows that the rows appear and the shield runs.

## Alternatives considered

- **A list of slow phone models, or RAM and CPU class:** they guess. One timed run measures the real cost on the real accelerator.
- **Time person checks while the shield runs:** it needs captures first, and the mode could flip in the middle of a session.
- **Body only instead of faces only:** the same cost per person. Faces are more accurate where usable (0043). Ahmed chose faces.
- **Faces only for everyone:** the cost still grows with the number of people. Ahmed chose the 2 biggest.
- **Keep the `faceSure` gate on every face answer:** a woman whose face gives 0.8 would get no answer. With Safety check first off, she would show. So the gate stays only on answers that would reveal.
- **No `faceSure` gate at all:** two face answers of 0.92 to 0.95 could reveal a person whom normal mode keeps covered. Rejected (Ahmed's review, 2026-12-19).
- **A smaller encoder for slow phones:** TinyCLIP 8M was much weaker on faces (0043), and it needs a models release.

## Amended by 0057 (2026-12-20): the time of the model in use

- A slow phone may switch its gender check to the graphics chip some seconds after the shield starts (0057).
- From then on `genderModelMillis` is one run of that model. Light mode on Automatic reads it on each capture.
- So the Automatic verdict can change once in a shield session: at that switch.
- On a Galaxy M31 the graphics chip takes 233 ms. That is over 150 ms, so light mode stays on.
- The Advanced settings line and the reports show the new time.

## Amended by 0059 (2026-12-20)

- With "Hide people while scrolling" off, people are still checked in special cases. Light mode and Cover the rest apply there.
- So both rows are no longer dimmed with the switch off. They are still dimmed under All people, and Cover the rest with Light mode Off.

## Amended 2026-12-20: one sure face answer shows a person

- Galaxy M31 test, light mode on the graphics chip: 105 people in one minute of Instagram. Only 4 were shown.
- 61 of the 105 were seen in one capture only. Light mode has no body answer, so agreeing heads never happen. Two sure face votes rarely came.
- Ahmed chose: in light mode, one face answer for the other label at 0.92 or more shows the person (`HideRule.ONE_SURE_FACE`).
- `FaceBodyFusion.faceOnly` now counts a revealing face answer from 0.92 (`HidePolicy.REVEAL_VOTE_CONFIDENCE`), not from `faceSure`.
- The person is checked again on later captures. A target answer then hides them for good.
- Cost: on the CI test faces about 1 in 120 face answers at 0.92 or more is wrong, against about 1 in 200 at 0.95.
- Normal mode does not change.

## Amended (2026-12-22): plain words for the phone's speed

- The row no longer shows milliseconds. Automatic "turns it on when this is a slow phone", and says whether it is on now. With On or Off chosen, no such line shows. The 150 ms line itself does not change. Reports and logcat keep the time.
- On a slow phone the row also shows the download of the faster model (0057) and its size: waiting for Wi-Fi, downloading, on this phone, or failed. It asks nothing. A phone that needs no download shows no line (change 29).
