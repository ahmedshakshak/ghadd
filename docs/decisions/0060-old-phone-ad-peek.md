# 0060. Android 11 to 13 cover full-screen ads, then peek at them

- **Status:** Accepted 2026-12-20 (not shipped yet; measured on an Android 16 emulator acting as Android 13, not on an Android 11 to 13 phone)
- **Date:** 2026-12-20
- **Type:** Technical
- **Affects:** `core:policy` (`AdPeek`, `AdPeekPlan`, `PeekFinding`, `PeekVerdict`, `RiskEvaluator`, `AdCoverController.settleChecks`), `core:model` (`HidePeopleWhileScrolling.kt`: `hasSpecialCases`), `feature:shield` (`ShieldController`, `AdPeekSequence`, `CoverInFrame`, `OverlayScene.peek`, `OverlayRenderer.watchFrame`, `ShieldRuntime.capturePeek`, `ShieldHost.shieldApiLevel`, `FrameAnalysis.shownRules`, `report/PeekLog`, `report/ShieldReportState`, `report/CaptureLog`, `report/SkipLog`), `app` (`AdvancedShieldScreen`, `SettingsViewModel`, `ChoiceScreens`, `AppContainer`, `GhaddApp`, `SystemEnvironment`, `src/debug` and `src/release` `ShieldApiOverride`, `strings_ad_peek.xml` in English and Arabic, two changed strings), `docs/store/play-console.md`, `docs/store/play-disclosures.md`, `fastlane/metadata`, `docs/testing/real-phone-test-guide.md`. Amends 0005, 0009, 0014, 0021, 0029, 0036, 0046, 0047 and 0059.

## Context

Android 14 and newer cover a full-screen ad at once. The shield then checks the ad's own window, which never shows Ghadd's cover (0005). Android 11 to 13 have only a screenshot of the whole display. It shows Ghadd's cover, so the shield could not check a covered ad. So those phones covered no ad, and the ad rows were dimmed. The shield already knows when an ad opens and closes from the screen's layout, with no screenshot. Only the people check and the X search need pixels. Ahmed approved a short peek on 2026-12-20 and accepted a short flash of the ad.

## Decision

### Scope

- Only Android 11 to 13 (API 30 to 33): `AdPeek.appliesTo`. Android 14 and newer behave as before.
- Only full-screen ads. Reels, Shorts and Sponsored posts still need Android 14: they need a check on every change.
- Both cover-first modes cover the ad, as on Android 14. People elsewhere still fall back to Blur (0009).
- Blur after it shows covers no ad. Cover full-screen ads off covers no ad. A build without ad covering (0011) covers no ad.
- No models: no ad cover on these phones, as before (0036). A peek needs the models.

### The peek

1. The ad opens: the whole ad is covered at once, with "Checking this ad…".
2. Nothing is captured under the cover: a display screenshot would show it. Debug logs say `skip ad_covered`.
3. The first peek comes 2 s after the ad opened. That is when an ad settles on Android 14 (item 23). An ad's first frames often show a loading screen, and an ad with nobody shows after 2 s on Android 14 too.
4. The peek goes through the normal capture scheduler. So it keeps Android's limit of about 3 screenshots a second.
5. Every Ghadd cover in the overlay window is lifted: the ad cover and any person covers. The window stays, and draws nothing. So the covers come back in one frame.
6. The person covers are lifted too. They are fed back to the tracker as "held" boxes (0029), so a second peek could never check the person under them. `FrameMask` paints out only the pause button (0058).
7. A frame-commit callback says when the frame without covers went to the system. One more display frame passes, so it is on screen. Then the display screenshot is requested.
8. The covers come back the moment the request went out. Android takes the screenshot before the new frame reaches the screen, nearly always (see "When the cover can come back").
9. The frame is checked: Ghadd's slate cover over 70% of the covered area means the peek failed. The frame is then not checked for people.
10. A failed peek is tried once, 2 s later. That retry brings the covers back only when Android answers.
11. Whatever happens, the covers come back after at most 500 ms.
12. The peek frame is checked like any frame: mode, sensitivity, Safety check first, light mode, Cover the rest, the gender model in use. It is also searched for the ad's X, as every capture under an Android 14 ad cover is (0014).

### When the cover can come back

- Platform code, Android 11 to 13: `takeScreenshot` posts the capture to the system server's main thread and returns. That thread asks SurfaceFlinger, which captures the frames it last put on screen. Nothing tells the app when that happened, except the answer.
- A frame Ghadd draws reaches the screen one or two display frames later. That is the margin for restoring early.
- Measured on the emulator (Android 16, 60 Hz, acting as Android 13): restoring at the request failed 2 times in 39 peeks. Restoring at the answer failed 2 times in 25 peeks; both failures came from a stalled render thread and from `dumpsys SurfaceFlinger` blocking the screen, not from the restore time.
- Restoring at the request halves the flash. A failure is caught and retried at the answer. So the expected flash is far shorter, and the worst case stays bounded.

### Decision table

| Peek | What the frame shows | What follows |
| --- | --- | --- |
| 1 | Someone to hide: a target answer at the sensitivity, All people, or the rest light mode covers | Covered to the end |
| 1 | Nobody, or only people the hide policy shows, on a frame with content | Uncovered |
| 1 | Only people not decided yet (hidden "not sure yet", or shown "checking" with Safety check first off) | One more peek, 2 s later |
| 1 | Nobody, on a blank frame (the ad loading) | One more peek, 2 s later |
| 1 | No frame to check: Ghadd's cover in it, a failed screenshot, or a model error | One more peek, 2 s later |
| 2 | Someone to hide | Covered to the end |
| 2 | Nobody | Uncovered |
| 2 | Only people not decided yet | Covered to the end (since 2026-12-22, also with Safety check first off: 0053) |
| 2 | A blank frame | Covered to the end, as Android 14 keeps a blank ad covered (item 23) |
| 2 | No frame to check | Covered to the end |

- At most two peeks per ad. A failed peek counts.
- "Keep it covered to the end" means no peek at all, and no capture.
- A capture that started before the cover rose may find someone to hide. Android 14 would flag the ad on it too. The ad then stays covered, with no peek. The log says `ad peek skipped`.
- A static ad gives the same frame twice. The same pixels give no new vote (0042). So a person not decided yet stays so on the second peek.

### After a peek

- Covered to the end: the label says "An ad is playing. It stays covered until it ends." No more capture comes.
- The corners open 5 s after the ad opened, never over a person the peek found. The edges open after the user's delay. Android's Back works. A cut-out over a Close button found in the element tree, or an X found in a peek frame, works as on Android 14.
- No once-a-second X search: a covered ad gets no capture. The tree is still read for Close labels.
- Uncovered: the normal capture loop checks the open ad as often as Android allows. The Android 14 rule holds: anyone who then needs hiding covers the whole ad until it ends, with no more peeks.

### Hide people while scrolling (0059)

- On these phones a full-screen ad is now a special case. The switch may go off while Cover full-screen ads is on and the mode covers first.
- Off then checks people only in full-screen ads. With Cover full-screen ads off, the switch off is refused as before.

### Logs and reports

- One `GhaddShield` info line per peek, always on: `ad peek 1: uncovered 36 ms, screenshot 40 ms, people 1 (target), keep covered`.
- Uncovered: from the frame without the cover to the frame with it again, both by their frame-commit time. On the emulator it matched SurfaceFlinger's present times within about 5 ms.
- Screenshot: from the request to Android's answer.
- Debug mode adds `ad peek frames: hidden at <ns>, restored at <ns>, restored at the request`. The times are `System.nanoTime`, the clock of `dumpsys SurfaceFlinger --latency`.
- `log.json`, per capture (0046): `adPeek` with `attempt`, `uncoveredMs`, `screenshotMs`, `coverInFrame`, `screenshot`, `people`, `blank`, `finding`, `verdict`, `restored`. Null for other captures.
- `report.json`, `shield.adPeeks`, only after a peek: `count`, `failed`, `uncoveredMs` and `screenshotMs` (min, median, max) and the last 20 peeks with their age in seconds.
- New skip reason `ad_covered`.

### Screens and words

- On Android 11 to 13 the ad rows are no longer dimmed: Cover full-screen ads, When an ad has nobody to hide, Show an ad's close button after, Corner peek, Hole over the ad's X.
- Sponsored posts and Start of Reels and Shorts stay dimmed with "Needs Android 14 or newer."

| String | English | Arabic |
| --- | --- | --- |
| `advanced_ads_peek_note` (new, under Cover full-screen ads, Android 13 and older only) | On Android 13 and older the shield lifts the cover for a moment to check the ad. The ad may flash. | في أندرويد 13 وما قبله يرفع ستر الشاشة الغطاء لحظةً قصيرة ليفحص الإعلان، فقد يظهر الإعلان خلالها. |
| `advanced_both_off_body_old` (changed) | On Android 13 and older, without Hide people while scrolling, the shield checks people only in full-screen ads. Cover full-screen ads is off now, so the shield would do nothing. You can pause the shield instead, until you turn it back on. | في أندرويد 13 وما قبله، من دون «إخفاء الأشخاص أثناء التمرير» لا يفحص ستر الشاشة الأشخاص إلا في إعلانات ملء الشاشة. ولا تعمل «تغطية إعلانات ملء الشاشة» الآن، فلن يفعل ستر الشاشة شيئًا. ويمكن بدلًا من ذلك إيقافه مؤقتًا حتى استئنافه يدويًا. |
| `warn_old_android_body` (changed, How the shield hides) | On this phone only full-screen ads are covered first. The shield lifts the cover for a moment to check the ad, so the ad may flash. Everything else works like Blur after it shows: content may show for a moment before it is hidden. | على هذا الهاتف لا تُغطّى أولًا إلا إعلانات ملء الشاشة. ويرفع ستر الشاشة الغطاء لحظةً قصيرة ليفحص الإعلان، فقد يظهر الإعلان خلالها. وفي غير ذلك يعمل مثل «تمويه بعد الظهور»، فقد يظهر المحتوى لحظةً قبل إخفائه. |

- On Android 11 to 13 in Blur after it shows, the dialog now shows the Blur text: that mode has no risky moments.

### Testing on a newer emulator

- Debug builds only: `adb shell setprop log.tag.GhaddActAsAndroid13 DEBUG` makes the shield and its screens act as Android 13.
- It is read once per process. Restart the app and the accessibility service after a change.
- The guard is the build type. `app/src/debug` holds the switch. `app/src/release` holds a copy that returns the phone's own version. So no release build, test release builds included, contains it.
- Real API checks, such as `takeScreenshotOfWindow`, still read `Build.VERSION.SDK_INT`.
- A debug report then names it: "shield acts as SDK 33".

## Consequences

- Old phones now cover full-screen ads. People in ads are hidden there.
- Each peek flashes the ad. Emulator, 39 peeks restoring at the request: uncovered 19 to 64 ms, median 36 ms (in-app). Frame by frame in four screen recordings: 23 to 55 ms, median 42 ms (15 peeks). Screenshot latency 13 to 98 ms, median 40 ms. Restoring at the answer: 49 to 115 ms, median 66 ms (24 peeks).
- An ad with nobody in it flashes, comes back for about 50 to 100 ms while the frame is checked, then shows.
- An ad with a person: the person shows during the peek. The ad then stays covered.
- After a reveal, a person who appears can show for up to about half a second before the cover comes back, as on Android 14.
- No capture runs under a covered ad, so a covered ad costs no battery on these phones. But a found X is not followed once the peeks end.
- A person who moves into an open corner after the peek is not seen.
- Play: the reviewer may see the ad flash. The declaration now says so (`docs/store/play-console.md`).
- Emulator finding, not caused by this change: in some service sessions every display screenshot came back black. The GPU frame path of `FrameReader` returned black images without an error, so no software fallback ran. A restart of the service fixed it. The peek then sees a blank frame: covered to the end, by the table. Worth a separate look on real Android 11 to 13 phones.
- Not checked: a real Android 11 to 13 phone, a real ad SDK, TalkBack.
- Unit tests: `AdPeekTest`, `AdCoverControllerTest`, `RiskEvaluatorTest`, `HidePeopleWhileScrollingTest`, `AdPeekSequenceTest`, `ShieldControllerTest`, `PeekLogTest`, `SettingsViewModelTest`, `AdvancedShieldScreenTest`, `AdPeekArabicTest`.

## Alternatives considered

- **A peek every 5 s while the ad shows (the first idea):** more flashes, and the layout already says when an ad ends.
- **Hide only the ad cover:** person covers would hide the person from a second peek, as held boxes.
- **Restore only at the answer:** about twice the flash, measured.
- **Skip the screenshot when the frame commit was not confirmed:** the frame check is the real proof, and the commit callback can be late.
- **Peek at once when the ad opens:** its first frames are often a loading screen.
- **Treat a second blank frame like "not sure":** with Safety check first off a broken capture would show the ad unchecked.
- **Flags or a settings switch for the debug override:** a switch in Settings could ship. The debug source set cannot.
