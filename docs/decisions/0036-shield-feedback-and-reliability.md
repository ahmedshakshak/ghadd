# 0036. Shield feedback and reliability: fail closed, wrong covers, staying alive

- **Status:** Accepted (amended 2026-12-16 by phone review item 15: shown ads, DNS hints; by item 25: the shield never stops without a word; amended by 0060: no ad cover without models on Android 11 to 13)
- **Date:** 2026-12-16
- **Type:** Technical
- **Affects:** `feature:shield` (`ShieldController`, `ShieldHost`, `AdRulesProvider`; item 25: `ShieldRuntime`, `ShieldWindows`, `CaptureScheduler`, `FrontAppWatch`, `report/SkipLog`), `app` (Home, Settings, About, Diagnostics, "Keep the shield running", the stop notice). Amends 0029: the "3 failed captures" rule and "no models: hide nothing".

## Context

The competitor research (`docs/research/competitors.md`) ranks four problems for v1. Late covers (lesson 1): fail closed when detection errors or lags. Wrong covers (lesson 3): users need a fast way out. OEM battery killers (lesson 4) switch the shield off without a word. Banking apps (lesson 7) refuse to run beside accessibility services. Decision 0029 dropped the cover after 3 failed captures and hid nothing without models. Both let content through at the riskiest moments.

## Decision

**Fail closed at HIGH risk** (Smart Strict and Strict everywhere, Android 14+):

- The cover-first shroud goes up in the accessibility event call, before any capture. Tests pin the order.
- It also goes up while models load, when they are missing, and on a revealed ad's next structural change.
- A failed capture or a model that throws keeps the cover. The capture is retried.
- An unchecked shroud lasts at most the user's close-button delay (10, 20 or 30 s; 0014). A successful check restarts that timer.
- After it lapses, no new unchecked shroud rises in that window until a check succeeds or another window comes to the front. The user is never trapped.
- Without models, a full-screen ad stays covered; its edges uncover after the delay (0014). The state stays `ModelsMissing`.
- Blur mode and Android 11 to 13 are unchanged: no models, no work.
- The shield never acts for the user and never adds a "tap to reveal" control. Overlays pass touches through.
- Protected screens (`FLAG_SECURE`, often banking) are still left alone (0005, 0029).

**Wrong-cover feedback:**

- Home shows "A cover in ⟨app⟩ was wrong" for the last app the shield watched. One tap adds 1 to a count for that app.
- It then points to the existing "Let the shield ignore ⟨app⟩" button just below (0031).
- The count is the only thing stored: package name and number, in app-private preferences. No picture, no screen text, nothing sent (0006). Backup is off.
- The filter notification has one app-supplied button, used by the shield pause (0031). "This was wrong" stays on Home; tapping the notification opens Home. A second button needs a `feature:vpn` change.
- The Diagnostics screen (0035) lists the counts and can clear them.

**Keep the shield running** (Settings):

- Shows whether Ghadd is exempt from battery optimization (`PowerManager.isIgnoringBatteryOptimizations`).
- Opens the system list with `Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS`. No permission is needed.
- Ghadd does **not** declare `REQUEST_IGNORE_BATTERY_OPTIMIZATIONS`. Android's guide (developer.android.com, "Optimize for Doze and App Standby", read 2026-12-16) says Play prohibits direct exemption requests unless Doze breaks the app's core function. Its examples are chat apps that cannot use FCM, safety apps, task automation and some device companions.
- Short steps per maker from `Build.MANUFACTURER` and `Build.BRAND`: Xiaomi (Redmi, POCO), Samsung, Huawei (Honor), OPPO (realme), vivo (iQOO), OnePlus, and a generic list. Each links to its dontkillmyapp.com page.
- Menu names differ by version. The screen says to skip a step it cannot find.

**Stop notice** (`ShieldWatchdog`):

- Runs whenever the app's process runs: the filter's foreground service, the app, or a list refresh.
- If Android lists our service as enabled but it has not been connected for **30 s**, post one notification. It covers OEM killers, crashes and process death.
- A user who switched the service off in settings gets nothing (0013). A user pause is not a stop.
- Wording is calm and blames no one: "Your phone stopped it, often to save battery."
- Tapping it opens Accessibility settings. Its button opens "Keep the shield running".
- Channel "Screen shield status", default importance, alerts once. Without notification permission nothing is shown.
- `onInterrupt` only interrupts spoken feedback; it does not mean the service stopped. The watchdog ignores it.

**Over-the-air ad rules:**

- `AdRulesProvider` is one source of `ad_rules.json`. The bundled asset is one; `ShieldHost.adRulesProviders` adds downloads.
- Every source is parsed with the 0021 rules. The highest readable `version` wins. Ties go to the download.
- A rejected download (`MALFORMED`, `INVALID`, `APP_TOO_OLD`) falls back to the asset. A stale download never beats a newer bundled file.

## Consequences

- No content shows at a HIGH-risk moment because a model failed, at the cost of up to 30 s of cover.
- Without models, Smart Strict covers ads, Sponsored posts, Reel starts and DNS-hinted changes for the delay. The Home card says so.
- Strict everywhere with a broken model covers each new window for the delay. It is beta and off by default.
- Wrong-cover counts give a local signal for tuning; they cannot show what was wrong. A user-started export still needs a decision (research, section 4).
- The battery steps are not checked on real phones yet.
- The watchdog cannot run while an OEM keeps the whole process dead. The notice then comes at the next app start.
- No periodic job checks the service: it would be stopped by the same killers.

## Alternatives considered

- **Keep 0029's "drop after 3 failures":** about one second, then content shows at the riskiest moment.
- **Keep the cover until a check succeeds:** traps the user when models are broken.
- **"Tap to reveal" on the cover:** overlays must pass touches through, and the shield never acts for the user (0014).
- **Direct `ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS` prompt:** Play policy risk; a screen filter is not a listed use case.
- **Store a screenshot with each wrong-cover report:** breaks 0006.
- **A "This was wrong" button on the filter notification:** needs a second app-supplied action in `feature:vpn`. Left for later.

## Amended (2026-12-16, phone review item 15)

- A revealed ad no longer gets a cover-first shroud on its next structural change. The shield checks a shown ad about 3 times a second instead, and a person who needs hiding covers it until it closes (decision 0014, amended).
- A DNS ad hint no longer raises a cover-first shroud (decision 0009, amended). Without models, Smart Strict covers ads, Sponsored posts and Reel starts; DNS-hinted changes are not covered.

## Amended (2026-12-16, phone review item 25): the shield never stops without a word

At 20:19 Facebook was in front, the shield was on and not paused, yet nothing in Facebook was checked since 20:17. The service had reconnected at 20:16:52, after a failed `uiautomator dump`. Facebook sent no new window event, and the front app was never named. Switching to Ghadd and back fixed it.

**The front app is always known.**

- On every connect, the controller reads the front app from Android's window list. The active app window wins; else the top one.
- A share sheet or picker is passed over: the app below it is the one the user is in (item 21). Our own app counts as a front app; the shield then rests.
- A failed read is tried again after 0.2 s, doubling to 5 s, until it works. An app window event that names the front app ends the tries.
- While the screen is off there are no tries. The screen coming on starts them again.

**Self-heal.**

- The shield watches events that should lead to a capture: events of the front app while it runs, and events of other apps. System UI and our own app do not count.
- When such events keep coming and no capture starts for **3 s**, the front app is read again.
- Another app in front: it becomes the front app and is checked at once.
- The same app: the running capture is dropped, as a screenshot that never returned would be, and a new one starts. Covers stay.
- A pause, the screen, settings or a window change start the 3 s again. A paused shield and an app the shield ignores never heal.
- Each heal logs a warning (tag `GhaddShield`).

**Skip reasons (debug mode).**

- While "keep the last minute for reports" is on (decision 0046), each event that starts no capture logs one line: `GhaddDebug skip <reason> <package>`.
- Reasons: `paused`, `screen_off`, `no_settings`, `front_app_unknown`, `not_app_window`, `system_ui`, `keyboard`, `chooser`, `not_front_app` (with the app the shield thinks is in front), `home_screen`, `app_ignored`, `models_loading`, `models_missing`, `capture_in_flight`, `rate_limit`.
- Each reason and app is logged at most every 2 s. A heal logs `heal front <app> was <app>` or `heal capture <app>`.
- Logcat only. Nothing goes into the report buffer, and no screen content is logged.

**Testing rule:** never run `uiautomator dump` on a phone while testing the shield. It takes over accessibility and made the service reconnect.

- Consequence: one read of the window list every 3 s at most, only while events start no capture. On a still screen nothing runs.
- Consequence: with a static app in front and another window sending events (for example a floating video), the shield checks the front app every 3 s.

## Amended by 0060 (2026-12-20)

- Android 11 to 13 now cover full-screen ads, with a peek.
- Without models they still do no work: a peek needs the models. So no ad is covered there without models.
- The self-heal ignores events under a covered ad on Android 11 to 13. No capture is expected there.
