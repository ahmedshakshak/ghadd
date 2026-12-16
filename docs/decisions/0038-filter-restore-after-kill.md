# 0038. Bringing the filter back after a kill

- **Status:** Accepted (amended by 0041)
- **Date:** 2026-12-16
- **Type:** Technical
- **Affects:** `feature:vpn` (`FilterIntent`, `FilterRestore`, `VpnController.restore`, `GhaddVpnService`, `FilterRestoreReceiver`, `VpnNotifications`, `DnsActivityLog`), `app` (`GhaddApp`, `FilterCheckWorker`, Home, Settings, Recent activity), manifest (`RECEIVE_BOOT_COMPLETED`). Refines 0028 and 0031.

## Context

The emulator test of 2026-12-16 (finding A, `docs/testing/2026-12-16-emulator-v1.md`) killed the app with the filter on. The accessibility service restarted the process within 1 s. The VPN service stayed down for minutes: DNS was unfiltered, a stale "Filter is on" notification stayed, and Home said "Off". The user believes they are protected while they are not.

Cause, from the AOSP source and the emulator log: when the process dies, its tunnel closes and Android's VPN code unbinds our service first. That unbind fails on the dead process ("Exception when unbinding service"), and Android detaches the service from the process. When Android then handles the death, it no longer sees the service, so `START_STICKY` schedules no restart. The service record stays, with its foreground notification. During a pause there is no tunnel and no binding, and the sticky restart did come (checked).

## Decision

**The user's intent is kept on disk** (`FilterIntent`, app-private preferences, written before the call returns): filter wanted, end of a pause, always-on, "told". No site names. A started session sets it. Only three things clear it: the user's Stop, a revoke (the user disconnected Ghadd in Android settings, or chose another VPN), and another VPN found at restore time.

**Restore** (`VpnController.restore`, rules in `FilterRestore.decide`):

- It runs at every process start (`GhaddApp.onCreate`), on `BOOT_COMPLETED` and `MY_PACKAGE_REPLACED`, when Home opens, and every 15 minutes while the filter is wanted (`FilterCheckWorker`, WorkManager, no constraints).
- Not wanted: nothing.
- Another VPN is up: forget the intent. Ghadd never calls `VpnService.prepare` then: for an app the user once consented to, it takes the VPN from the other app.
- Consent held (`prepare` returns null): start the service with `ACTION_RESTORE`.
- No consent: the "Filter stopped" notice, once. Not while the app is open; Home shows it.
- A pause that outlived the process keeps its old end time. The service starts with the tunnel closed (under lockdown: up and forwarding unfiltered, 0031). Only the user's own Start ends it early.
- Always-on does not change the rules. Android may start the service too; the service ignores a second start. If the restore fails under always-on, Android shows its own "VPN disconnected" notice, so Ghadd adds none.
- Not `LOCKED_BOOT_COMPLETED`: settings and lists are in storage that opens only after the first unlock.

**Never a false "Filter is on":** when the filter cannot come back, Ghadd stops the service by name. That removes the stale service record and its notification. Then it posts "Filter stopped. Sites are not filtered right now. Tap to turn the filter back on." This covers a refused start, no consent, a failed restore or always-on start, and a resume whose tunnel cannot reopen. The notice has its own channel ("Filter status", default importance, alerts once) and its own ID. Android cancels the service's ID when it drops the record, which would race a notice with the same ID. Tapping opens Home; Home restores on open. While the filter is wanted but off, Home shows "The filter stopped".

**Always-on VPN is recommended, not required.** Home shows a hint while the filter runs without it. Settings has "Keep the filter on": why, three steps, a button for `Settings.ACTION_VPN_SETTINGS`, and the "Block connections without VPN" trade-off in plain words: nothing gets through unfiltered, but while the filter is stopped the phone has no internet, apps the filter skips lose internet too, and a pause keeps the internet but filters nothing.

**Also in this change (0033):** Recent activity leaves out reverse lookups (`*.in-addr.arpa`, `*.ip6.arpa`); they are still filtered. An empty list says why: filter off, paused, nothing yet, nothing blocked yet, or cleared.

## What we rely on from Android (read 2026-12-16)

- Apps targeting Android 12+ get `ForegroundServiceStartNotAllowedException` when they start a foreground service from the background. Documented exemptions include `BOOT_COMPLETED`, `LOCKED_BOOT_COMPLETED` and `MY_PACKAGE_REPLACED` receivers, a tap on a notification, and battery optimization turned off by the user. [Restrictions on starting a foreground service from the background](https://developer.android.com/develop/background-work/services/fgs/restrictions-bg-start)
- Not in the public docs, but in AOSP: `ActiveServices.shouldAllowFgsStartForegroundNoBindingCheckLocked` allows the start when the app holds the `OP_ACTIVATE_VPN` app op, that is, the user consented to its VPN (`REASON_OP_ACTIVATE_VPN`). The emulator (Android 16) logged it for the restore after an update: `Background started FGS: Allowed [... uidState: CEM ... code:OP_ACTIVATE_VPN]`. [ActiveServices.java](https://android.googlesource.com/platform/frameworks/base/+/refs/heads/main/services/core/java/com/android/server/am/ActiveServices.java)
- `systemExempted` is allowed for VPN apps. Android 15's limits on foreground services from `BOOT_COMPLETED` do not list it. [Foreground service types](https://developer.android.com/develop/background-work/services/fgs/service-types#system-exempted), [Android 15 changes](https://developer.android.com/about/versions/15/behavior-changes-15#fgs-boot-completed)
- Only one app is the prepared VPN. AOSP `Vpn.prepare` prepares a pre-consented app again, revoking the current one. [VPN guide](https://developer.android.com/develop/connectivity/vpn#prepare), [Vpn.java](https://android.googlesource.com/platform/frameworks/base/+/refs/heads/main/services/core/java/com/android/server/connectivity/Vpn.java)
- Always-on: Android starts the VPN at boot and keeps it running, shows a notice when it disconnects, and with "Block connections without VPN" cuts every app not using the VPN. [Always-on VPN](https://developer.android.com/develop/connectivity/vpn#always-on)

## Consequences

- Checked on the Android 16 emulator: after `kill -9` the filter was back within about 2 s and `xhamster.com` gave 127.0.0.1. After an app update it came back through the `OP_ACTIVATE_VPN` exemption. With the shield off, the WorkManager job brought it back. With consent removed (`appops ... ACTIVATE_VPN ignore`), the stale notification went and "Filter stopped" came. A pause outlived a kill with its end time.
- If a phone maker drops the `OP_ACTIVATE_VPN` exemption, background starts fail. The user then gets the notice, and opening Ghadd restores the filter. Battery optimization turned off (0036) is a documented exemption too.
- With the shield off, a kill can leave the stale notification until the next check: about 15 minutes, later in Doze.
- One short job every 15 minutes while the filter is on. It needs no network.
- Not checked on a device: a real reboot (the shell cannot send `BOOT_COMPLETED`), always-on and lockdown together with the restore, OEM battery killers.
- Follow-up: `onRevoke` and a failed resume still call `prepare(this)` to guess the cause. For a pre-consented Ghadd this can take the VPN back from the app that just took it. Needs a check without side effects. Done in 0041.

## Alternatives considered

- **Rely on `START_STICKY`:** Android does not restart a VPN service whose tunnel was up (above).
- **Restore only from the accessibility service:** needs the shield on, and `feature:shield` must not depend on `feature:vpn`.
- **Exact alarms for the check:** a special permission and a Play declaration. WorkManager is enough for a fallback.
- **Require always-on with lockdown:** strongest, but lockdown cuts the network whenever the filter is stopped. Recommended, with the trade-off explained.
- **`LOCKED_BOOT_COMPLETED`:** storage is not open yet.
- **Reuse the service's notification ID for the notice:** races Android's cancel of the old record.
- **Ask for the battery optimization exemption directly:** Play policy risk (0036).
