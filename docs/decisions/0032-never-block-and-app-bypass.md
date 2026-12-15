# 0032. Never-block list and per-app filter bypass

- **Status:** Accepted
- **Date:** 2026-12-16
- **Type:** Technical
- **Affects:** `blocklists/lists.yaml`, `blocklists/curated/never-block.txt`, `core:model` (`FilterSettings.filterBypassApps`), `core:dns` (`Decision.Forward.allowedBy`), `feature:vpn`, `app` (settings, manifest `<queries>`)

## Context

Filters that break the network get uninstalled (`docs/research/competitors.md`, lesson 5). Users of other DNS filters report broken captive portals, Wi-Fi calling, Android Auto, banking and Play updates. Block lists sometimes contain such hosts. Some apps also fail behind any VPN, whatever the DNS answers are.

## Decision

**Never-block list.** `never-block` is an allow list in `lists.yaml`, from `blocklists/curated/never-block.txt`, allowed and on in every build. Allow lists always load and the Lists screen shows no switch for them, so the user cannot turn it off. Allow beats every block list (0022). It holds:

- Connectivity and captive-portal probes: AOSP (`connectivitycheck.gstatic.com`, `connectivitycheck.android.com`, `clients3.google.com`), Chrome (`www.gstatic.com`), Microsoft, Firefox, Apple, and Xiaomi, Huawei and GrapheneOS probes (uncertain).
- Wi-Fi calling and carrier entitlement: the suffix `pub.3gppnetwork.org` (3GPP TS 23.003 `epdg.epc.mnc….mcc….pub.3gppnetwork.org`), plus two carrier ePDG names (uncertain).
- Time sync: `time.android.com`, `pool.ntp.org`, Google and Apple NTP hosts.
- Play Store, Play services, push (FCM `mtalk`) and system update hosts, from Google's Android Enterprise network list. OTA hosts are uncertain.
- Our GitHub release hosts: `github.com`, `release-assets.githubusercontent.com` (seen on 2026-12-16), `objects.githubusercontent.com`.

Entries also cover their subdomains, so they stay narrow: never a shared parent such as `google.com`, `googleapis.com` or `gstatic.com`, which would unblock ad hosts. A compiler test enforces this for the common ones. Safe search still applies: `www.google.com` (Android's HTTPS probe) is rewritten, not listed. Android Auto has no confirmed own hosts; the list notes that and points to the bypass.

**Per-app bypass.** `FilterSettings.filterBypassApps` (default empty) lists packages the VPN excludes with `addDisallowedApplication`. The settings screen "Apps the filter skips" offers launcher apps (the existing `<queries>` launcher intent) plus Android Auto, which has no launcher icon and is named in `<queries>` as a package. When the set changes, the service builds a new tunnel first and then closes the old one, so DNS never leaves the filter in between. During a pause the closed tunnel picks up the set when it reopens.

Events for names an allow list let through carry that list in `DnsEvent.allowedBy`, so the activity log (0033) can say "Never blocked".

## Consequences

- Captive portals, Wi-Fi calling lookups, time sync and Play updates keep working whatever lists the user turns on.
- A host on the never-block list cannot be blocked by any list. Each new entry needs care.
- Under always-on lockdown ("Block connections without VPN") Android blocks bypassed apps instead of letting them skip the VPN. The screen says so. Not checked on a device.
- A bypassed app's DNS goes to the normal network unfiltered. That is the point; the shield still runs in it.
- Wi-Fi calling itself runs in system processes. If an ePDG name resolves only through the carrier's DNS, forwarding it to our DoH upstream still fails. Not handled; not checked on a device.
- Right after the VPN starts, before settings load, bypassed apps go through the filter for a moment. The tunnel is rebuilt once the settings arrive.

## Alternatives considered

- **Hard-code the hosts in `core:dns`:** needs an app update for each change. The list ships weekly.
- **Let the user turn the list off:** turning it off only breaks things; no user benefit.
- **Allow whole Google domains:** simpler, but unblocks ad and tracker hosts on `googleapis.com` and `google.com`.
- **`QUERY_ALL_PACKAGES` to list system apps such as IMS:** a sensitive Play permission (0026); launcher apps plus named packages cover the reported cases.
- **Pre-select banking apps for bypass:** we cannot know which apps are banking apps; default stays empty.
