# 0041. Review fixes: VPN hand-over, DNS hardening, shield state

- **Status:** Accepted (shield front app on connect amended 2026-12-16 by phone review item 25, see 0036)
- **Date:** 2026-12-16
- **Type:** Technical
- **Affects:** `feature:vpn` (`GhaddVpnService`, `VpnController`, `VpnEnvironment`, `FilterRestore`, `FilterPause`, `DnsQueryHandler`, `AnswerCache`, `TunnelLoop`, `VpnNotifications`), `core:dns` (`SafeSearchRules`, `FilterEngine`, `DnsMessage`), `core:blocklist` (`Manifest`), `core:data` (`BlocklistStore`, `ListResolver`, `ListSetDirectory`, `SettingsRepository`), `feature:shield` (`ShieldController`, `ShieldRuntime`, `ShieldWindows`), `tools/blocklist-compiler` (`safesearch`, `compile`, `config`), `docs/architecture/safesearch-format.md`, `docs/architecture/blocklist-format.md`. Amends 0022, 0031, 0034, 0036, 0038.

## Context

Two reviews of main at `a700fc8` found bugs: `docs/testing/2026-12-16-review-correctness.md` and a security review. The worst one: Ghadd could take the VPN away from another app. Each finding was checked against the code, and each fix starts with a test that failed before it.

## Decision

**The VPN stays with the app the user chose.**

- For an app the user once consented to, `VpnService.prepare` makes that app the VPN app again and revokes the VPN of the app that has it now (AOSP `Vpn.prepare`).
- Ghadd calls `prepare` only for the user's own Start, and in the restore at boot (0038).
- Boot is the exception because Android forgets the prepared VPN app when it restarts, and the tunnel cannot open without it. The restore first checks that no other VPN is up. Android also refuses to replace an always-on VPN.
- Everywhere else, consent is read from the `ACTIVATE_VPN` app op. That read changes nothing.
- The service never calls `prepare`: not on a revoke, not when a pause cannot end, not for a restore, always-on or sticky start.
- "Another VPN is up" means a VPN network that we do not own. Then a start that the user did not make stays off. As after a revoke (0038), the intent is cleared. Home shows "another VPN". Outside the app, the notice "Another VPN is on" takes the place of "Filter stopped". A pause that cannot end because of another VPN does the same.
- `onRevoke` can run on a binder thread. Its work is posted to the main thread.

**A pause ends on time after deep sleep** (amends 0031). The pause timer counts uptime only. `FilterPause.checkEnd` compares the wall clock with the end and resumes if it has passed. It runs on screen on, on unlock, on a new network, on any query under lockdown after the end, on the 15-minute check and on any start of the service.

**DNS answers** (amends 0022):

- Safe-search targets must be host names: ASCII letters, digits and hyphens, labels of 1 to 63 bytes, at most 253 bytes. The app rejects a file that breaks this and keeps its previous rules. The compiler refuses to build it.
- Any error while an answer is built gives SERVFAIL. The tunnel's task scope logs a failed task and keeps running. Before, one bad target crashed the process on every Google lookup.
- **CNAME cloaking:** the CNAME targets in a forwarded answer are checked against the block lists. If one is blocked, the queried name gets the block answer, and its event names the list that blocked the target.
- Allowing the queried name, by an allow list or by the user, allows its whole chain. A target that an allow list keeps, or that the user allowed, does not block.
- Cached answers are checked again on each hit, so a list change applies at once.
- A forward's event now waits for the answer, so each query still logs one decision. For a name not in the cache, the ad hint reaches the shield after the upstream answer. An ad cannot load before that answer anyway.
- A cached answer serves TTLs capped at 1 hour and lowered by its age. This now also holds for upstream's own bytes, which are sent when the re-encoded answer is too large.

**Lists** (amends 0034, enforces 0007):

- File names `manifest.json` and `CURRENT` are reserved. `safesearch.json` and `ad_rules.json` belong only to their own extras. Kotlin and Go both check this. The compiler also accepts list ids only with `a-z`, `0-9` and `-`, because an id names its file.
- A list file that cannot be read is skipped and logged. The other lists, allow lists included, still load. The skipped list counts as missing, so the next refresh downloads it again.
- The `play` app drops every `block` list of category `ads`, whatever the manifest says.
- A load holds the active set. A refresh cannot delete that set's files until the load ends.
- An unknown value in stored settings, for example after a downgrade, falls back to that field's default. Before, it wiped every setting. The gender target has no default, so an unknown one still sends the user to onboarding.

**Shield** (amends 0036, 0039):

- Only an app window can become the front app. A window not listed yet counts as an app window, unless it is ours, the keyboard's (`Settings.Secure.DEFAULT_INPUT_METHOD`) or system UI's.
- When the shield connects, the active app window becomes the front app. Before, the first event after a rebind, often the status bar clock, did. The shield then ignored the real app.
- When the shield stops running (user pause, screen off, an app it ignores), its boxes, held counts and tracks are dropped. Nothing old is drawn or held after the resume.
- Any error while the models open means no models, so the shield fails closed (0036). A fatal VM error such as a stack overflow is not swallowed, but the models are still marked missing.

## Consequences

- After another VPN app was prepared, even if it is off now, a restore that the user did not start cannot bring the filter back. Ghadd shows "Filter stopped", and the user's Start fixes it. Before, Ghadd took the VPN back silently.
- At boot, the process can start before `BOOT_COMPLETED`, for example for the accessibility service. That first restore can fail and post "Filter stopped". The boot restore then brings the filter back and removes the notice.
- A race is left at boot: a VPN app that is preparing but not up yet can lose the VPN to Ghadd.
- CNAME checks can block a site whose CDN name is on a block list. "Always allow this site" fixes it, because it allows the chain. The activity log names the queried site and the list, not the blocked target.
- HTTPS and SVCB alias targets and DNAME records are not checked.
- One more notice text, in English and Arabic.
- Not checked on a device: reading the app op on maker builds, the restore after a real reboot, the keyboard package from the setting.

## Alternatives considered

- **Never call `prepare` outside the user's Start, not even at boot:** the filter would not come back after a reboot unless it is the always-on VPN.
- **Keep `prepare` in the service behind the other-VPN check:** `onRevoke` comes before the new VPN is up, so the check misses it.
- **Reject only the bad safe-search rule:** a broken file means a broken release; keeping the previous rules is simpler and already the contract.
- **Log the forward at once and a second event for a cloaked block:** two rows for one lookup in Recent activity.
- **Keep the previous list set on disk instead of a lock:** doubles the storage for lists.
- **Custom lenient serializers for each enum:** `coerceInputValues` does the same for every field with a default.

## Amended (2026-12-16, phone review item 25)

- "When the shield connects, the active app window becomes the front app" read the window list once. If Android could not name the window yet, the front app stayed unknown until a window event. Now the read is tried again until it works, and a self-heal reads it again when events start no capture for 3 s (decision 0036, amended).
- The read now accepts our own app as the front app, and skips share sheets and pickers (item 21).
