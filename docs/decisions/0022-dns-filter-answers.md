# 0022. DNS filter answers and bypass protections

- **Status:** Accepted (amended 2026-12-16 by 0028 for phone review item 26: stale forwards, refusals)
- **Date:** 2026-12-15
- **Type:** Technical
- **Affects:** `core:dns` (`FilterEngine`, `DnsResponses`, `SafeSearchRules`), `feature:vpn`, `docs/architecture/safesearch-format.md`, `tools/blocklist-compiler`

## Context

The DNS-only VPN (0004) must answer blocked and rewritten names itself. The answer style changes how apps and browsers react. Browsers also have ways to skip system DNS: their own encrypted DNS (DoH), resolver discovery, and HTTPS records with IP hints.

## Decision

**Order of checks** in `FilterEngine.decide`: built-in protections, then safe-search hosts (exact match), then lists. Allow lists beat block lists.

**Answers:**

| Case | Answer | TTL |
| --- | --- | --- |
| Block, category `bypass` (encrypted DNS resolvers) | NXDOMAIN, so browsers fall back to system DNS | SOA, 60 s |
| Block, any other category, type A | `0.0.0.0` | 60 s |
| Block, any other category, type AAAA | `::` | 60 s |
| Block, any other category, other types | NODATA | SOA, 60 s |
| Safe-search host | CNAME to the target, plus the target's CNAME chain and records from upstream | minimum upstream TTL |
| Upstream fails during a rewrite | SERVFAIL | none |

- Negative answers carry a synthesized SOA (`ghadd.invalid`, minimum 60) so clients cache them for 60 s (RFC 2308).
- Every answer echoes the query id, opcode, question, RD and CD, and sets RA.
- Synthesized answers never carry an EDNS OPT record. They are small, so they fit the 512-byte limit without EDNS.
- Forwarded answers may come from an expired cache entry for up to 1 hour, with every TTL set to 30 s (0028, serve stale). The filter decides first, so blocks and rewrites above never come from a stale forward.

**Built-in protections, always on:**

- `use-application-dns.net` (Firefox DoH canary): NXDOMAIN. Firefox then keeps its DoH off.
- `_dns.resolver.arpa` (Discovery of Designated Resolvers, RFC 9462): NXDOMAIN. Clients cannot learn an encrypted resolver to move to.
- HTTPS (65) and SVCB (64) queries for safe-search hosts: NODATA. Their IP hints would skip the rewrite.

These use reserved list ids (`builtin-doh-canary`, `builtin-ddr`, `builtin-safe-search-hints`) so events and statistics can tell them apart.

**`safesearch.json` contract:** see `docs/architecture/safesearch-format.md`. The compiler expands `safesearch.yaml`; the app matches hosts exactly. `strictTarget` applies when the user picks strict YouTube (0008).

## Consequences

- Blocked pages fail fast: a connection to `0.0.0.0` or `::` fails at once on the device. With NXDOMAIN, some apps retry or try another resolver.
- Browsers with DoH on "default" fall back to our DNS. DoH set to "strict" or a hard-coded IP still needs the IP routes of 0004.
- Short TTLs mean a list change takes effect within a minute.
- Rewrites cost one upstream query for the target.
- Not handled yet: DNS over TCP to the virtual resolver, and truncation (TC) for large forwarded answers. Since item 26 (0028), a TCP connection to the virtual resolver gets a reset at once, so the client fails fast instead of waiting. `feature:vpn` must answer queries with zero or several questions with FORMERR, not forward them.

## Alternatives considered

- **NXDOMAIN for every block:** some apps retry other names or wait; it also hides the difference between "blocked" and "does not exist".
- **REFUSED for blocks:** clients try the next resolver, which may be outside the filter.
- **Answer with a block-page IP:** HTTPS makes a block page show a certificate error; it adds a server.
- **Echo the client's EDNS OPT:** we would have to handle versions, options and DNSSEC bits correctly. No gain for small answers.
- **Flatten rewrites to the target's addresses only:** loses the upstream CNAME chain that some targets use; the chain is cheap to keep.
