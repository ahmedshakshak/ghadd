# Test-phase change requests (from 2026-12-18)

Ahmed adds changes here while he tests on his phone and on the Play closed test. Nothing here is built until he says "do them". Then each row becomes work, and its status changes.

| # | Area | Request | Notes | Status |
| --- | --- | --- | --- | --- |
| 1 | Home, "Last app the shield saw" card | Show the app's icon next to its name, for example the WhatsApp icon. Also in "Let the shield ignore <app>". | The app list already loads icons for "Apps it ignores"; reuse that. | Waiting |
| 2 | Recent activity (Site filter log) | Add an option to switch off recording of recent activity. | Off should also clear the stored log. The Diagnostics counts can stay. Needs English and Arabic text (decision 0050). | Waiting |
| 3 | Reports, Share | When a report is shared by email, pre-fill ghadd.support@gmail.com as the recipient, so reports reach the developer. | Add EXTRA_EMAIL and a clear subject to the share intent; other apps (WhatsApp, Drive) still work. Update the privacy policy and play-console.md if the wording changes. | Waiting |
| 4 | Reports, `report.json` | A report also records the shield's state, so an empty report still says why nothing was captured. | Found 2026-12-18: a tester's report from a Galaxy A13 (Play build) had 0 captures and an empty log, so it could not tell "shield off" from "recording just switched on". Add: accessibility service connected or not, models ready or missing (with the reason) and the backend, hide mode, paused or not, the app in front, and the skip reasons with counts over the last minute (today they go to logcat only). No new personal data. Update the report description in Settings and the privacy policy only if the contents change in a way users should know. | Waiting |
| 5 | Permission steps (first run, Home, Diagnostics) | When Ghadd sends the user to a system settings screen (Accessibility, VPN, battery "Unrestricted", notifications), show a short guide at the bottom: what to tap, in order. It follows the app theme (light or dark), the phone maker (Samsung One UI, Pixel and others) and the Android version. | Ahmed saw this in other apps (2026-12-18). Android limits: Ghadd cannot draw over Settings before the shield is on, unless it asks for "Display over other apps" (an extra permission; avoid it). Options: (a) show the steps in a bottom sheet just before opening Settings, with "Open settings"; (b) highlight Ghadd's row with the Settings deep-link extra where the phone supports it; (c) once the shield is on, its own overlay can show the next steps (battery) over Settings. Check (c) against the Play Accessibility declaration first. Steps per maker and Android version; English and Arabic text (decision 0050). | Waiting |

Resolved without a change:

- Light and dark theme: the option exists in Settings → Appearance («المظهر»), under Language. Ahmed found it (2026-12-18).
