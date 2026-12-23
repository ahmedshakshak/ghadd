# 0046. Debug reports: keep the last minute, report a miss, share

- **Status:** Accepted (amended 2026-12-16 by phone review item 25: skip lines in logcat; amended 2026-12-18: the shield's state in reports, email share; amended by 0055: light mode fields; amended by 0057: gender model fields, and on 2026-12-20 the download fields; amended by 0059: Hide people while scrolling; amended by 0060: ad peek fields; amended by 0061: cover look fields; amended 2026-12-21: how each cover was clipped, then split, trimmed and skipped boxes; amended 2026-12-22: the note in the email, Send by email; amended 2026-12-23: Send a report from Home, empty reports)
- **Date:** 2026-12-16
- **Type:** Policy
- **Affects:** `core:model` (`FilterSettings.keepReports`), `core:policy` (`HideRule`, `AnswerSource`), `feature:shield` (`report/`: `DebugReportStore`, `DebugRecorder`, `CaptureLog`, `ScreenText`, `SkipCounts`, `ShieldReportState`; `ShieldController`, `ShieldRuntime`, `FrameAnalyzer`, `ShieldHost`, `ShieldDiagnostics`), `app` (`BuildConfig.TEST_BUILD`, `DebugReports`, `DebugReportNotifier`, Reports screen and `ReportShare`, Settings, Diagnostics, `FileProvider`, strings), `docs/store/*`, `fastlane/metadata`. Amends 0006 ("no images leave the phone") and 0029 (screenshots are checked in memory only).

## Context

Ahmed wants to report a missed or wrong cover with enough detail to fix it (phone review notes, item 11). A log without the picture cannot tell a detector miss from a classifier error, or a face answer from a body answer (0043). Decision 0006 said no image leaves the phone, and the disclosures promised that nothing is saved. Ahmed decided on 2026-12-16: screenshots and screen text are allowed in reports the user sends, in every build, as an opt-in.

## Decision

**The switch.**

- Settings, App group, after About: "Help improve detection: keep the last minute for reports" (Arabic: «ساعد في تحسين الكشف: احتفظ بآخر دقيقة للتقارير»).
- `FilterSettings.keepReports` is null until the user chooses. Then the build decides: off in store builds, on in test builds.
- A test build is the debug build type, or a release build made with `-Pghadd.testBuild=true`. Both set `BuildConfig.TEST_BUILD`.

**While it is on**, each checked capture adds one folder to `filesDir/debug/buffer/`:

- `frame.jpg`: the frame as the model saw it, at most 512 px on the long side, JPEG quality 70.
- `boxes.jpg`: the same frame with the detector boxes, the tracked people (amber hidden, cyan shown, grey held), the face box (magenta), and a label per person, such as "#3 F 0.93 face TARGET_VOTE".
- `screen.txt`: the text of the window in front, at most once a second. Password fields are never read; they show as `[password]`. Elements the user cannot see are skipped. At most 4,000 characters and 1,500 elements.
- `log.json`: one JSON line. The time, the app package, the screen and frame size, the capture kind, the settings (target, sensitivity, mode). The detector boxes and scores. Per person: the track id, the box, held or confirmed, the last answer with its source (face or body), this capture's answer (body answer, face found, face usable, face box and score, face answer, time), the votes, the hide decision and its rule (`HideRule`: all people, target vote at the sensitivity, two sure votes, not sure yet). Smart Strict risk and reason, the shroud, the stage timings and the model backend.
- Folders older than 60 s go. The oldest also go while the buffer is over 16 MB.
- One "ghadd-debug" thread encodes and writes. At most three frames wait; later ones keep their log line only. The shield's own work does not wait for it.
- Each capture also logs one summary line with tag `GhaddDebug` (logcat).

**Reports.**

- "Report a miss" freezes the buffer into `filesDir/debug/reports/<id>/`: the capture folders, `log.jsonl`, `report.json` (time, app, app version, build, phone model, Android version) and `note.txt`.
- It is on a quiet notification ("Detection reports" channel, low importance) while the switch is on, and on Diagnostics. The notification freezes at once, then a second notification opens the Reports screen to add a note and share.
- Reports screen: Report a miss with an optional note, then per report: the note, Share, Delete. Reached from Settings, Diagnostics and the notifications.
- Share zips the report into `cacheDir/reports/` and opens Android's share sheet with a `FileProvider` URI (`<applicationId>.reports`, read permission for that one file).
- At most 20 reports. Each is deleted 24 h after it was made.
- Switching off deletes the buffer, every report and every shared zip at once. A store build that starts with the switch off deletes leftovers.
- Nothing is sent automatically. Ahmed can also pull reports with `adb shell run-as com.ghadd.app` on a debug build.

**Words.** The same change updates, word for word: the accessibility disclosure (two new points, a new "never" point, en and ar), `docs/store/play-disclosures.md` (sections 1 to 3 generated from the strings; sections 4 and 6), the Data safety answers in `docs/store/play-console.md` (screenshots, screen text and diagnostics: collected, optional, user-initiated, not shared), the Accessibility declaration and the store listing, `fastlane/metadata`, the service description, and `docs/store/privacy-policy.md` (en and ar).

## Consequences

- A report shows what the model saw, what it answered, from face or body, and why the shield hid or showed each person. Misses can now be sorted into detector, classifier and policy errors.
- Reports can hold private content: messages, names and faces on screen. Only the user's own Share sends one. Password fields are left out, but other secrets on screen are not.
- Play: the Data safety form declares three optional rows. Users can ask by email to delete a report they sent. The Play demo video must show the new disclosure points and end card (`docs/store/play-console.md`, section 3).
- Test builds write about 80 KB per capture to private storage while the shield runs (emulator: two JPEGs, the log line, sometimes the text). That is up to 16 MB, plus reports. A 23-capture report zipped to 1.2 MB.
- Emulator check (API 36, apk debug test build, CI models run 49810677916): Curie covered as "F 0.99 face" (body F 0.97); Obama shown after two sure body answers, "M 0.97 body"; Report a miss from the notification saved a report; Share opened the share sheet with the zip; switching off removed `files/debug` and `cache/reports`.
- Battery: one JPEG pair per capture on a background thread, and a tree read once a second. Not measured on a phone.
- The notification needs the notification permission. Without it, Diagnostics and the Reports screen still work.

## Alternatives considered

- **Logs only, no images or text (the first plan in item 11):** cannot tell a detector miss from a classifier error, or show what the user saw.
- **Debug builds only:** Play testers and real users could not send the cases that matter.
- **Upload to a server:** Ghadd has no server (0006), and an automatic upload breaks the disclosure.
- **Freeze from a notification with an inline note (RemoteInput):** the note box can wait, the minute cannot. The notification freezes first; the note comes after.
- **Keep the whole frame:** 1,024 px frames cost about four times the storage and add nothing a reviewer needs.

## Amended (2026-12-16, phone review item 25): why no capture

- While the switch is on, events that start no capture also log one logcat line with tag `GhaddDebug`: `skip <reason> <package>`, at most every 2 s per reason and app. Self-heals log `heal …`. The reasons are in decision 0036 (amended).
- These lines name packages only, like the capture lines. They are not written into the buffer or reports.

## Amended (2026-12-18): the shield's state in reports, and email share

Change list 2026-12-18, items 3 and 4 (`docs/testing/2026-12-18-test-phase-change-requests.md`). A Galaxy A13 report had 0 captures and an empty log. It could not tell "shield off" from "recording just switched on".

**`report.json` gets new fields.**

- `recordingSeconds`: seconds since the switch went on, or since the app started with it on. An empty buffer then is no fault.
- `shield.accessibilityConnected`: the accessibility service runs.
- `shield.state`: `off`, `running`, `resting` (screen off, the home screen, an ignored app or Ghadd in front, no settings yet), `models_missing` or `paused_by_user`.
- `shield.models`: `off`, `loading`, `ready` with `shield.backend`, or `missing` with `shield.modelsMissingReason`.
- `shield.paused`, and `shield.pausedUntil` for a timed pause (null: until resumed).
- `shield.frontApp`: the package the shield thinks is in front.
- `shield.settings`: target, hide all people, sensitivity, mode, hide people, cover ads. As the build runs them (decision 0011 fallback).
- `shield.skipsLastMinute`: each skip reason (0036, amended) with its count over the last minute, highest first.

Example:

```json
"recordingSeconds": 4,
"shield": {
  "accessibilityConnected": true,
  "state": "running",
  "models": "ready",
  "backend": "detector gpu, classifier cpu, face path off",
  "paused": false,
  "frontApp": "com.instagram.android",
  "settings": { "target": "WOMEN", "hideAllPeople": false, "sensitivity": 0.6, "mode": "SMART_STRICT", "hidePeople": true, "coverAds": true },
  "skipsLastMinute": { "capture_in_flight": 41, "rate_limit": 12, "not_front_app": 3 }
}
```

- `SkipCounts` counts every skip, with the debug log on or off. One slot per second for a minute: fixed memory. The logcat lines stay rate-limited and debug-only.
- `ShieldDiagnostics.report` holds the state. The shield writes it; the freeze reads it on its IO thread.
- No new personal data: package names, settings and counts only. No screen text and no list of other apps.

**Share.** The share intent stays `ACTION_SEND` with the zip, so WhatsApp and Drive still work. It also sets `EXTRA_EMAIL` to `ghadd.support@gmail.com` (`R.string.support_email`) and the subject "Ghadd report <id>" (Arabic: «تقرير من تطبيق غضّ <id>»). Email apps fill both in. The user still chooses to send. The privacy policy and `docs/store/play-console.md` say so.

## Amended by 0055 (2026-12-19): light mode

- `report.json`, `shield`: `genderModelMs` (one gender-model run when the models opened) and `lightModeActive`, next to `backend`. `shield.settings` adds `safetyCheckFirst`, `lightMode` (`AUTOMATIC`, `ON` or `OFF`) and `coverRest`.
- `log.json`, per capture: `settings.lightMode` (light mode ran for this capture), `settings.coverRest` and `genderModelMs`.
- New rules per person: `REST_COVERED` and `REST_SHOWN`, for people light mode does not check.
- The logcat line says `light` after the people count.
- No new personal data: a time in ms and two settings.

## Amended by 0057 (2026-12-20): which gender model runs

- `report.json`, `shield.genderModel`, once the models are open:
  - `inUse`: `default` or `gpu`. `preparing`: true while the graphics chip compiles in the background.
  - `gpuNotUsed`: `no file`, `fast phone`, `compile failed`, `not faster`, `crash guard` or `waiting for download`.
  - `detail`: the file problem, or LiteRT's error text. One line, at most 300 characters.
  - `compileMs`, `runMs`, `defaultMs`. `cache` and `cacheSaved` were removed with the compile cache (0057, amended 2026-12-20).
  - `download`: the Wi-Fi download of the graphics chip model (0057, amended 2026-12-20). `state` is `not needed`, `waiting for wifi`, `downloading`, `downloaded` or `failed`. `bytes` while downloading, `size` from `models.json`, and `reason`: why not needed, or why it failed.
  - `gpuBackend`: the backend the app asked LiteRT for (`automatic`).
  - `chip`: `socManufacturer` and `socModel` (Android 12 and later, else null) and `hardware`, from `android.os.Build`.
- `shield.genderModelMs` is the time of the model in use. After a switch that is the graphics chip's time.
- `report.json` already has the phone's model and Android version. They are not repeated.
- `log.json`, per capture: `genderModel` (`default` or `gpu`). The logcat line says `gender-gpu` after the people count.
- No new personal data. Every phone of one model has the same chip names. Nothing is sent automatically.

Example after a failed compile:

```json
"genderModel": {
  "inUse": "default",
  "gpuNotUsed": "compile failed",
  "detail": "LiteRtException: Failed to compile model",
  "defaultMs": 1217,
  "gpuBackend": "automatic",
  "chip": { "socManufacturer": "Samsung", "socModel": "Exynos 9611", "hardware": "exynos9611" },
  "download": { "state": "downloaded", "size": 77837520 }
}
```

## Amended by 0058 (2026-12-20): the floating pause button

- `report.json`, `shield.settings` adds `pauseButton` (the switch) and `pauseButtonHidden` (the user dragged the button to its X).
- No new personal data: two settings.

## Amended by 0059 (2026-12-20): Hide people while scrolling

- `report.json`, `shield.settings.hidePeople` keeps its name. It now means "Hide people while scrolling", as the shield runs it.
- False: people are checked only in special cases, a full-screen ad, a Reels player or a Sponsored post. Switch-off settings with no special case left report true.
- `log.json`, per capture: a new field `specialCase`, `"ad"`, `"short_video"` or `"sponsored"`. Null with the switch on.
- The logcat capture line adds `people_off <case>` then.
- A new debug line: `capture people_off <case> <package>`, at most every 2 s per case and app.

## Amended by 0060 (2026-12-20): ad peeks on Android 11 to 13

- `log.json`, per capture: `adPeek` (attempt, uncovered and screenshot times, cover in frame, people, finding, verdict, restored at request or answer). Null for other captures.
- `report.json`, `shield.adPeeks`, only after a peek: count, failed, min, median and max times, and the last 20 peeks.
- The logcat line adds the peek line. A new skip reason: `ad_covered`.
- `report.json` `android` says "shield acts as SDK 33" in a debug build acting as Android 13.
- No new personal data: times and counts.

## Amended by 0061 (2026-12-21): cover look fields

- The settings block records `coverLook`: `SOLID` or `BLURRED`, the look in use.
- It records `blurStrength` (0 to 100) and `blurCellDp`, the blur's cell size.
- The first version's `frostStrength`, `frostRadiusDp` and `frostedCovers` fields are gone.
- The "analysis:" debug log line ends with the blur times in microseconds.

## Amended (2026-12-21): how each cover was clipped

Decision 0039 (amended 2026-12-21) clips a person's cover to their photo or video, or limits it by their face.

- `log.json`, per hidden person: `clip` with `by` (`media`, `face` or `none`), `areaBefore` and `areaAfter`.
- The areas are in square screen pixels. They hold the margin, inside the window and the app area, without motion.
- The check that first finds a person says `none`: its media view is looked up after the check.
- The logcat capture line adds `clipped #98 media 64%` for each clipped cover: the share of the area kept.
- No new personal data: areas only.

## Amended (2026-12-21, later): split covers, trims and dropped boxes

Decision 0039 (cover box tuning, 2026-12-21) splits covers, trims their trailing edge and skips giant weak boxes over several pictures.

- `log.json`, per hidden person, `clip` adds `parts`: the covers drawn for the person. A split says `by: split`.
- `clip.trims`: frames drawn with the trailing edge trimmed, since the last check and up to this one.
- A giant weak box over several pictures says `by: skipped`, `reason: "spans 2 pictures"`, and `parts` is that count.
- Each capture adds `giantWeakSkipped`: giant weak boxes drawn with no cover.
- The logcat capture line adds `skipped giant #12 spans 2 pictures`, `clipped #12 split 2 78%` and `trimmed #12 x5`.
- No new personal data: counts only.

## Amended (2026-12-22): the note in the email, and Send by email

Ahmed, after sending a report: the note was only inside the zip, and Share listed every app before the email app.

- **Send by email** is the main button of a saved report. It opens email apps only: `ACTION_SEND` with the zip, and a `mailto:` selector. The phone's only email app, or the user's default one, opens at once. With several and no default, Android asks once and offers "Always".
- Without an email app, it opens the share sheet.
- **Share** stays next to it for WhatsApp, Drive and other apps.
- The email's text is the user's note. The zip still has `note.txt`.
- The note on screen is saved before the zip is made. Before, both ran at once and the zip could miss the last edit.
- The subject is "Ghadd report <id>" in every language. The support inbox has a filter on it, because reports went to Spam.
- The user still presses send in the email app. The privacy policy and `docs/store/play-console.md` say so.
- Sending time is the email app's: a report of 13 captures is 0.7 MB. Leaving out `boxes.jpg` would halve it, but the boxes are what a reviewer reads first.

## Amended (2026-12-23): Send a report from Home, and empty reports

From the design council's review of the screens, approved by Ahmed (changes 40 and 41).

- "Someone was missed?" on Home has a small **Send a report** link (Arabic: «إرسال تقرير») under its two fixes. It is a link, not a third filled button.
- It shows only while reports are on and the last minute holds a capture. Ghadd's own screens are not captured, so the minute runs from the last app.
- A tap saves the last minute at once, closes the sheet and opens Reports. Nothing is sent: the user adds a note and sends it from there.
- If the minute runs out while the sheet is open, the report is saved empty and Reports says so.
- The Reports text now says that a report holds screenshots and screen text. It opens right after the link, so the user reads it before sending.
- A report with no captures says "Nothing was recorded, so this report may not help." instead of "0 screen checks". It can still be sent: `report.json` has the shield's state.
