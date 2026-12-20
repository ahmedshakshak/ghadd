# 0058. Floating pause button for the screen shield

- **Status:** Accepted 2026-12-20 (not shipped yet)
- **Date:** 2026-12-20
- **Type:** Business
- **Affects:** `core:model` (`FilterSettings.pauseButton`, `FilterSettings.pauseButtonHidden`), `feature:shield` (`pause/PauseButton`, `pause/PauseButtonViews`, `pause/PauseButtonRules`, `pause/FrameMask`, `ShieldRuntime`, `ShieldHost.darkAppearance`, `OverlayRenderer`, `report/ShieldReportState`), `app` (`SettingsScreen`, `SettingsViewModel`, `MainActivity`, `GhaddApp`, `SettingsStore`, `AppPrefs.darkAppearance`, `ThemeChoice.dark`, `ShieldNotificationAction`, `strings_pause_button.xml` and `strings_reset.xml` in English and Arabic), `docs/store/play-console.md`, `docs/store/play-disclosures.md`. Amends 0029, 0031, 0045, 0046, 0047 and 0054.

## Context

Change request 12 (2026-12-18) asked for a quick way to switch the shield off for a moment, without opening Ghadd. Until now the pause was on Home and on the filter's notification. On 2026-12-20 Ahmed chose a floating button, like a chat head. He set the rules below the same day.

## Decision

### What it is

- A small round button over other apps.
- The accessibility service draws it in its own `TYPE_ACCESSIBILITY_OVERLAY` window. So it needs no new permission.
- Ghadd never asks for "Display over other apps".
- The window is 56 dp square. That is the touch target. The button drawn in it is 44 dp.
- The window is not focusable. Touches outside it reach the app below.
- It is Ghadd's own view. The service still performs no accessibility action (0014).

### Tap

- Shield not paused: a tap pauses it for 15 minutes (`QuickPause.DURATION`).
- Shield paused in any way: a tap resumes it at once. That includes "Until I turn it back on".
- No models: a tap opens Ghadd's main screen instead. Home names the fix there.
- That holds also while the shield is paused. A pause or a resume changes nothing without models.
- Opening Ghadd is a normal activity start from the service. It is not an accessibility action.
- Both use `ShieldStatus.pause` and `ShieldStatus.resume`. Home and the notification use the same calls.
- So Home and the notification show the same state as always.
- The notification's "Pause shield 15 min" now reads the same `QuickPause.DURATION`.

### Drag

- A finger that moves past Android's touch slop drags the button. Inside the slop the gesture is a tap.
- A drop places the button there. The place is saved and survives a restart.
- The place is saved as a share of the app area, per axis. So a button at the right edge stays there after a rotation.
- The app area is the screen minus the status bar, the navigation bar and a camera cut-out. The button never leaves it.
- A new button sits at the end edge, 30% down. In Arabic the end edge is the left one.
- The place lives in the shield's own preferences file, not in the settings. So a drag starts no capture.

### Looks

| Shield | Look |
| --- | --- |
| On. Also while it rests or loads its models | Quiet: a neutral surface colour, partly see-through, with the Ghadd shield mark |
| Paused by the user | Noticeable: opaque amber, a pause mark, and the minutes left |
| No models, paused or not | Noticeable: opaque amber, an attention mark |

- Amber is the theme's attention colour (0045). Home's grey for "paused" is too quiet over other apps.
- The minutes are rounded up, in Latin digits, up to 99. A longer pause, or one with no end, shows the pause mark alone.
- The look follows `ShieldStatus.state`. It changes at once, also when a pause ends by itself.
- Resting counts as on: the home screen, an ignored app, or Ghadd in front. The shield does what the user set.
- The colours come from the app's fixed palette. They follow Ghadd's own Appearance setting: Light, Dark or the phone's setting (0045).
- So do the X target and the message. The shield's covers keep their look.
- The app tells the service through `ShieldHost.darkAppearance`. A change in Settings reaches the button at once.
- With "the phone's setting" the button follows the phone's light or dark mode.
- A paused shield's state does not say "no models". So the runtime tells the button when the models load or fail.

### When it shows

The button shows when all of these hold:

1. The switch is on.
2. The button is not hidden with the X.
3. The accessibility service is connected.
4. The screen is on and the phone is unlocked.

- The shield's state does not decide. The button stays while the shield is paused, rests or has no models.
- It is the way back from a pause.
- It also stays over the notification shade and other system screens. Only the lock screen hides it.
- Before first run finishes there are no settings, so no button.
- Android's limit: with the accessibility service off, Ghadd can draw nothing. Then there is no button.

### The switch and the X

- New setting `FilterSettings.pauseButton`, on by default. Settings saved before it load with it on.
- The switch "Floating pause button" is in Settings, Screen shield, above Advanced.
- It is never dimmed: the button also works with Hide people off.
- The switch decides. Off: the button never shows anywhere.
- While the user drags, an X target shows at the bottom centre of the app area. It shows only during a drag.
- The X is in a second overlay window that takes no touches.
- Over the X the button snaps onto it. The X grows and turns red, with one light haptic tick.
- A drop on the X hides the button for now. It sets `FilterSettings.pauseButtonHidden`. The switch stays on.
- A message says so for 4 seconds: "Pause button hidden. Open Ghadd to show it again."
- Ghadd draws the message itself, in the same window. Android drops a background app's toast when its notifications are off.
- Opening Ghadd clears the flag (`MainActivity.onStart`), so the button is back.
- A restart of the service or the phone does not clear the flag. It is stored with the settings.
- Turning the switch on also clears the flag.
- A drop near the X, not on it, only places the button there.
- A pause goes on while the button is hidden. Home and the notification still resume it.
- "Reset screen shield settings" (0054) puts the switch back on and clears the flag. The saved place stays.

### The shield never sees the button

- **Android 14 and later:** the shield captures the app's window alone (0005). The button is not in the picture.
- **Android 11 to 13:** a display screenshot shows every overlay. `FrameMask` paints Ghadd's floating views out of the frame before any check reads it.
- It fills the box of the button, the X and the message with the mean colour around the box.
- Android 14 and later take a display screenshot when a window capture fails (0029). The same painting applies then.
- So no model sees them, and the two looks give the same frame.
- Events of these windows carry Ghadd's own package and an overlay window type. The controller drops them, as it does for the cover window. They start no capture.
- Android stacks a service's overlay windows in the order they were added. So the button's window is added again each time the cover window is added. No cover hides the button.
- The search for an ad's X reads window screenshots only (0014). So Ghadd's own X target is never taken for an ad's close button.

### Words

A screen reader says the state, then what a double-tap does. It never says the ticking minutes.

| Where | English | Arabic |
| --- | --- | --- |
| Switch | Floating pause button | زر عائم للإيقاف المؤقت |
| Under the switch | A small button over other apps. One tap pauses the shield for 15 minutes. The next tap turns it back on. | زر صغير يظهر فوق التطبيقات الأخرى. الضغط عليه يوقف ستر الشاشة مؤقتًا 15 دقيقة، والضغط مرة أخرى يستأنفه. |
| Under the switch | Drag it to the X to hide it until you open Ghadd again. | سحبه إلى علامة × يُخفيه حتى فتح تطبيق غضّ من جديد. |
| Button, shield on | Ghadd screen shield is on | غضّ: ستر الشاشة يعمل |
| Button, paused | Ghadd screen shield is paused | غضّ: ستر الشاشة متوقف مؤقتًا |
| Button, no models | Ghadd screen shield cannot find people | غضّ: ستر الشاشة لا يستطيع اكتشاف الأشخاص |
| Double-tap, shield on | pause it for 15 minutes | إيقافه مؤقتًا 15 دقيقة |
| Double-tap, paused | turn it back on | استئنافه |
| Double-tap, no models | open Ghadd for the fix | فتح تطبيق غضّ لإصلاحه |
| After a drop on the X | Pause button hidden. Open Ghadd to show it again. | أُخفي زر الإيقاف المؤقت. يكفي فتح تطبيق غضّ ليظهر من جديد. |

The Arabic follows 0050: verbal nouns, the passive, Latin digits. The reset dialog (0054) now names the button.

### Reports

`report.json`, `shield.settings` (0046): `pauseButton` and `pauseButtonHidden`.

## Consequences

- Every user gets the button after the update. Ahmed chose on by default.
- The button hides a 44 dp circle of the app below, and takes the touches on 56 dp.
- It can sit on another app's button. The user drags it away, or to the X.
- Android 11 to 13: the shield cannot check the 56 dp under the button. The button itself covers 44 dp of it.
- No models: Ghadd cannot fix that by a tap. The fix is the latest version. So the tap opens Ghadd, and the button cannot pause then.
- In an ignored app the button keeps the quiet look. The shield is on, and the user chose to ignore that app.
- The Play Accessibility declaration needs the new sentences in `docs/store/play-console.md`, section 3. Ahmed changes Play Console himself.
- The in-app disclosure is unchanged. "Your taps pass through to the app below" is about the covers.
- A new Play demo video would show the button, because it is on by default.

Checked on the emulator (Android 16, 2026-12-20):

- The button shows, drags, and keeps its place after a restart of the service.
- A tap pauses, and Home says "Paused until …". The next tap resumes.
- Both looks, in the light and the dark theme. Arabic puts a new button at the left edge.
- Appearance set to Dark on a phone in light mode: the button, the X and the message were dark. Light on a phone in dark mode: all three were light.
- The change reached the button at once. The service did not restart.
- A build without models: the button showed the attention mark. A tap opened Ghadd's Home, which named the fix.
- After a rotation the button is inside the new app area. Back in portrait it is at its old place.
- A drop on the X hides it, also across a restart of the service. Opening Ghadd brings it back.
- The lock screen shows no button. It is back after the unlock.
- A window screenshot of Chrome did not show the button that sat over the page.
- A display screenshot gave a frame with the button painted out. The emulator took that path because two Ghadd builds ran side by side.
- A drag started no capture. The log said `skip not_app_window` for the drag window, and nothing else.
- The button's window was above the shield's cover window.
- Found and fixed: Android sends "user present" from System UI. A receiver that is not exported never got it, so the button stayed away after an unlock.

Not checked on a device: Android 11 to 13, a real phone and TalkBack. Also not checked: the notification next to the button, and a paused shield without models.

## Alternatives considered

- **A Quick Settings tile, a launcher shortcut or the Android accessibility button (change request 12):** Ahmed chose the floating button. It is one tap from any app.
- **"Display over other apps":** the button could then show with the accessibility service off. It is a new permission, and Ahmed ruled it out.
- **A drop on the X turns the setting off:** the first rule. Ahmed changed it: the button should come back when Ghadd is opened.
- **A toast for the message:** Android drops a background app's toast when its notifications are off.
- **Move the button's window with the finger:** each move would send a window change to the shield. The X would also be drawn over the button. One drag window draws both instead.
- **Keep the place in the settings:** every drag would change the settings, and the shield captures after each settings change.
- **Grey for the paused look, as on Home:** not noticeable over other apps.
- **Android 11 to 13, drop detections that overlap the button:** the models would still see it. Painting it out keeps it from them.
- **No models, and the tap pauses and resumes as always:** the first build. A pause changes nothing then, so Ahmed chose to open Ghadd.
- **Colours that follow only the phone's light or dark mode:** the first build. Ahmed chose Ghadd's own Appearance setting, as in the app.
