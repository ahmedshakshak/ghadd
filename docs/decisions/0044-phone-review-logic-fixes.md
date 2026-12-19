# 0044. Phone review logic fixes: app blocks at once, home screen, sensitivity, developer view

- **Status:** Accepted. Amended 2026-12-16 for the default: 0.60 (was 0.70), item 17. Amended 2026-12-16 by item 21: share sheets and pickers count as system UI. Amended by 0055: the rest in light mode.
- **Date:** 2026-12-16
- **Type:** Technical
- **Affects:** `feature:vpn` (`ListFetchPolicy`, `GhaddVpnService`, `FilterSnapshot`), `core:data` (`BlocklistStore`, `BuiltInLists`), `core:blocklist` (`HashedDomainSet.fromDomainsText`), `app` (`BuiltInListsTask` in `build.gradle.kts`, `BuiltInListAssets`, Diagnostics, strings), `feature:shield` (`ShieldController`, `ShieldWindows`, `ShieldRuntime`, `FrameAnalyzer`, `OverlayScene`, `OverlayRenderer`), `core:policy` (`HidePolicy`, `Votes`, `Track`), `core:model` (`FilterSettings`). Amends 0031, 0034 and 0042.

## Context

Ahmed tested v1.0.0 on a Galaxy with Android 17 (`docs/testing/2026-12-16-phone-review-notes.md`). Four items are logic, not screens. Item 6: "Block single apps" seemed to do nothing. Later he found it works, but only after a delay, even after reopening the app. Item 3: the shield sometimes blurred the home screen. Item 4: users need a sensitivity setting. Item 2a: we need to see what the models found, to tell detector misses from classifier errors.

## Decision

**Block single apps (item 6).**

- Root cause of "never blocks": `ListFetchPolicy` remembered the last missing set until a new network. A refresh can drop an app list later: "Update now", the daily refresh, or a refresh for another list. Turning the app on again then gave the same missing set, so the filter never downloaded it. The emulator showed this: Facebook on, off, "Update now", on. `facebook.com` still resolved after 30 s.
- A load with nothing missing now forgets the last try. A failed forced download is tried again after 1 and 10 minutes. Then a new network allows one more try, as before. Failures are logged (tag `GhaddVpn`). This amends 0034.
- The delay had two causes: the download of the list, and Android's DNS cache per network.
- **The per-app lists ship in the APK.** A build task copies `blocklists/curated/apps/<name>.txt` into assets as `builtin-lists/app-<name>.txt`. It also writes `generated-at.txt`: when git last changed that folder, in UTC. Without git it writes 1970, so any download wins.
- A list id is `app-` plus the file name. A test checks that every `apps` entry of `lists.yaml` follows this.
- `BlocklistStore` uses the built-in copy for an app in `blockedApps` when the installed set has no copy, or when that set was generated before the built-in date. This also works before the first download, and offline.
- The built-in copy counts as present, so it starts no forced download. The next refresh still fetches the downloaded copy (0034). A newer download then replaces the built-in copy.
- **A new tunnel when the block lists change.** When the set of enabled block lists changes, the service closes the tunnel and opens a new one, as a resume does (0031). Android then starts a new DNS cache, so an app cannot use answers it cached before. This amends 0031.
- Not under always-on lockdown: closing the tunnel would cut the network. Cached answers then live until their TTL ends. Not while paused: the resume opens a new tunnel anyway.
- A DNS filter cannot cut connections that an app has open already. Ghadd never stops other apps. The string `app_block_reopen_hint` (English and Arabic) tells the user to close and reopen the app. The UI batch places it.
- Measured on the emulator (API 36, apk debug build): `facebook.com` gave 127.0.0.1 0.37 s after the tap, with a warm DNS cache and no downloaded copy. With Wi-Fi and mobile data off: 0.79 s. Before: a first turn-on waited for the list download (blocked at the first check, 7 s later), and never blocked after the sequence above.

**The home screen is no app in front (item 3).**

- The launcher is the default HOME app: `PackageManager.resolveActivity` for `MAIN` with `CATEGORY_HOME` and `MATCH_DEFAULT_ONLY`. With no default chosen, Android resolves to its chooser in the `android` package. Then every HOME app counts.
- It is read each time the front app changes, so a new default launcher counts at once. The existing `<queries>` entry for `CATEGORY_HOME` makes the launchers visible.
- When the launcher, recents or System UI comes to the front, the shield captures nothing and removes its overlays on that event. Recents is drawn by the launcher on Pixel and Samsung phones, and by System UI on some others. The state is `Paused`, and the launcher is never offered as the "last app".
- System UI windows over an app, such as the notification shade, keep the 0039 rule.

**Sensitivity (item 4, amends 0042).**

- `FilterSettings.hideSensitivity`: default 0.60 (was 0.70, amended: item 17), valid from 0.50 to 0.90. `hideSensitivityChosen` (default false) is set when the user moves the slider; on load, settings with it false get the current default, so a stored 0.70 that was never chosen becomes 0.60 and a chosen value stays (`SettingsRepository`). Settings stored without it load with the default. A stored value out of range is pulled into the range, not rejected: a rejected field would reset every setting (0041).
- Decision 0042's rule "one target vote of 0.5 or more keeps a person hidden" becomes "one target vote of `hideSensitivity` or more".
- `Votes` keeps the strongest answer per label, from 0.5 up. `HidePolicy` compares it with the threshold when it decides. So a change applies at once, also to people on the screen now.
- The reveal rule stays: two votes from different captures, each 0.92 or more. "Women and men" and "hide all people" do not use the setting.
- Debug logs now show votes as `F1@97 M0`: sure answers per label, then the strongest answer in percent.
- The slider comes with the UX batch.

**Developer view (item 2a).**

- `FilterSettings.showDetections`, off by default. One switch on the hidden Diagnostics screen (About, then a long press on the version).
- When on, the shield outlines every person it tracks in the frame. A small label shows the classifier's answer: "F 0.83", "M 0.97", or "?" before any answer. Digits are ASCII in every language.
- Amber outlines mark hidden people. Blue outlines mark people the shield decided to show.
- Outlines and labels are drawn last, on top of blur and covers. They are lines and text only, so they never uncover anything. Nothing is saved or sent.
- Labels for "face" and "no face" come with the face path (2b).

## Consequences

- Turning an app block on works in under a second, offline too. The APK grows by about 1 KB.
- Opening the new tunnel leaves a gap of under a second, as in a resume. DNS asked in the gap goes to the normal network, unfiltered. The main thread waits up to 1 s for the old tunnel's reader, as in a resume.
- Under always-on lockdown, a new app block applies to new lookups at once, but not to answers Android cached. Not checked on a device.
- A debug build from a branch with a newer curated list wins over an older download. A shallow clone dates the lists at its own commit; the content still matches that date.
- The default sensitivity, 0.70, hides less than 0.5 did. Over-hiding of men with target Women should drop. Wrong reveals need two sure votes, as before. `ml/eval/reveal.py` should report the rates at 0.5, 0.7 and 0.9 on the next models run.
- Not checked on a phone yet: all four items. Not checked on the emulator: the home-screen rule and the developer view, because the shield needs Accessibility on.

## Alternatives considered

- **Keep one forced try per network and add a manual retry button:** the user would not know when to press it.
- **Union of the built-in and downloaded copies:** a domain removed from a newer download, for example a shared one, would stay blocked.
- **Build `.ghbl` files in the Android build:** the build would need Go.
- **Use the build time as the built-in date:** it breaks reproducible builds, which F-Droid checks.
- **Build the new tunnel beside the old one first:** with the same settings, Android updates the old network in place, so its DNS cache stays.
- **Stop or restart the blocked app:** needs more permissions, and Ghadd never acts for the user (0014).
- **Treat every HOME app as the launcher (the old "last app" rule):** many phones list Settings as a HOME app (`FallbackHome`), so Settings would never be checked.
- **Store a sticky flag at the threshold when the answer comes:** a slider change would apply only to people seen after it.
- **Show the crop under the label:** it would reveal what the cover hides.

## Amended (2026-12-16, phone review item 21): the share sheet is system UI

With the share sheet open, two stray covers sat over it until it closed (release smoke 4, shot 35). The sheet had become the front app, and the shield checked it.

- Android's share sheet and "Open with" picker are never the front app. They follow the 0039 rule for System UI over an app: while one is the top app window, nothing is captured or drawn. The app below stays the front app; its covers come back at once when the picker closes, and a capture confirms them.
- A picker is: package `com.android.intentresolver` (Android 13+), any package ending in `.intentresolver` (a maker's copy), any window of the `android` package (older Android; the framework shows pickers and dialogs only), or a class in `com.android.internal.app` (the framework's `ChooserActivity` and `ResolverActivity`).
- The runtime knows a picker by its window event, or by the window's package. Each window's package is read once and kept by window id.
- An app's own share screen is not a picker. It can show people, so it is checked as usual.
- Not checked on a device: Samsung's share panel. If it runs in another package, add that package to `ShieldWindows.isSystemPicker`.

## Amended by 0055 (2026-12-19): the rest in light mode

- The sensitivity still decides target votes, also in light mode. There the answers come from the face head alone.
- A person in the rest is never classified. A target vote they got before, at the sensitivity or more, still hides them for good.
- With no such vote, "Cover the rest" covers or shows them (`REST_COVERED`, `REST_SHOWN`).
