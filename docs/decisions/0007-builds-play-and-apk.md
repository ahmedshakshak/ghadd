# 0007. Builds: `play` never ships ad-network lists

- **Status:** Accepted (confirmed 2026-12-17: no ad blocking on Play, opt-in included; everything else ships on Play as on the APK)
- **Date:** 2026-12-15
- **Type:** Policy
- **Affects:** `app` flavors, `blocklists/lists.yaml` (`allowedIn`), `tools/blocklist-compiler`, `core:data`

## Context

Google Play bans apps that block ads in other apps (Device and Network Abuse policy), whether on by default or opt-in. Users outside Play still want ad blocking.

## Decision

Two Android flavors from one codebase:

- **`play`** (Google Play): never ships or downloads ad-network lists. `AD_LISTS_ALLOWED = false`.
- **`apk`** (GitHub Releases, F-Droid): ad-network lists allowed. `AD_LISTS_ALLOWED = true`.

## Consequences

- A list whose `allowedIn` lacks `play` must never reach a `play` build. The compiler and the app both enforce this.
- Ad-domain events still reach the shield in `play` as early warnings, without blocking (see 0011).
- CI must build both flavors.

## Alternatives considered

- **One build, ads opt-in:** still banned on Play.
- **APK only:** loses most users, who install from Play.

## Amended (2026-12-17): confirmed; opt-in rejected again

Ahmed asked again for ad blocking on Play as an option, off by default, that the user turns on. It is rejected again.

Policy, read on 2026-12-17:

- Device and Network Abuse (https://support.google.com/googleplay/android-developer/answer/9888379) lists "Apps that block or interfere with another app displaying ads." as a violation. The policy names no opt-in or consent exception.
- VpnService (https://support.google.com/googleplay/android-developer/answer/12564964):
  - The declaration note says that any manipulation of ads that can affect monetization leads to rejection.
  - The allowed uses: parental control and enterprise management, app usage tracking, device security (for example anti-virus, MDM, firewall), network tools, web browsing, carrier apps.
  - Ad blocking is not on the list.

Decision (Ahmed, 2026-12-17):

- `play` is the `apk` build in every way except DNS ad blocking.
- `play` ships no ad-network block list, on or off. The observe list `ad-sdk-hints` stays (decision 0027).
- Everything else ships on Play as on the APK. This includes the shield's full-screen ad cover, cover-first on Sponsored posts, and the ads-only mode (Hide people off, Cover full-screen ads on). Decisions 0011 and 0047 (amended) record that risk and its fallback switch.

Alternatives considered again:

- **An opt-in ad list in `play`, off by default:** rejected. The policy line has no opt-in exception, and the VPN declaration rejects ad manipulation.
