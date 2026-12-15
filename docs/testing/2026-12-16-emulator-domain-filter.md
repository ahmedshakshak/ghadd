# Ghadd domain-filter emulator test (Android 16, emulator-5554)
Shots: /private/tmp/claude-501/s/017191989520/scratchpad/emu-shots/

1. Onboarding (apk): PASS. 01 welcome, 02/02b VPN disclosure, 03/03b accessibility disclosure, 04 whom, 05 start filter, 06 notification dialog, 07 VPN consent, 08 shield step (Skip for now exists), 09 done. Text complete, no people imagery.
   Bug A (minor): step 3 opens already scrolled to the bottom (title hidden, 03). Scroll state from step 2 carries over.
2. VPN running: PASS. dumpsys: `NetworkAgentInfo{... VPN CONNECTED extra: VPN:com.ghadd.app}` tun0 10.111.222.1/32. Routes are DNS-server /32s only (8.8.8.8, 1.1.1.1, 9.9.9.9 ...), no default route. Notification: channel ghadd_vpn, "Filter is on", action "Pause 15 min" (15). Home shows Domain filter On (10).
3. Lists: PASS. files/lists/CURRENT -> set-*; 22 .ghbl + manifest.json + safesearch.json. Lists were already present after onboarding. "Update now" (14) shows "Updating", ~30 s, swaps to a new set dir, removes the old one, blocking keeps working.
4. DNS (apk): PASS except plan-data point.
   example.com 104.20.23.154, wikipedia.org 185.15.58.224 resolve.
   pornhub.com, www.pornhub.com, xvideos.com, bet365.com, tinder.com -> ping shows 127.0.0.1 (code returns 0.0.0.0; ping prints loopback for it).
   googleads.g.doubleclick.net, pagead2.googlesyndication.com, ads.yahoo.com, stats.g.doubleclick.net blocked; a.b.stats.g.doubleclick.net blocked (subdomain).
   NOTE: bare `doubleclick.net` and ad.doubleclick.net resolve (142.250.75.x). Not in HaGeZi multi-normal. Plan expectation wrong, not an app bug.
   Safe search: www.google.com -> forcesafesearch.google.com 216.239.38.120; www.youtube.com -> restrictmoderate.youtube.com 216.239.38.119; www.bing.com -> ax-0007.ax-msedge.net 150.171.27.16 (= strict.bing.com).
   use-application-dns.net, dns.google -> unknown host (NXDOMAIN).
5. Pause/Resume/Stop: PARTIAL.
   Pause works for new names (xhamster.com, redtube.com resolve; bing safe search off). Resume works for new names (xnxx.com blocked, bing back).
   Stop: PASS. 0 VPN agents in dumpsys, notification gone, pornhub.com resolves 66.254.114.41 (16/24).
   Bug B: stale DNS cache. While paused, pornhub.com stayed 127.0.0.1 and www.google.com stayed safe search (cached). After Resume, xhamster.com and redtube.com (resolved while paused) stayed unblocked for 5+ min. Stop clears it (network teardown).
6. Out of scope.
7. Play flavor: PASS. Lists dir has no hagezi-multi/pro files, adds ad-sdk-hints.ghbl. pornhub/bet365/tinder blocked. doubleclick.net 142.250.75.46, googleads.g.doubleclick.net 142.251.152.155, pagead2.googlesyndication.com, stats.g.doubleclick.net, ads.yahoo.com all resolve (not blocked). Lists screen (33-play-lists-3): no "Ads" category, "Ad warnings for the shield" section with 51 domains, text "This list blocks nothing". Bypass names NXDOMAIN, safe search works.
8. Arabic: PASS. 20, 21, 22. RTL mirrored (back link/title/switches), no clipped text. Locale applied live. Reset to en.
9. Logs: no crash buffer entries, no ANR, no StrictMode from the app. Only hiddenapi warnings (Compose, AccessibilityNodeInfo selection) and one AppOps SecurityException from the uninstall/reinstall race.

## Bugs
A. Disclosure scroll position carries over (onboarding step 3). Expected: top of screen. Likely: shared scroll state/`verticalScroll` in the onboarding screen composable reused between steps; reset or key by step.
B. DNS answers cached by Android after Pause/Resume. Steps: start, resolve xhamster.com -> pause -> resolve -> resume -> resolve. Expected: blocked right after Resume. Actual: unblocked answer served from the network DNS cache. Likely: the VpnService (pause/resume handler in feature/vpn) should re-establish the tunnel or call setUnderlyingNetworks/new Builder.establish() to flush the cache; or return TTL 0 (small TTL) on answers produced while paused and on blocked/safe-search answers. Check TTL in core/dns DnsResponses.
