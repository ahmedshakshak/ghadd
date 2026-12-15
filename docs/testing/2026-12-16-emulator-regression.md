# Ghadd emulator regression (Android 16, emulator-5554, apk flavor)
Shots: /private/tmp/claude-501/s/017191989520/scratchpad/emu-shots-2/

1. Onboarding: PASS. Bug A fixed: step 3 title "Screen shield: how Ghadd uses Accessibility" at top (02-bugA). Women picked, filter started, notification + VPN consent OK.
2. Bug B regression: PASS. xhamster.com 127.0.0.1 -> notification "Pause 15 min" -> 104.16.3.81 (allowed) -> Resume -> blocked (127.0.0.1) on the first ping and 4 more over 8 s. Only 15 min pause exists (no shorter), expiry case skipped. Paused text: "Filter is paused" / "It turns back on at 1:02 AM." + Resume action. Wording differs from the brief's "Paused until ...".
3. Shield: PASS. enabled_accessibility_services set via adb. Home shows "Needs detection models" + warning card (10b). Log: `W GhaddShield: models missing`.
4. Shield pause: PASS. Home: Pause shield -> For 15 minutes -> "Paused until 1:03 AM", Resume shield works (12, 13). Notification: "Pause shield 15 min" -> flips to "Resume shield" -> back to Needs models (14-16). "Let the shield ignore Gmail" names Gmail, not the launcher; Undo restores the button (22-24). Settings app as last app gives no button (not a launcher app, by design 0026).
5. Settings: PASS. "Cover protected screens" toggle (en, ar), switches on/off, Arabic RTL OK (26-30). Reset to en, toggle off.
6. Logs: PASS. `logcat -b crash` empty. No exception from the accessibility service; only the models-missing warning.

## Notes (not app bugs)
- `uiautomator dump` suppresses the accessibility service, so Home briefly shows the shield "Off" after a dump (stale dump text). Use screenshots when testing the shield.
- Final state: filter running (VPN connected), shield service enabled, locale en.
