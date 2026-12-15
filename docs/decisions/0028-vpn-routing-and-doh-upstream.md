# 0028. VPN routing, DoH upstream, foreground service and cache

- **Status:** Accepted (pause rule superseded by 0031)
- **Date:** 2026-12-16
- **Type:** Technical
- **Affects:** `feature:vpn`, `app` (consent, notification permission, setup), Play Console declarations, privacy text

## Context

Decision 0004 chose a DNS-only VPN that forwards allowed queries over DoH. Building it needs concrete choices: which addresses and routes, which upstream resolver, how the service stays alive on `targetSdk` 36, and how answers are cached.

## Decision

**Routing** (`TunnelConfig`):

- Interface `10.111.222.1/32` and `fdc4:6768:6164::1/128`. Virtual DNS servers `10.111.222.2` and `fdc4:6768:6164::2`, one per family.
- Routes: the two DNS addresses, plus host routes to about 60 well-known public resolver IPs (Google, Cloudflare, Quad9, OpenDNS, AdGuard, Mullvad, Control D, DNS.SB). Encrypted DNS to them fails, so browsers fall back to system DNS. Plain DNS to them on port 53 is answered and filtered by us. Other DoH hosts are caught by name (`hagezi-doh`).
- No other traffic enters the tunnel. Non-DNS packets to routed IPs (DoH on 443, DoT on 853, QUIC) are dropped.
- `allowBypass` is not set, so apps cannot skip the VPN. Our own app is excluded with `addDisallowedApplication`. This is load-bearing: our upstream IPs are on the routed list, and list downloads must not loop.
- `setMetered(false)`: the VPN adds no cost, so Android uses the real network's metered state. MTU 1500.

**Upstream** (`DohUpstream`): RFC 8484 POST, `application/dns-message`, over OkHttp, query id 0.

- Default: Cloudflare `https://cloudflare-dns.com/dns-query`. It does not filter, does not send the client subnet (ECS), and has a public, audited privacy policy.
- Fallback: Quad9 unfiltered `https://dns10.quad9.net/dns-query`. Swiss non-profit, no ECS.
- Bootstrap: each host maps to fixed IPs, so reaching the upstream never depends on any DNS.
- Each endpoint gets 4 s. On failure the next endpoint is tried; the last one that worked is tried first next time. If all fail, the client gets SERVFAIL.
- At most 64 upstream queries in flight. A query beyond that gets SERVFAIL at once.

**Cache** (`AnswerCache`): LRU, 1,024 entries, after the filter, so a list change applies at once. TTL is the smallest record TTL, or the SOA minimum for negative answers (RFC 2308), capped at 1 hour. Only NOERROR and NXDOMAIN answers with a TTL are kept. The key includes the EDNS, DO and CD bits.

**Large answers:** an answer larger than the client's UDP size (512 bytes without EDNS, else its EDNS size, at most 1,452) is sent empty with TC set. DNS over TCP to the tunnel is not handled yet (decision 0022).

**Foreground service type:** `systemExempted`, with `FOREGROUND_SERVICE_SYSTEM_EXEMPTED`. Android allows it for VPN apps the user consented to, it has no time limit, and it needs no special-use text. Android lint only knows the exact-alarm route, so `ForegroundServicePermission` is suppressed on the service. The service also supports always-on VPN.

**Pause:** the tunnel stays up and forwards every query unfiltered, with no events. Always-on with "Block connections without VPN" keeps working. The resume uses a plain coroutine delay, no alarm or wake lock, so it may come late in deep sleep.

**First run:** the APK bundles a copy of `safesearch.json` (`feature/vpn/src/main/assets/safesearch-fallback.json`), used until the first download. It is our own data (AGPL), not a third-party list, so decision 0010's no-bundling rule does not apply. This refines the first-run note in 0023: safe search works before the first download.

**Private DNS:** strict mode ("hostname") sends DNS around the tunnel. The service reports the host in `VpnState.Running.privateDnsHostname`. The UI must ask the user to set Private DNS to Automatic or Off.

## Consequences

- Only DNS enters the tunnel, so battery use stays low. The reader thread sleeps in `poll()`.
- Cloudflare sees every forwarded name and the device IP; blocked names never leave the phone. The privacy text must name the resolver.
- Dropped packets to routed resolver IPs make clients wait for a timeout before they fall back. Follow-up: answer them with a TCP reset or ICMP unreachable to fail fast.
- Large answers need TCP DNS to the tunnel, which is not built yet. They are rare.
- The bundled safe-search file must be refreshed when `blocklists/safesearch.yaml` changes.
- Play: the Console's foreground service declaration must list `systemExempted` for the VPN. The VpnService declaration (Play's VPN policy) is still needed.
- `feature:shield` must not depend on `feature:vpn` (AGENTS.md section 5). The app passes `DnsEventBus.events` to the shield.

## Alternatives considered

- **HaGeZi's full DoH IP list (about 1,200 IPv4 addresses) as routes:** more coverage, but it has no IPv6, adds many routes and bundles GPL data in the APK. Revisit if bypasses through unlisted IPs show up.
- **Quad9 9.9.9.9 or another filtering resolver as default:** it would block names by its own rules; our lists should decide.
- **Google Public DNS as default:** fine technically; Cloudflare's privacy terms are stronger.
- **DNS over TLS upstream:** needs our own framing on raw sockets; DoH with OkHttp gets HTTP/2, pooling and timeouts for free.
- **`specialUse` service type:** works too, but needs Play review text and gives nothing more. Fallback if Play objects to `systemExempted`.
- **No foreground service:** the system binding keeps an active VPN alive, but there is no notification for Pause and no clear sign the filter is on.
- **Close the tunnel on pause:** breaks the network under always-on lockdown.
