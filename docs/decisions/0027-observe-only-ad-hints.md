# 0027. Observe-only lists for ad hints on Play

- **Status:** Accepted
- **Date:** 2026-12-15
- **Type:** Policy
- **Affects:** `docs/architecture/blocklist-format.md`, `blocklists/lists.yaml`, `blocklists/curated/ad-sdk-hints.txt`, `tools/blocklist-compiler`, `core:blocklist`, `core:dns`, `core:data`, `feature:vpn`, `feature:shield`

## Context

Decisions 0007 and 0011 say the `play` build never blocks ads, but the shield still gets early ad warnings from DNS. Without an ad list in `play`, no DNS event ever has the `ads` category, so the shield gets no warning there.

## Decision

- Add a third list kind, `observe`. A match is forwarded upstream like any allowed name. The app only emits a `DnsEvent` with the list's category.
- Matching order: allow, then block, then observe. Allow and block lists keep their meaning.
- `play` ships one small curated observe list: `ad-sdk-hints` (`blocklists/curated/ad-sdk-hints.txt`), category `ads`, `allowedIn: [play]`, `defaultOn: [play]`. It holds about 50 ad-serving domains of major ad SDKs and exchanges. No analytics or app-config domains.
- `apk` and `ios` keep their ad block lists and get no observe list. Their ad events come from blocks.
- The compiler rejects an `ads` list of kind `block` that is allowed in `play`.
- `FilterEngine` returns `Decision.Forward(listId, category)` for an observed name. The `DnsEvent` is a FORWARD event with that list id and category, so `DnsEvent.isAd` is true in both builds.
- The user can turn the observe list off like any other list (`listOverrides`).

## Consequences

- The shield gets ad warnings in `play` without any blocking, so Play's ad-interference rule is not touched by the DNS layer.
- The list is small and curated by hand. It misses ad domains that are not on it. The `apk` lists are far larger.
- A new list kind is a format change for readers. Old app builds reject a manifest with `observe` and keep their last good set (decision 0023). This is acceptable before the first release.
- Events are hints only: cached lookups never reach the filter (decision 0004).

## Alternatives considered

- **Ship a full ad list in `play` with blocking turned off in code:** the list would still be an ad-network list in the Play build, which 0007 forbids.
- **Hard-code ad domains in `core:policy`:** needs an app update to change; lists update weekly.
- **No DNS ad signal on Play:** the shield would rely on screen signals only, which come later than the DNS lookup.
