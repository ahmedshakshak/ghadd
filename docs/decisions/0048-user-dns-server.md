# 0048. The user's own DNS server for the site filter

- **Status:** Accepted
- **Date:** 2026-12-17
- **Type:** Policy
- **Affects:** `core:model` (`FilterSettings.dnsServer`, `DnsServerUrl`), `feature:vpn` (`UpstreamSelector`, `UserServerUpstream`, `DohDns`, `DnsServerCheck`, `AnswerCache`, `DnsQueryHandler`, `DnsStats`, `VpnController.dnsServerFailing`), `app` (DNS server screen, Settings, Home, Diagnostics, `disc_vpn_does_4`, `about_privacy_body`), `docs/store/*`, `fastlane/metadata`. Amends 0028.

## Context

All allowed lookups go to Cloudflare, with Quad9 as the fallback (decision 0028). Some users want a DNS server of their own choice, as with Android's Private DNS. Private DNS in strict mode skips our filter, so it is no answer (0028). A server the user chooses may filter by its own rules. That is the user's choice, not Ghadd's. Ghadd's own lists keep the store rules of 0007.

## Decision

**Choice.** Site filter settings get a "DNS server" row. It shows the server in use and opens a screen with two options:

- **Default:** Cloudflare leads and Quad9 is the fallback, with the race of 0028.
- **Your own server:** a DNS-over-HTTPS address, `https://host[:port]/path`. An IP-literal host is fine.

Rules:

- DNS over HTTPS only. Plain DNS and plain HTTP are refused, so every lookup that leaves the phone stays encrypted.
- No presets. The app, the docs and the store listing name no filtering server. They do not say what a server should filter. The field's example is `https://dns.example.com/dns-query`.
- Both flavors get the setting. The `play` build's own lists still follow 0007.
- Picking your own server shows one sentence: that server sees every allowed lookup and the phone's IP address.

**The filter decides first.** Allow, block and observe lists, safe search, the cache and serve stale stay as they are. Only the upstream for allowed names changes.

**Upstream with the user's server** (`UserServerUpstream`):

- The user's server gets each query alone. It is never raced against Cloudflare: a race would undo what it filters.
- A query it fails goes to the default path, the race of 0028. A failure is an error, a timeout after 4 s, or an answer that is not DNS.
- That stand-in answer is not cached. Its TTLs are cut to 30 s. So the user's server answers again as soon as it is back.
- SERVFAIL and REFUSED from the user's server are its own answer, not a failure. Some servers refuse names on purpose.
- After 3 failures in a row the server rests for 30 s. Queries then go straight to the default path, with no 4 s wait.
- After the rest, one query at a time checks the server again. One good answer ends the rest.
- `DnsStats` counts the user's answers and the stand-ins. Diagnostics shows both in "Site filter speed". The user's answer times join the upstream p50 and p95.

**A failing server in the UI.** "Keeps failing" is the rest above. It shows only while the filter runs. It stays calm: no amber and no notification, because Ghadd's own filter still works.

- DNS server screen: a grey note, "Your server is not answering". Below it: "<host> did not answer. Ghadd uses Cloudflare and Quad9 until it answers again."
- Settings row: "Cloudflare, until <host> answers again".
- Home: the site filter row stays teal and keeps "On. Blocks harmful sites.". It gets one line, "Your DNS server is not answering. Cloudflare answers for now.", and a "DNS server" link.

**Check on save** (`DnsServerCheck`):

- The address must be valid (`DnsServerUrl`). A `{?dns}` template suffix is dropped. The normal form is stored.
- Then one `A` lookup of `example.com` (RFC 2606) must get NOERROR or NXDOMAIN within 4 s.
- A failure says why: no answer, not DNS (often a wrong path), refused, or what is wrong with the address. The old setting stays.
- "Default" needs no check. It is saved at once.

**Bootstrap.** The user's host resolves over the default DoH servers: A and AAAA at once (`DohDns`). It never resolves through the tunnel or the network's plain DNS. The default hosts keep their fixed IPs. An IP-literal host needs no lookup. The bootstrap uses its own `DnsStats`, so Diagnostics counts only lookups from apps.

**Routed resolver IPs (0028).** About 60 public resolver IPs are routed into the tunnel, and DoH to them is refused for other apps. The user's server may be one of them. It still works:

- The service calls `addDisallowedApplication(packageName)` for our own app. Android applies this per app (UID): none of our sockets use the VPN's routes, whatever the destination.
- So our requests to a routed IP go out on the real network, as before. Our requests to 1.1.1.1 and 9.9.9.10 work today for the same reason.
- A unit test checks that every routed IP is a valid server address. The OS part is not testable on the JVM.
- The `hagezi-doh` bypass list does not touch the user's server name either: our own lookups never enter the filter.

**Changing the server** (`UpstreamSelector.use`):

- The new server applies to the next query. There is no new tunnel and no VPN restart.
- The answer cache is cleared. An answer asked for before the change is not stored: `AnswerCache` keeps a generation count.
- The new connection is warmed up with the `. NS` query of 0028.
- The service reads the choice straight from the settings store, not after the lists load. After a start, a query waits up to 2 s for the stored choice. So the first lookups go to the chosen server.

**Storage.** `FilterSettings.dnsServer: String?`, the address in normal form. Null is the default. Settings saved before it load unchanged. A stored address that is no longer valid reads as the default.

**Privacy and store texts.** These say that allowed lookups go to Cloudflare (and Quad9), or to a DNS-over-HTTPS server the user chooses. Then Cloudflare and Quad9 get only that server's name and the lookups it does not answer.

- `disc_vpn_does_4` and `about_privacy_body`, in English and Arabic.
- `docs/store/play-disclosures.md`, `docs/store/privacy-policy.md` and `docs/store/play-console.md` (sections 2, 5 and 7).
- `fastlane/metadata` and `docs/store/fdroid.md`.

## Consequences

- A user can choose a server that filters by its own rules, in both builds. Ghadd ships no list for it and suggests none, so 0007 still holds.
- The user's server sees every allowed lookup and the phone's IP address. The app says so when the user picks it.
- Cloudflare and Quad9 still see the user's server name and the stand-in lookups. The privacy texts say so.
- A failing server costs up to 4 s for each of the first 3 failed queries. After that, the rest keeps lookups fast.
- During a rest, lookups skip what the user's server filters, 30 s at a time. Ghadd's own lists still apply. The UI says so.
- Our cache is cleared on a change. Android's own DNS cache is not: an app may use an answer it got before the change until its TTL ends.
- The VPN disclosure text changed (`disc_vpn_does_4`). The VPN disclosure screen in the Play demo video may need a new take (0045).
- F-Droid's `NonFreeNet` case is weaker: the user can avoid Cloudflare.
- Not checked on a device yet: a real DoH server, the rest after failures, and a routed resolver IP as the user's server.

## Alternatives considered

- **Race the user's server against Cloudflare:** faster, but Cloudflare's answer would win for names the user's server filters.
- **Plain DNS (port 53) or DNS over TLS:** plain DNS is not encrypted, and Play's data safety form says "encrypted in transit". DNS over TLS needs our own framing (0028).
- **Presets of known servers:** easier for users. But a preset is Ghadd's own pick of what to filter, not the user's. Ruled out by Ahmed.
- **Fail closed (SERVFAIL) when the user's server fails:** keeps its filtering, but the internet stops while it is down.
- **Also fall back on SERVFAIL and REFUSED:** would undo servers that refuse names on purpose.
- **No rest after failures:** every query would wait 4 s while the server is down.
- **Resolve the user's host with the network's DNS:** not encrypted.
- **A new tunnel on a change, as for block-list changes (0044):** also clears Android's cache, but drops the apps' open connections. Clearing our cache is enough for a change of server.
- **A notification or an amber Home row when the server fails:** too loud. Ghadd handles it, and its own filter still works.

## Amendment 2026-12-20 (test-phase change 15)

- An address with no path is no longer refused at once. "Check and save" adds `/dns-query` and runs the normal check.
- If that check passes, the full address is saved and shown in the field.
- If it fails, the user sees "Add the path, for example /dns-query." The old setting stays.
- A path the user typed is never changed, even when its check fails.
- Every other rule above stays.

## Amendment 2026-12-22 (test-phase changes 34 and 35)

- An address with no protocol gets `https://`. With the rule above, `dns.example.com` becomes `https://dns.example.com/dns-query`. A host with a port works too.
- A protocol the user typed is never changed. `http://`, `tls://` and `sdns:` keep their message: Ghadd sends lookups over HTTPS only.
- "Check and save" dims when tapped and says "Checking…". The check shows for at least 0.6 s, so a quick answer does not look like a dead button.
- After a save it stays dimmed until the address changes, the check fails, or the saved server stops answering.
