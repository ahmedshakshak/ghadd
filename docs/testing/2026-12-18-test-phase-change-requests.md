# Test-phase change requests (from 2026-12-18)

Ahmed adds changes here while he tests on his phone and on the Play closed test. Nothing here is built until he says "do them". Then each row becomes work, and its status changes.

| # | Area | Request | Notes | Status |
| --- | --- | --- | --- | --- |
| 1 | Home, "Last app the shield saw" card | Show the app's icon next to its name, for example the WhatsApp icon. Also in "Let the shield ignore <app>". | The app list already loads icons for "Apps it ignores"; reuse that. | Waiting |
| 2 | Recent activity (Site filter log) | Add an option to switch off recording of recent activity. | Off should also clear the stored log. The Diagnostics counts can stay. Needs English and Arabic text (decision 0050). | Waiting |
| 3 | Reports, Share | When a report is shared by email, pre-fill ghadd.support@gmail.com as the recipient, so reports reach the developer. | Add EXTRA_EMAIL and a clear subject to the share intent; other apps (WhatsApp, Drive) still work. Update the privacy policy and play-console.md if the wording changes. | Waiting |

Resolved without a change:

- Light and dark theme: the option exists in Settings → Appearance («المظهر»), under Language. Ahmed found it (2026-12-18).
