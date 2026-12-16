# 0028. VPN routing, DoH upstream, foreground service and cache

- **Status:** Accepted (pause rule superseded by 0031; amended 2026-12-16 for phone review item 26: refusals, upstream race, serve stale, speed counts)
- **Date:** 2026-12-16
- **Type:** Technical
- **Affects:** `feature:vpn` (`TunnelLoop`, `DnsQueryHandler`, `DohUpstream`, `AnswerCache`, `DnsStats`), `core:dns` (`PacketRefusal`), `app` (consent, notification permission, setup, Diagnostics), Play Console declarations, privacy text

## Context

Decision 0004 chose a DNS-only VPN that forwards allowed queries over DoH. Building it needs concrete choices: which addresses and routes, which upstream resolver, how the service stays alive on `targetSdk` 36, and how answers are cached.

## Decision

**Routing** (`TunnelConfig`):

- Interface `10.111.222.1/32` and `fdc4:6768:6164::1/128`. Virtual DNS servers `10.111.222.2` and `fdc4:6768:6164::2`, one per family.
- Routes: the two DNS addresses, plus host routes to about 60 well-known public resolver IPs (Google, Cloudflare, Quad9, OpenDNS, AdGuard, Mullvad, Control D, DNS.SB). Encrypted DNS to them fails, so browsers fall back to system DNS. Plain DNS to them on port 53 is answered and filtered by us. Other DoH hosts are caught by name (`hagezi-doh`).
- No other traffic enters the tunnel. Non-DNS packets to routed IPs (DoH on 443, DoT on 853, QUIC, DoQ) are refused at once (item 26):
  - A TCP segment gets a TCP reset, as a closed port answers (RFC 9293 section 3.10.7.1). A SYN gets RST and ACK.
  - A UDP datagram not to port 53 gets ICMP port unreachable (RFC 792), or ICMPv6 port unreachable (RFC 4443). The message quotes the datagram, up to 576 bytes for IPv4 and 1,280 for IPv6.
  - No refusal for a reset, ICMP, a fragment or a multicast address. Refusals are rate limited: 50 at once, then 50 a second. Beyond that the packet is dropped.
  - DNS over TCP to the virtual DNS servers gets a reset too, so a client fails fast instead of waiting.
- `allowBypass` is not set, so apps cannot skip the VPN. Our own app is excluded with `addDisallowedApplication`. This is load-bearing: our upstream IPs are on the routed list, and list downloads must not loop.
- `setMetered(false)`: the VPN adds no cost, so Android uses the real network's metered state. MTU 1500.

**Upstream** (`DohUpstream`): RFC 8484 POST, `application/dns-message`, over OkHttp, query id 0.

- Default: Cloudflare `https://cloudflare-dns.com/dns-query`. It does not filter, does not send the client subnet (ECS), and has a public, audited privacy policy.
- Fallback: Quad9 unfiltered `https://dns10.quad9.net/dns-query`. Swiss non-profit, no ECS.
- Bootstrap: each host maps to fixed IPs, so reaching the upstream never depends on any DNS.
- **Race (item 26):** the leader gets each query first. After an 80 ms head start without a usable answer, the other endpoint gets it too. An error or a non-DNS answer from the leader starts the other one at once.
- The first usable answer wins. The other request is cancelled. SERVFAIL or REFUSED is used only when the other endpoint does no better.
- The leader is Cloudflare. A failure, not a slow answer, moves the lead to the endpoint that answered. Each request gets 4 s. If all fail, the client gets SERVFAIL.
- At most 64 upstream queries in flight, background refreshes included. A query beyond that gets SERVFAIL at once. OkHttp may run 128 requests, 64 per host, so the race never waits in its queue.
- HTTP/2 carries all requests to one host on one pooled connection. A warm-up asks each endpoint for the root's name servers (`. NS`, the same for every user). It runs when the tunnel starts, on a new default network, and on screen on or unlock (at most once a minute). A new default network also closes idle connections of the old one.

**Cache** (`AnswerCache`): LRU, 1,024 entries, after the filter, so a list change applies at once. TTL is the smallest record TTL, or the SOA minimum for negative answers (RFC 2308), capped at 1 hour. Only NOERROR and NXDOMAIN answers with a TTL are kept. The key includes the EDNS, DO and CD bits.

**Serve stale (item 26, RFC 8767):** for 1 hour after its TTL, a cached answer still answers at once. Every TTL in it is 30 s. The tunnel then fetches it again in the background, once per 30 s at most. A failed refresh keeps the old answer. The filter decides before the cache, and the CNAME chain is checked on each hit. So a name that is blocked or rewritten now never gets a stale forward. Rewrite targets in the cache answer at once too.

**Speed counts (item 26, `DnsStats`):** in memory only, since the app started. Per query: filter at once, cache, stale cache, or upstream. Upstream time p50 and p95, which endpoint won, races with both endpoints, timeouts, failures, SERVFAILs sent, resets and ICMP messages sent or held back, and the most queries in flight. Diagnostics shows them in "Site filter speed". While debug reports are on (0046), logcat gets one `GhaddDebug dns ...` line a minute at most. No names, counts only.

**Large answers:** an answer larger than the client's UDP size (512 bytes without EDNS, else its EDNS size, at most 1,452) is sent empty with TC set. DNS over TCP to the tunnel is not handled yet (decision 0022).

**Foreground service type:** `systemExempted`, with `FOREGROUND_SERVICE_SYSTEM_EXEMPTED`. Android allows it for VPN apps the user consented to, it has no time limit, and it needs no special-use text. Android lint only knows the exact-alarm route, so `ForegroundServicePermission` is suppressed on the service. The service also supports always-on VPN.

**Pause:** the tunnel stays up and forwards every query unfiltered, with no events. Always-on with "Block connections without VPN" keeps working. The resume uses a plain coroutine delay, no alarm or wake lock, so it may come late in deep sleep.

**First run:** the APK bundles a copy of `safesearch.json` (`feature/vpn/src/main/assets/safesearch-fallback.json`), used until the first download. It is our own data (AGPL), not a third-party list, so decision 0010's no-bundling rule does not apply. This refines the first-run note in 0023: safe search works before the first download.

**Private DNS:** strict mode ("hostname") sends DNS around the tunnel. The service reports the host in `VpnState.Running.privateDnsHostname`. The UI must ask the user to set Private DNS to Automatic or Off.

## Consequences

- Only DNS enters the tunnel, so battery use stays low. The reader thread sleeps in `poll()`.
- Cloudflare sees most forwarded names and the device IP; blocked names never leave the phone. The privacy text must name the resolver.
- **Two providers see some names.** Quad9 sees each name that Cloudflare does not answer within 80 ms, and every name while Quad9 leads after a Cloudflare failure. Both are non-filtering, send no client subnet and have public privacy policies. Diagnostics counts how many queries went to both.
- **Open before a release:** the privacy texts still say Quad9 gets lookups only when Cloudflare is down. They must say "when Cloudflare is slow or down", word for word in English and Arabic: `disc_vpn_does_4` and `about_privacy_body` (`app` strings), `docs/store/privacy-policy.md`, `docs/store/play-disclosures.md`, `docs/store/play-console.md`. Not changed here: customer-facing privacy text needs Ahmed's review.
- Encrypted DNS to a routed resolver fails at once, so browsers and apps fall back to system DNS (us) without a timeout. Before item 26 the packets were dropped.
- A stale answer can be up to 1 hour old. Apps see a 30 s TTL and ask again; by then the refresh has replaced it.
- Not checked on a device yet: that Android delivers our resets and ICMP messages to the app's socket, and how much faster pages load. A/B on the phone: filter on against paused, with the Diagnostics numbers.
- Large answers need TCP DNS to the tunnel, which is not built yet. They are rare.
- The bundled safe-search file must be refreshed when `blocklists/safesearch.yaml` changes.
- Play: the Console's foreground service declaration must list `systemExempted` for the VPN. The VpnService declaration (Play's VPN policy) is still needed.
- `feature:shield` must not depend on `feature:vpn` (AGENTS.md section 5). The app passes `DnsEventBus.events` to the shield.

## Alternatives considered

- **Sequential fallback only, no race (before item 26):** a lost packet or a stalled connection cost the full 4 s timeout.
- **A head start from the leader's own p90:** fewer queries reach Quad9, but the head start would move with load and be hard to reason about. The 80 ms constant and the Diagnostics counts let us tune it from data.
- **HTTP/2 PING keepalive on idle connections:** finds dead connections, but wakes the radio every few seconds. The warm-up on wake and network change costs two small requests instead.
- **ICMP "administratively prohibited" instead of "port unreachable":** some stacks treat it as a soft error and keep waiting. Port unreachable gives `ECONNREFUSED` at once.
- **Serve stale for 1 day (RFC 8767 suggests 1 to 3 days):** an hour covers a normal day of use and keeps old answers short-lived.
- **HaGeZi's full DoH IP list (about 1,200 IPv4 addresses) as routes:** more coverage, but it has no IPv6, adds many routes and bundles GPL data in the APK. Revisit if bypasses through unlisted IPs show up.
- **Quad9 9.9.9.9 or another filtering resolver as default:** it would block names by its own rules; our lists should decide.
- **Google Public DNS as default:** fine technically; Cloudflare's privacy terms are stronger.
- **DNS over TLS upstream:** needs our own framing on raw sockets; DoH with OkHttp gets HTTP/2, pooling and timeouts for free.
- **`specialUse` service type:** works too, but needs Play review text and gives nothing more. Fallback if Play objects to `systemExempted`.
- **No foreground service:** the system binding keeps an active VPN alive, but there is no notification for Pause and no clear sign the filter is on.
- **Close the tunnel on pause:** breaks the network under always-on lockdown.
