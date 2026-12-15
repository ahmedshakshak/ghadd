# 0016. iOS: no Apple organization account for now

- **Status:** Accepted
- **Date:** 2026-12-15
- **Type:** Business
- **Affects:** future `ios/`, iOS defaults in `blocklists/lists.yaml`

## Context

Apple accepts VPN-based apps only from organization developer accounts, which need a D-U-N-S number. We do not have one. A hosted resolver costs about $70–80 a month per 1,000 users.

## Decision

iOS ships **without the on-device DNS tunnel**. It uses:

- **Screen Time** (ManagedSettings): Apple's adult filter and app blocks, one Face ID prompt.
- **The filtered browser** (see 0018) as the only image filter.

The tunnel and ad-network blocking come later, if an organization account is registered.

## Consequences

- No ad blocking and no custom lists on iOS for now.
- Needs Apple's Family Controls entitlement.
- Screen Time domain lists break past about 49 entries, so large lists wait for the tunnel.

## Alternatives considered

- **Hosted resolver via encrypted DNS settings:** recurring cost; iCloud Private Relay bypasses it. Fallback only.
- **Register an organization now:** not available yet.
