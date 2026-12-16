# Ghadd correctness review (main @ a700fc8)

## Confirmed

**HIGH 1. A failed resume or a revoke takes the VPN away from another app.** `GhaddVpnService.kt:150` (onRevoke) and `:193` (onPauseChanged false) call `prepare(this)`. For a Ghadd the user once consented to, AOSP `Vpn.prepare` prepares Ghadd again and revokes the current VPN.
Scenario: Pause 15 min, then start a work VPN B. A closed tunnel has no binding, so Ghadd gets no onRevoke. When the pause ends, `open()` gets null from `establish`, then `prepare(this)` tears B down. Ghadd then stops too. Result: no VPN, a "Filter stopped" notice, and `wanted` stays true, so the next restore brings Ghadd back. The sticky-restart path `startVpn(SYSTEM)` (`:214`) also calls `prepare` without the other-VPN check.
How confirmed: code reading, plus decision 0038's own Follow-up note. It is acknowledged there but not fixed.
Fix: detect another VPN with `otherVpnActive()` (ConnectivityManager). Never call `prepare` outside a user Start.

**MEDIUM 2. The first event after the service connects can make SystemUI or the keyboard the front app.** `ShieldController.kt:276-278`: when `foregroundPackage == null`, any content change calls `onWindowChanged(..., isAppWindow = true)`.
Scenario: Android rebinds the shield (OEM kill, crash) while the user is in Chrome. The status-bar clock ticks first. From then on, every Chrome event is ignored (`packageName != foregroundPackage`) until Chrome changes window: no captures, no covers.
How confirmed: JVM test. After a systemui content change, 5 app content changes and scrolls gave 0 captures, and `appsInFront` was `[com.android.systemui]`.
Fix: pass the runtime's real `isAppWindow` here, or seed the front app from `rootInActiveWindow` on connect.

**MEDIUM 3. A bad safe-search target crashes the whole process.** `DnsQueryHandler.kt:83` catches only `IOException`. A target like `forcesafesearch..google.com` makes `encodeName` throw `IllegalArgumentException` (`:149`). It escapes into `TunnelLoop`'s `io` scope, which has no handler, so the app process dies. `SafeSearchRules` and the Go compiler validate only blank targets, and the file ships over the air. Every `www.google.com` lookup would then crash-loop the VPN and the shield.
How confirmed: JVM test. `resolve` threw `IllegalArgumentException: Bad label length 0`.
Fix: validate targets in `SafeSearchRules`, and map any `RuntimeException` in `resolve` to SERVFAIL.

**MEDIUM 4. A filter pause outlives its end after deep sleep.** `FilterPause.kt:69-73` uses `delay`, which counts uptime only. Nothing re-checks `until` against the wall clock on wake. The shield does that check (`ShieldRuntime.kt:114`); the filter does not.
Scenario: pause at night, the phone sleeps for an hour. After unlock, DNS stays unfiltered for up to about 15 more minutes, while the notification says the pause already ended.
How confirmed: JVM test. Paused was still true 45 min past `until`.
Fix: on SCREEN_ON or a user-present broadcast, resume when `clock() >= until`.

**MEDIUM 5. `onRevoke` runs off the main thread.** The AOSP javadoc says "Calls to this method may not happen on the main thread" (the `Callback.onTransact` binder thread). `GhaddVpnService.kt:148-157` touches main-only state: `session`, `FilterPause`, `PrivateDnsMonitor`, jobs. It races with reloads and with the pause timer, and that timer can then hit bug 1.
Fix: `Handler(mainLooper).post { ... }` inside `onRevoke`.

**LOW-MEDIUM 6. Stale covers come back after the user's pause ends.** `refresh()` (`ShieldController.kt:773-790`) hides the overlay but keeps `patches`. On resume, `render()` redraws them at their old positions, even though the content scrolled during the pause.
- Android 11-13: the display capture shows that stale cover, and `heldBoxes()` (`:615`) feeds it back as "held". The wrong cover then stays for 9 more frames.
- Android 14+: it goes after the first check.
How confirmed: JVM test. API 30: the stale box stayed through the first check plus 9 frames while the detector saw no one. API 34: gone after the first check.
Fix: clear `patches`/`heldFrames` and set `heldValid = false` when `running` goes false.

## Suspected (not reproduced)

- `ShieldRuntime.kt:211-222` catches only `RuntimeException`. An `Error` such as `UnsatisfiedLinkError` or OOM while opening the models leaves the state at "models loading" for good, not `ModelsMissing`. In Smart Strict, HIGH-risk changes would then get unchecked shrouds.
- Race with keyboard windows: `ShieldRuntime.isAppWindow` (`:365-371`) treats a window that is not in `service.windows` yet as an app window. A keyboard state event that arrives before the window list updates could take over the front app, as in bug 2.
- `BlocklistStore.load` racing `refresh` → `prune` (`ListSetDirectory.kt:49`). A load of the old set can see files deleted and build a partial or empty matcher. This lasts until the reload tick that follows.
- `SettingsRepository`: an unknown enum value, for example after a downgrade, counts as corruption. `ReplaceFileCorruptionHandler` then wipes all settings and sends the user back to onboarding.
- `fromCache` raw fallback (`DnsQueryHandler.kt:162`) serves upstream TTLs that are not aged and not capped. This only happens when the re-encoded answer is too large.

## Checked, no bug found

Packet and DNS codecs: lengths, checksums, compression loops, IPv6 hop-by-hop. Cache keys: case, type, class, CD, DO, negative TTL. Rewrite versus forward cache sharing. HTTPS and SVCB NODATA. Matcher precedence. Mmap after delete (safe on Linux). fd invalidation on close. `HidePolicy`/`Tracker` thresholds match 0021 and 0039. Overlay add/remove. HardwareBuffer close.
