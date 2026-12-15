# 0004. Android domain filter: in-house DNS-only VPN

- **Status:** Accepted
- **Date:** 2026-12-15
- **Type:** Technical
- **Affects:** `feature:vpn`, `core:dns`, `core:blocklist`, `tools/blocklist-compiler`, `docs/architecture/blocklist-format.md`

## Context

The domain filter must block domains, force safe search and warn the shield about ad lookups. On Android this needs a local `VpnService`. We can fork an existing app or write a small one.

## Decision

Build a **minimal DNS-only VPN in Kotlin**. Do not fork RethinkDNS.

- Route only the virtual DNS IPs, plus known DoH resolver IPs, into the tunnel.
- Forward allowed queries over DoH (OkHttp, `protect()`ed sockets).
- Store blocklists as sorted FNV-1a 64-bit hashes in `.ghbl` files (`docs/architecture/blocklist-format.md`).
- Run in the same process as the shield, so ad-domain events reach it at once.

## Consequences

- Lowest battery use: only DNS enters the tunnel.
- No GPL or MPL obligations from a fork, and full control of the Play VPN declaration.
- We own all DNS, IP and UDP parsing. This needs strong unit tests.
- Estimated 7–9 weeks by hand.
- Cached lookups never reach the filter, so the ad signal to the shield is a hint only.

## Alternatives considered

- **RethinkDNS fork (Apache-2.0 app, MPL-2.0 core):** full-tunnel Go stack, more battery, much to strip, no DNS rewrites yet. 8–12 weeks plus rebasing.
- **personalDNSfilter, DNS66, AdAway (GPL):** design references only. DNS66 is archived.
- **AdGuard dnsproxy (Apache-2.0):** a drop-in later if we need DoQ or DNSCrypt upstreams.
- **Private DNS to a hosted resolver:** needs a server and gives the shield no early warning. Fallback only.
