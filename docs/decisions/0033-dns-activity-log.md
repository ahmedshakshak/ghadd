# 0033. DNS activity log with one-tap allow

- **Status:** Accepted (amended 2026-12-18: recording can be switched off)
- **Date:** 2026-12-16
- **Type:** Technical
- **Affects:** `feature:vpn` (`DnsActivityLog`, `VpnController.activityLog`, `GhaddVpnService`), `core:model` (`FilterSettings.recordActivity`), `core:dns` (`UserAllow`, `FilterEngine`), `core:model` (`FilterSettings.allowedDomains`), `app` (Recent activity screen), privacy text

## Context

Wrong blocks happen. Competitor research shows users value a log with one-tap allow (AdGuard, Blokada; `competitors.md` lesson 3). A log of visited names is also sensitive: Ghadd promises no account, no server and nothing kept about the sites you visit.

## Decision

- `DnsActivityLog` keeps the last **500** filter decisions in a ring buffer in memory. It is never written to disk and is gone when the process ends. The screen has a Clear button. Paused queries are not logged, as before (no events while paused).
- "Recent activity" (Settings) shows each decision: name, Blocked / Allowed / Safe search, the list (block list, allow list, or safe-search rule) with its attribution from the installed manifest, and the time. A "Blocked only" chip hides the rest. The screen re-reads the log at most twice a second.
- A blocked row has **Always allow this site**. It adds the exact name to `FilterSettings.allowedDomains`; the entry also allows its subdomains, not its parent. Rows blocked by a built-in protection (`builtin-*`, decision 0022) have no button: those protect the filter itself.
- `FilterEngine` checks `allowedDomains` after built-in protections and safe search, and before every list. Safe search therefore still applies to an allowed name. The event carries `allowedBy = "user-allow"`.
- The screen lists the allowed sites with Remove.

## Amended (2026-12-18, test-phase change 2): recording can be switched off

- The Recent activity screen has a "Record recent activity" switch at the top. It is `FilterSettings.recordActivity`, on by default, so the log works as before.
- Off clears the log at once. While off, `DnsActivityLog` drops every event. The Diagnostics counts (`DnsStats`) still count.
- While off, the screen says recording is off and hides Blocked only and Clear. The Settings row says it too.
- `GhaddVpnService` copies the setting into the log. After a restart the log records nothing until the service has read the setting. So an off switch never lets a lookup in.
- Settings saved before this field load with recording on.
- The privacy policy does not describe this log, so it did not change.

## Consequences

- One tap fixes a wrong block. The change applies to new lookups at once; apps may hold the blocked answer for up to its 60 s TTL (0022). The screen says "up to a minute".
- Allowed sites are stored on the phone in settings, like other choices. They are not sent anywhere.
- 500 events cost tens of kilobytes. The log records from the tunnel threads under a short lock.
- A user can allow a bypass host such as a DoH server and weaken the filter. This follows 0013: no locks.

## Alternatives considered

- **Store the log on disk:** survives restarts, but keeps a browsing history on the phone. Rejected for privacy.
- **Log blocks only:** smaller, but hides why a name was allowed (never-block, marriage apps, the user).
- **Allow the registrable domain (eTLD+1) instead of the exact name:** needs the public suffix list and may unblock more than the user meant.
- **Let the user allow past safe search too:** safe search is its own setting (0008); an allow should not turn it off quietly.
