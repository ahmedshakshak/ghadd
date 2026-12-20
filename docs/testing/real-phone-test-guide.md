# Real-phone test guide (v1.0.0)

Use Ghadd on your own phone for 3 to 5 days before the release. Find crashes, broken network features, wrong covers, misses, battery cost and speed. Then send back the report at the end of this page.

## 1. Before you start

- You need Android 11 or later. Cover-first ("Cover risky moments first") needs Android 14 or later. Android 11 to 13 cover only full-screen ads first, with a short peek (decision 0060).
- Write down the phone model, the Android version and the maker's skin (for example One UI, HyperOS).
- Install the test APK: `dist/ghadd-1.0.0-arm64-v8a-test.apk`.
  - It is the release build (minified, pinned models), signed with a local test key.
  - sha256: `e51b35da0eb1c928cd518b4b9289326583bb8f0e3db28db35f1a8511464156fd`.
  - Use `ghadd-1.0.0-universal-test.apk` only if the phone is not 64-bit ARM.
  - Smoke-tested on an Android 16 emulator on 2026-12-16: onboarding, filter, safe search, every screen, shield cover, pauses. No crash and no R8 breakage.
  - `dist/` is not in git. Rebuild with `cd android && ./gradlew :app:assembleApkRelease`, then sign a test copy with the debug key (`apksigner sign --ks ~/.android/debug.keystore`).
- **Important:** the real release uses a different signing key. Before you install the real release, uninstall the test app. Its settings are then lost.
- Turn off other filter apps and VPN apps for the test. Note which ones you normally use.

## 2. Install

**Option A, from the phone:** open the APK file. Allow your file app or browser to install unknown apps when Android asks.

**Option B, with adb:** turn on USB debugging in Developer options. Then run:

```bash
adb install -r dist/ghadd-1.0.0-arm64-v8a-test.apk
```

**Restricted setting (Android 13 and later):** Android blocks the accessibility switch for apps installed from a file. If the switch is grey:

1. Open Android Settings, then Apps, then Ghadd (App info).
2. Tap the three-dot menu.
3. Choose "Allow restricted settings".
4. Try the switch again.

An app installed with adb does not get this block.

## 3. Set up

1. Open Ghadd. Choose the language and whom to hide: Women, Men or All people.
2. Read the site filter screen. Tap "Agree and turn on". Accept the notification permission and the VPN dialog.
3. Read the screen shield screen. Tap "Agree and open settings".
4. Turn on Ghadd in Accessibility settings. Ghadd comes back to the front.
5. Make Ghadd the always-on VPN: Android Settings, then Network, then VPN, then the gear next to Ghadd, then "Always-on VPN". Leave "Block connections without VPN" off for this test.
6. In Ghadd, open Settings, then "Keep Ghadd running". Do the steps for your phone maker.
7. Set Android's Private DNS to Automatic or Off.
8. Open Settings, then "Help improve detection". It is on in test builds. Leave it on, so "Report a miss" works.

## 4. Checklist

Use the phone as normal. Also do each check below at least once. Mark each one as OK or write what happened.

### Site filter

| # | Do this | Expected |
| --- | --- | --- |
| F1 | Open a known adult site in Chrome | It does not load |
| F2 | Search Google for anything | SafeSearch is on and locked |
| F3 | Open YouTube (app and website) | Restricted Mode is on (Moderate) |
| F4 | Open Recent activity in Settings | Blocked sites show, with the list that blocked them |
| F5 | On a blocked row, tap "Always allow this site", then open it | It loads within about a minute |
| F6 | Switch between Wi-Fi and mobile data | Filtering works on both |
| F7 | Join a Wi-Fi with a login page (café, hotel) | The login page opens |
| F8 | Make a Wi-Fi call or a normal call | It works |
| F9 | Use banking apps, Play Store updates, Maps, WhatsApp calls, Android Auto | They work |

### Screen shield

| # | Do this | Expected |
| --- | --- | --- |
| S1 | Browse image pages in Chrome | Target people are hidden; others may also be hidden. A wrong label may show for a moment |
| S2 | Scroll the Instagram or Facebook feed and Reels | Covers follow the photos in every app; nothing stays over text after you stop |
| S3 | Scroll YouTube Shorts and a TikTok-style feed | The start of each video is covered first (Android 14+) |
| S4 | Find a Sponsored post on Instagram or Facebook | Only that post is covered first, for about a third of a second, then shown. People in it keep their own covers. The rest of the feed stays visible. The cover moves with the post while it shows. Scrolling on, the post is not covered again. Scrolled away, it leaves no cover behind. |
| S4b | In Advanced, switch "Hide people while scrolling" off. Scroll the Instagram or Facebook feed, then find a Sponsored post | The feed is not checked: people in normal posts show. A Sponsored post is covered first, then shown; people inside it get their own covers, people outside it do not. Then open Reels or Shorts: people are covered on every swipe. Then open a game with a full-screen ad: it is covered and checked as in S5. Switch it back on after the test |
| S5 | Play a free game with full-screen ads | The ad is covered first ("Checking this ad…") and shown after 3 safe checks, at least 2 s in. If a person is found, it stays covered ("An ad is playing. It stays covered until it ends."). Ways out: a gap over the ad's own X, the four corners 5 s after the ad opened, the edges after your delay (default 30 s), Android's Back. Ghadd presses nothing. With "Help improve detection" on, `adb logcat -s GhaddDebug` shows an `ad x …` line per check |
| S5b | Android 11 to 13 only: play a free game with full-screen ads | The ad is covered at once. About 2 s later it flashes for a moment (the peek). Nobody in it: it shows, and a person who appears later covers it again. A person in it: it stays covered ("An ad is playing…"), the corners open after 5 s, Back works. `adb logcat -s GhaddShield` shows one `ad peek 1: uncovered … ms, screenshot … ms, …` line per peek. Note the uncovered times, and whether a line says `cover in frame` |
| S6 | Pull down the notification shade over a covered picture | The shade has no cover on it |
| S7 | Type with the keyboard over a page with people | Covers still work |
| S8 | Open a banking app with the shield on | It opens. If not, tap Pause next to Screen shield on Home, and note the app name |
| S9 | Tap "Let the shield ignore <app>" on Home, then Undo | The app is ignored, then filtered again |

### Robustness

| # | Do this | Expected |
| --- | --- | --- |
| R1 | Restart the phone | The filter comes back on by itself |
| R2 | Leave the phone idle overnight, with battery saver on | The filter and the shield are still on in the morning |
| R3 | Pause the Site filter for 15 minutes, then tap "Turn back on" | Sites are filtered again at once |
| R4 | Start another VPN app (for example a work VPN) | Ghadd shows "Another VPN app is on". It does not stop the other VPN |
| R5 | Stop the other VPN, then tap "Use Ghadd's filter" | The filter comes back |

## 5. Measure

- **Speed:** open About and long-press the version. Diagnostics opens. At the end of each day, write down the three "Time to cover" rows (p50, p95, samples) and the "Where the time goes" rows. The budgets are 100, 400 and 250 ms (decision 0035).
- **Battery:** Android Settings, then Battery, then Battery usage. Write down Ghadd's share of the day and that day's screen-on time.
- **Data:** Android Settings, then Network, then Data usage. Write down Ghadd's use. Expect a few MB per week for list updates.
- **Feel:** note any lag, choppy scrolling or heat.
- **Classifier speed variants (weak phones):** run the Models workflow by hand with `speed_variants`. Its `classifier-variants` artifact has `report.md`, `phone-test.md` and one models folder per variant. `phone-test.md` says how to build a test app with a variant. These files are a benchmark; they never ship.

## 6. Record wrong covers and misses

Do not take screenshots of people. With "Help improve detection" on, Ghadd keeps the last minute on the phone for a report (decision 0046). It sends nothing by itself. Share a report yourself only if you want to.

- **Wrong cover** (a person you did not choose to hide is hidden): tap "Wrong cover?" on Home. Also write a line.
- **Miss** (a person you chose to hide is visible): tap "Report a miss" in the notification Ghadd shows while "Help improve detection" is on, or in Diagnostics. Add a note and share it from Reports. Write the app, whether it was a flash or stayed visible, and any of these tags: veiled, back view, small, partly visible, drawing or cartoon, video, ad.

These cases become the evaluation set for the next model (handover, next steps).

## 7. If something breaks

- **No internet:** tap Pause next to Site filter on Home, or switch off the VPN in Android settings. Write down what stopped working.
- **Covers stuck on screen:** tap Pause next to Screen shield on Home. If that does not help, switch Ghadd off in Accessibility settings.
- **Crash:** write down the time. With adb, save the logs:

```bash
adb logcat -d -b crash > ghadd-crash.txt
```

```bash
adb logcat -d > ghadd-full.txt
```

## 8. Release gate

Release v1.0.0 when all of these are true:

- No crash.
- No broken phone feature (F7 to F9, S8).
- The filter works on Wi-Fi and mobile data (F1 to F6).
- On a still screen, no person you chose to hide stays visible. Short flashes while scrolling are known (Android allows about 3 screenshots per second).
- On Android 14+: "Cover first" p95 is 100 ms or less, and "Screenshot to detection result" p95 is 250 ms or less.

Battery and data have no gate yet. We measure first, then set a budget from the numbers.

## 9. Report template

Copy this, fill it in, and send it back (or save it as `docs/testing/<date>-phone-<model>.md`).

```markdown
# Phone test: <model>, Android <version>, <skin>

- Days tested:
- Whom to hide: Women / Men / All people
- How the shield hides: Blur / Cover risky moments first / Cover every change first
- Always-on VPN: yes / no

## Checklist
| # | OK? | Notes |
| --- | --- | --- |
| F1 | | |
| F2 | | |
| F3 | | |
| F4 | | |
| F5 | | |
| F6 | | |
| F7 | | |
| F8 | | |
| F9 | | |
| S1 | | |
| S2 | | |
| S3 | | |
| S4 | | |
| S5 | | |
| S6 | | |
| S7 | | |
| S8 | | |
| S9 | | |
| R1 | | |
| R2 | | |
| R3 | | |
| R4 | | |
| R5 | | |

## Diagnostics (end of each day)
| Day | Cover first p50/p95 (n) | Cover after a check p50/p95 (n) | Screenshot to result p50/p95 (n) | Slowest stage |
| --- | --- | --- | --- | --- |
| 1 | | | | |

## Battery and data
| Day | Ghadd battery % | Screen-on time | Ghadd data |
| --- | --- | --- | --- |
| 1 | | | |

## Wrong covers
| App | What was covered | How often |
| --- | --- | --- |

## Misses
| App | Flash or stayed | Tags (veiled, back view, small, partial, drawing, video, ad) |
| --- | --- | --- |

## Crashes and broken features
- 
```
