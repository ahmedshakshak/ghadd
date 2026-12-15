# 0007. Builds: `play` never ships ad-network lists

- **Status:** Accepted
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
