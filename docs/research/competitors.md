# Competitor research for Ghadd v1

- **Date:** 2026-12-15. Store figures were seen on this date.
- **Scope:** Muslim gaze filters, image and accountability filters, and DNS filter apps.
- **Method:** Store listings, GitHub repos and issues, help centers and public reviews. Single Play reviews have no URL, so review themes cite the listing.
- **Limits:** Reddit could not be fetched. Some Covenant Eyes help pages came only as search extracts, marked "(extract)". Anything not confirmed is marked **unconfirmed**.
- **Status:** Research only. Proposals name the decision they touch; none is changed.

## 1. Comparison tables

### Muslim-focused

| Product | Platforms | Price | How it filters | Image filter | Anti-bypass | Arabic | Scale |
| --- | --- | --- | --- | --- | --- | --- | --- |
| HaramBlur app [hb-play] | Android, iOS | Free + paid Pro ($3.99–$34.99) | Android: accessibility screen scan, on device. iOS: inside its own app only [hb-ios] | Gender blur; current models unconfirmed | Pro: password lock, alerts (Android details unconfirmed) | iOS yes; Android unconfirmed | 500K+, 4.7★, 15.2K reviews |
| HaramBlur extension [hb-gh] | Chrome, Edge, Brave, Firefox, Safari | Free core, paid Pro [hb-sponsor] | In the page | Old open build: face detection, face-based gender, nsfwjs [hb-7] | Paid password lock [hb-207] | Yes, with RTL bugs [hb-218] | Chrome 80K users, 4.8★ [hb-cws] |
| Kahf Guard [kahf-play] | Android, iOS | DNS free; Premium from $48/yr (sources differ) | Hosted Private DNS, no VPN [kahf-setup]; accessibility for app and Reels blocks | None [kahf-faq] | Uninstall delay 1 min–6 h, DNS-change lock, VPN/Tor blocker, partner | Yes [kahf-ios] | 1M+, 4.8★, 78.8K reviews |
| Kahf Browser [kb-play] | Android, iOS, Windows, macOS | Free | Browser only | On-device body blur; men, women or both | PIN on settings | Unconfirmed | 100K+, 4.3★ |
| PordaAI [porda-gh] + Muslim AI Browser [mab-play] | Windows; Chrome; Android via the browser | Free, donations, AGPL-3.0 | Desktop screenshots; in-browser on Android | Custom detector; male or female | Unconfirmed | Yes [porda-cws] | Browser 50K+, 4.8★ |
| Tahir [tahir-play] | Android, iOS | Free, ads + IAP | Browser; domain blocks, safe search | Blur all images, or people (beta) | Unconfirmed | Yes | 10K+, 4.7★ |
| Halal Screen Guard [hsg-play] | Android | Unconfirmed | MediaProjection capture | Women, men, NSFW, under-13 | Unconfirmed | Unconfirmed | 100+ |
| Noor-ul-Basar [noor-cws], StayHalal [sh-cws] | Chrome only | Free | In the page | Noor: awrah-based (claimed) | None | Noor: yes | 13 and 8 users |

### Image and accountability filters

| Product | Price | How it works | Images | Anti-bypass | Arabic | Scale |
| --- | --- | --- | --- | --- | --- | --- |
| Canopy [canopy] | $8.33–$12.50/mo, yearly | VPN to a cloud filter, CA certificate, accessibility [canopy-ag] | Real-time nudity removal, in the cloud | Partner or "AI Ally" approves removal [canopy-adults] | No: English, Hebrew [canopy-ios] | 63K+, 2.3★ |
| Covenant Eyes (Victory) [ce] | $19/mo | Random screenshots scored on device, VPN [ce-privacy] | Blurred, after-the-fact reports | Ally reports; Android uninstall code dropped [ce-uninst] (extract) | None found | ~836K, 4.4★ [ce-cs] |
| BlockerX [bx] | $109.92/yr | Accessibility, optional VPN, safe search [bx-ag] | Claims image analysis (unconfirmed) | Uninstall protection, ally alerts | iOS yes [bx-ios] | ~7.3M, 4.4★ |
| Truple [truple] | $16/mo | Random screenshots, on-device nudity flags | Reports only | Tamper and silence alerts; no lock | Unconfirmed | ~63K, 4.6★ [truple-cs] |
| Accountable2You [a2y-price] | $11/mo | Accessibility activity reports | None | Typed uninstall reason, partner email [a2y-uninst] | Unconfirmed | ~72K, 4.0★ [a2y-cs] |
| Bark [bark] | $5–$14/mo | Monitoring; sideload only on Android | Alerts | Parent-managed | No [bark-lang] | Off Play |

### DNS filters

| Product | License, price | Android method | Private DNS handling | Arabic |
| --- | --- | --- | --- | --- |
| SafeDNS [safedns] | Closed, paid | VPN to cloud; PIN, device admin | Unconfirmed | Unconfirmed |
| CleanBrowsing [cb-mode] | Closed; free filters | Private DNS; DNS-only DoH tunnel as fallback | Detects blocked port 853, offers the tunnel | Unconfirmed |
| NextDNS [nextdns-aa] | Closed; free tier | Private DNS only; no Android app | Not applicable | Unconfirmed |
| AdGuard [ag-gh] | Closed; free + paid | Full local VPN; "Mini" on Play [ag-mini] | Documents the conflict; rule workaround [ag-compat] | Unconfirmed |
| RethinkDNS [rethink-gh] | Apache-2.0, free | Local VPN; "DNS (battery saver)" mode | Dialog with a Settings button [rethink-str] | Yes [rethink-res] |
| Blokada [blokada-56] | MPL-2.0; v6 paid | v5 local VPN, off Play; v6 Private DNS, on Play | v5 popup [blokada-pdns] | Yes [blokada-lang] |
| personalDNSfilter [pdf-fdroid] | GPL-2.0, free | DNS-only VPN, one virtual DNS IP [pdf-svc] | FAQ says turn it off [pdf-faq] | Yes [pdf-res] |

## 2. Per-competitor notes

Facts already in the tables or lessons are not repeated here.

**HaramBlur (closest competitor).** One developer makes the extension and the apps. The Android listing has its own disclosure paragraph: it reads the screen, works locally and collects no personal data [hb-play]. Its Data safety form says it shares browsing history and collects approximate location [hb-ds]. Early Android builds were an in-app browser; system-wide mode came about March 2026 [hb-play]. Users praise system-wide blur and on-device work [hb-play]. New versions are closed source since August 2025 [hb-148].

**Kahf Guard.** Setup: pick a level, copy a hostname, paste it into Private DNS, verify, then turn on optional locks [kahf-setup]. The recommended level forces safe search; only "Strong" adds YouTube Restricted Mode [kahf-setup]. The listing says accessibility is "Used only to detect which screen is active." Yet it also describes on-screen keyword scanning [kahf-play]. Sign-in with Google or Apple is required, which users dislike [kahf-play].

**Other Muslim apps.** Kahf Browser users report over-blur, slow pages and crashes [kb-play]. PordaAI's detector was trained on about 40–50k boxes [porda-gh]. Tahir says its gender blur is about 70% accurate [tahir-ios]. Halal Screen Guard asks screen-capture consent each session [hsg-play].

**Name check (0001).** No app called "Ghadd" is on Play [ghadd-search]. "GazeGuard by Islam AI" is a new Chrome extension [gg-cws].

**Canopy.** Setup asks for overlay, restricted settings, accessibility, usage access and a certificate [canopy-samsung]. Its Play text links accessibility to "behavioral disabilities" [canopy-ag]. One tester's setup took ten minutes with freezes [canopy-review].

**Covenant Eyes, Truple, Accountable2You.** All three report after the fact and do not block [ce-privacy] [truple] [a2y-install]. All publish per-brand battery steps [ce-batt] [truple-oem] [a2y-a11y]. Truple says developers cannot fix OEM battery optimizers [truple-oem]. Truple admits false positives in its FAQ [truple-faq].

**BlockerX and Bark.** BlockerX's main complaint is paywalls [bx-cs]. Bark is sideload-only on Android because of Play's policy on monitoring texts [bark].

**DNS apps.** SafeDNS's Play app was last updated in 2022 [safedns-play]. AdGuard was removed from Play in 2014 for ad blocking [ag-removal]; Blokada split its app for the same reason [blokada-56] [blokada-gcrack]. Both are praised for one-tap allow from the log [ag-stats] [blokada-play]. personalDNSfilter's listing says it is not a real VPN [pdf-play]. NextDNS has no Android app; users paste a Private DNS host [nextdns-aa].

## 3. Lessons for Ghadd v1

Ranked by impact on users.

**1. Cover before people show. Flicker is the top complaint.**
- *Evidence:* HaramBlur users say the blur comes late, so they see the person first [hb-play]. Its extension blurs video 0.5–1.5 s late [hb-106] [hb-168]. Users ask to cover first and reveal after the check [hb-111] [hb-190]. Kahf Browser once left images unblurred when its model failed [kb-play].
- *Recommendation:* Keep Smart Strict as the default. Fail closed: if detection errors, times out or lags, keep the cover. Make "time to cover" a release gate on test phones. Tell Android 11–13 users plainly that they get Blur only.
- *Touches:* 0009, 0005, 0006.

**2. Write Play disclosures that pass. Keep the APK channel ready.**
- *Evidence:* Play needs a separate in-app disclosure, an explicit tap, and a video of the accept and refuse paths [play-a11y]. VPN apps must name the use in the listing and send a declaration and a short video; parental control is an allowed use [play-vpn]. HaramBlur blurs people system-wide and is on Play with 500K+ installs, using a plain local-processing disclosure [hb-play]. AdGuard Mini says its VPN does not hide identity [ag-localvpn]. Canopy's disability claim fits the policy poorly [canopy-ag]. Covenant Eyes and Accountable2You lost Play for 5–6 months and survived on APKs [ce-susp] [a2y-susp]. Android 17's opt-in Advanced Protection blocks accessibility for non-tool apps [mb-apm].
- *Recommendation:* One screen per permission, before the system prompt. Say what is read (screen images, window names), why (to cover people), where it goes (stays on the phone) and how to turn it off. Call the VPN local and DNS-only: it does not hide your IP or carry web traffic. Never claim a disability use. Make Data safety match the text. Detect Advanced Protection and explain.
- *Touches:* 0011, 0015, 0007, 0023; handover step 10.

**3. Give a fast way out of wrong covers.**
- *Evidence:* HaramBlur blurs long-haired men, anime and flowers [hb-play] [hb-65]; choosing both genders blurred almost everything [hb-72]. Full-screen blur hid captions [hb-play]. Kahf Browser blurred tyres [kb-play]. Covenant Eyes flagged album covers [ce-tp]. Kahf Guard blocks LinkedIn [kahf-play]. HaramBlur's extension has right-click reporting and per-site off [hb-208] [hb-162]; users asked for a whitelist [hb-22]. One-tap allow from a DNS log is praised [ag-stats] [blokada-play].
- *Recommendation:* Cover the person box only, never the whole screen. Put "Pause 5 min" and "Allow this app" on the shield notification. Add a "This was wrong" action that saves a local record. Add a blocked-domain log with one-tap allow.
- *Touches:* 0012, 0006. New decision needed: wrong-cover feedback and the DNS log.

**4. Battery: measure it, show it, survive OEM killers.**
- *Evidence:* Battery drain appears in HaramBlur, Kahf Guard and Muslim AI Browser reviews [hb-play] [kahf-play] [mab-play]. RethinkDNS puts DNS-only mode at 1–2% and blames its accessibility feature [rethink-2983]. Truple's cost tracks screenshot rate [truple-batt]. Xiaomi, TECNO, Huawei and others kill these services [kahf-play] [truple-oem] [ce-batt] (extract). Turning off the accessibility shortcut helps [a2y-a11y].
- *Recommendation:* Set a battery budget from prototype measurements. Show an in-app battery and frames screen. Lower the capture rate in battery saver. Add a per-brand "keep Ghadd running" onboarding step. When the system turns the shield off, notify without blame, as Covenant Eyes does [ce-a11y].
- *Touches:* 0005, 0009. New decision needed: battery budget and OEM step.

**5. Do not break the network.**
- *Evidence:* Canopy users report drops and broken banking and camera apps [canopy-tp]. Covenant Eyes reviews say its VPN breaks Wi-Fi [ce-cs]. RethinkDNS issues cover Android Auto, Wi-Fi calling and hotspot [rethink-2685] [rethink-1438] [rethink-1165]. Lockdown mode cuts the internet for a DNS-only VPN [pdf-faq] and broke Play updates for Blokada [blokada-lock]. AdGuard keeps a public exclusion list [ag-ci].
- *Recommendation:* Keep DNS-only and say so: no certificate, web traffic untouched. Recommend always-on VPN, but detect lockdown and warn. Ship a "never block" list for Android Auto, carrier Wi-Fi calling and captive portals. Add per-app VPN bypass.
- *Touches:* 0004, 0010. New decision needed: compatibility list and per-app bypass.

**6. Handle bypasses honestly.**
- *Evidence:* On Android 10+, Private DNS skips a local VPN's DNS [ag-compat]. RethinkDNS shows a dialog with a Settings button [rethink-str]; Blokada's popup misfires on Samsung [blokada-pdns]. Private DNS fails where port 853 is blocked; CleanBrowsing then offers a tunnel [kahf-play] [cb-mode]. Chrome's custom Secure DNS skips DNS filters [nextdns-chrome]; CleanBrowsing blocks DoH hosts and Firefox's canary domain [cb-bypass]. Only one VPN runs at a time [ag-compat]. Safe mode turns off downloaded apps [g-safemode]. Locks still lose: BlockerX in seconds [bx-tp]; Kahf to fast toggles and factory reset [kahf-play] [kahf-faq].
- *Recommendation:* Detect a set Private DNS host and show a one-tap fix. Answer NXDOMAIN for `use-application-dns.net`; our rules lack it today. When another VPN takes over, say so; the shield keeps running. List what the app cannot stop on one help page.
- *Touches:* 0004, 0010, 0013.

**7. Banking apps may refuse to run while the shield is on.**
- *Evidence:* Kahf Guard users report banking failures with accessibility on [kahf-play]. FAB in the UAE may block banking when it sees risky accessibility apps [fab]. Wise tells users to turn the other service off [wise].
- *Recommendation:* Add a help page and a guided "pause for banking" path. State in the disclosure that the shield never reads what you type.
- *Touches:* new decision needed.

**8. Accountability: users ask for it, and locks also fail.** Evidence only; 0013 stands.
- *For:* HaramBlur users ask for a 24-hour delay before turning off [hb-139] and a lock [hb-207]. Kahf users call its 60 s–6 h waits too short [kahf-play]. Kahf offers a partner; HaramBlur iOS emails a companion [kahf-play] [hb-ios]. Awwab uses a fingerprint and a 3-minute wait [awwab].
- *Against:* Locks get beaten [bx-tp] [kahf-faq]. Covenant Eyes swapped its uninstall code for reports [ce-uninst] (extract). Canopy's hard removal draws complaints [canopy-tp]. Play suspended two accountability apps under malware rules [ce-susp] [a2y-susp]. Paid locks draw backlash [hb-211].
- *Proposals within 0013:* Offer "Pause 15 min" beside "Turn off". Show a short reminder (Quran 24:30) on the off screen, as Kahf shows hadiths [kahf-play]. Keep a private "protected days" count. An opt-in delay would need a new decision amending 0013.
- *Touches:* 0013, no change.

**9. Stay open, free and honest in labels.**
- *Evidence:* HaramBlur closed new versions [hb-148], and users objected [hb-211]. HaramBlur's Data safety contradicts its disclosure [hb-ds]. Kahf's iOS label lists tracking identifiers, and a tracker finds ad SDKs in its app [kahf-ios] [kahf-ag]. Paywalls draw complaints for HaramBlur, Kahf and BlockerX [hb-play] [kahf-play] [bx-cs]. Free, donation-funded PordaAI rates 4.9★ [porda-cws].
- *Recommendation:* Lead the listing with "free, open source, no account, nothing leaves your phone". Keep Data safety at "no data collected"; explain the list download. Publish recall per subgroup.
- *Touches:* 0002, 0006, 0023.

**10. Ship Arabic and RTL in v1.**
- *Evidence:* HaramBlur iOS ships English and Arabic [hb-ios]; its Arabic UI had mirrored toggles [hb-218]. Kahf's iOS app has 12 languages with Arabic; users ask for Urdu [kahf-ios] [kahf-play]. Muslim AI Browser ships Bengali and Arabic [mab-play]. Canopy and Bark lack Arabic [canopy-ios] [bark-lang]. RethinkDNS, Blokada and personalDNSfilter ship it [rethink-res] [blokada-lang] [pdf-res].
- *Recommendation:* Ship English and Arabic with full RTL layouts and an Arabic store listing. Add RTL screenshot tests. Urdu and Bengali next; other demand is unconfirmed.
- *Touches:* new decision needed.

**11. Let users choose the cover style.**
- *Evidence:* Users asked to blur only part of the image [hb-20]. Kahf Browser offers styles from body-only to full body [kb-play]. GazeGuard by Islam AI offers neck-down cover and a "Not sure" choice [gg-cws]. PordaAI offers solid covers [porda-gh], and its browser users ask for them [mab-play].
- *Recommendation:* v1 offers blur or solid, with a strength slider. Consider "body only" after recall data.
- *Touches:* 0009, 0012. New decision needed.

**12. Stay system-wide. Never host social logins.**
- *Evidence:* HaramBlur's first Android builds made users log in to Facebook or X inside the app; reviewers called it a risk and left [hb-play].
- *Recommendation:* The shield stays the main product. The v2 browser stays a browser, with no social logins.
- *Touches:* 0018.

**13. Ask why before users leave.**
- *Evidence:* Uninstall reasons in lessons 1–12: flicker, wrong covers, battery, crashes, broken network and banking, paywalls, in-app logins and locks that will not let go.
- *Recommendation:* When a user turns a layer off, ask one optional question. Each answer offers a fix: allow an app, pause, lower the capture rate, banking help, report a wrong cover. Store answers on the phone only. Never block the switch.
- *Touches:* 0013, consistent. New decision needed.

## 4. Findings that touch accepted decisions

None contradicts a decision outright. These are tensions to watch:

- **0013:** Many users of competitors ask for delays and partners. Evidence also shows locks fail and raise Play risk.
- **0009:** On Android 11–13, Smart Strict falls back to Blur. That is HaramBlur's top complaint.
- **0006:** "No images leave the phone" limits learning from real wrong covers after the prototype. A user-started export needs a decision.
- **0004:** Kahf Guard, the largest Muslim DNS filter, uses hosted Private DNS, which avoids the one-VPN limit. It fails where port 853 is blocked. 0004 holds.
- **0008:** Kahf's recommended level forces no YouTube Restricted Mode. Our Moderate default is stricter. No change proposed.

[hb-play]: https://play.google.com/store/apps/details?id=com.haramblur
[hb-ds]: https://play.google.com/store/apps/datasafety?id=com.haramblur
[hb-ios]: https://apps.apple.com/us/app/haramblur/id6741595731
[hb-sponsor]: https://haramblur.com/sponsor/
[hb-gh]: https://github.com/alganzory/HaramBlur
[hb-cws]: https://chromewebstore.google.com/detail/haramblur-blur-haram-nsfw/pbcoegikffnadpahojjhgdladmmddeji
[hb-7]: https://github.com/alganzory/HaramBlur/issues/7
[hb-20]: https://github.com/alganzory/HaramBlur/issues/20
[hb-22]: https://github.com/alganzory/HaramBlur/issues/22
[hb-65]: https://github.com/alganzory/HaramBlur/issues/65
[hb-72]: https://github.com/alganzory/HaramBlur/issues/72
[hb-106]: https://github.com/alganzory/HaramBlur/issues/106
[hb-111]: https://github.com/alganzory/HaramBlur/issues/111
[hb-139]: https://github.com/alganzory/HaramBlur/issues/139
[hb-148]: https://github.com/alganzory/HaramBlur/issues/148
[hb-162]: https://github.com/alganzory/HaramBlur/issues/162
[hb-168]: https://github.com/alganzory/HaramBlur/issues/168
[hb-190]: https://github.com/alganzory/HaramBlur/issues/190
[hb-207]: https://github.com/alganzory/HaramBlur/issues/207
[hb-208]: https://github.com/alganzory/HaramBlur/issues/208
[hb-211]: https://github.com/alganzory/HaramBlur/issues/211
[hb-218]: https://github.com/alganzory/HaramBlur/issues/218
[kahf-play]: https://play.google.com/store/apps/details?id=com.kahf.dns
[kahf-setup]: https://kahfguard.com/setup-guide/safe-internet-android/
[kahf-faq]: https://kahfguard.com/faq/
[kahf-ios]: https://apps.apple.com/us/app/-/id6479974796
[kahf-ag]: https://appgoblin.info/apps/com.kahf.dns
[kb-play]: https://play.google.com/store/apps/details?id=io.kahf.browser
[porda-gh]: https://github.com/hijam-git/Porda-AI
[porda-cws]: https://chromewebstore.google.com/detail/pordaai-blur-haram-object/ofhlminijomemliahkjjbgcbfoimjiaj
[mab-play]: https://play.google.com/store/apps/details?id=com.muslimbrowser.app
[tahir-play]: https://play.google.com/store/apps/details?id=com.ihyatech.tahir
[tahir-ios]: https://apps.apple.com/us/app/tahir-browser/id6745337808
[hsg-play]: https://play.google.com/store/apps/details?id=com.halalscreenguard.app
[noor-cws]: https://chromewebstore.google.com/detail/noor-ul-basar-%E2%80%94-islamic-c/bcdadlbmhcohpjicjppljelpanelpced
[sh-cws]: https://chromewebstore.google.com/detail/ejlmlhinbaimifaiahlehebdgcapocek
[gg-cws]: https://chromewebstore.google.com/detail/gazeguard-by-islam-ai/iijieombclkboomfcellnnbogejlacib
[ghadd-search]: https://play.google.com/store/search?q=ghadd&c=apps
[awwab]: https://play.google.com/store/apps/details?id=com.ahmednmourad.awwab
[canopy]: https://canopy.us/
[canopy-ag]: https://appgoblin.info/apps/com.canopy.vpn.filter
[canopy-adults]: https://canopy.us/adults/
[canopy-ios]: https://apps.apple.com/us/app/id1492266682
[canopy-samsung]: https://support.canopy.us/portal/en/kb/articles/installation-samsung-devices
[canopy-tp]: https://www.trustpilot.com/review/canopy.us
[ce]: https://www.covenanteyes.com/victory
[ce-privacy]: https://covenanteyes.com/blog/how-covenant-eyes-protects-privacy
[ce-susp]: https://www.covenanteyes.com/blog/hey-google-its-time-to-reinstate-covenant-eyes-in-the-play-store/
[ce-uninst]: https://support.covenanteyes.com/hc/en-us/articles/12866167240731
[ce-a11y]: https://support.covenanteyes.com/hc/en-us/articles/29372034294939
[ce-batt]: https://support.covenanteyes.com/hc/en-us/articles/13287066552987
[ce-cs]: https://chrome-stats.com/d/com.covenanteyes.androidservice
[ce-tp]: https://www.trustpilot.com/review/covenanteyes.com
[bx]: https://www.blockerx.net/
[bx-ag]: https://appgoblin.info/apps/io.funswitch.blocker
[bx-ios]: https://apps.apple.com/us/app/id1522854086
[bx-cs]: https://chrome-stats.com/d/io.funswitch.blocker
[bx-tp]: https://www.trustpilot.com/review/blockerx.net
[truple]: https://truple.io/
[truple-batt]: https://support.truple.io/articles/android/battery-life-impact
[truple-oem]: https://support.truple.io/articles/android/android-battery-optimization-issues
[truple-cs]: https://chrome-stats.com/d/com.camhart.netcountable
[a2y-price]: https://accountable2you.com/pricing/
[a2y-install]: https://support.accountable2you.com/article/750-install-accountable2you-for-android
[a2y-uninst]: https://support.accountable2you.com/article/761-uninstall-accountable2you-for-android
[a2y-a11y]: https://support.accountable2you.com/article/754-android-accessibility-keeps-turning-off-accountable2you
[a2y-susp]: https://accountable2you.com/?p=14678
[a2y-cs]: https://chrome-stats.com/d/com.accountable2you.ap1.googleplay
[bark]: https://bark.us/android
[bark-lang]: https://support.bark.us/en/articles/13461020-international-availability
[safedns]: https://docs.safedns.com/books/installation-guides/page/safedns-app-for-android-setup
[safedns-play]: https://play.google.com/store/apps/details?id=com.safedns.agent
[cb-mode]: https://cleanbrowsing.org/support/mobile/android-filtering-mode
[cb-bypass]: https://cleanbrowsing.org/learn/how-to-prevent-filter-bypass
[nextdns-aa]: https://www.androidauthority.com/nextdns-android-3652644/
[nextdns-chrome]: https://help.nextdns.io/t/m1ypmlc/partner-control-browser-custom-dns-bypass-private-dns-only-next-dns
[ag-gh]: https://github.com/AdguardTeam/AdguardForAndroid
[ag-removal]: https://adguard.com/en/blog/adguard-google-play-removal.html
[ag-mini]: https://play.google.com/store/apps/details?id=com.adguard.android.contentblocker
[ag-localvpn]: https://adguard.com/en/support/adguard-mini-android/about/about_the_settings/what_is_local_vpn.html
[ag-compat]: https://adguard.com/kb/adguard-for-android/solving-problems/compatibility-issues/
[ag-stats]: https://adguard.com/kb/adguard-for-android/features/statistics/
[ag-ci]: https://github.com/AdguardTeam/CompatibilityIssues
[rethink-gh]: https://github.com/celzero/rethink-app
[rethink-str]: https://github.com/celzero/rethink-app/blob/main/app/src/main/res/values/strings.xml
[rethink-res]: https://github.com/celzero/rethink-app/tree/main/app/src/main/res
[rethink-2983]: https://github.com/celzero/rethink-app/issues/2983
[rethink-2685]: https://github.com/celzero/rethink-app/issues/2685
[rethink-1438]: https://github.com/celzero/rethink-app/issues/1438
[rethink-1165]: https://github.com/celzero/rethink-app/issues/1165
[blokada-56]: https://community.blokada.org/t/blokada-5-vs-blokada-6/25411/1
[blokada-gcrack]: https://community.blokada.org/t/google-cracks-down-on-vpn-based-adblockers/26110
[blokada-play]: https://play.google.com/store/apps/details?id=org.blokada.sex
[blokada-pdns]: https://community.blokada.org/t/ooops-your-private-dns-setting-is-set-issue/26777
[blokada-lock]: https://community.blokada.org/t/must-turn-block-connections-without-vpn-off-to-update-google-play-apps/39080
[blokada-lang]: https://github.com/blokadaorg/translate/blob/master/langs.js
[pdf-fdroid]: https://f-droid.org/packages/dnsfilter.android/
[pdf-play]: https://play.google.com/store/apps/details?id=dnsfilter.android
[pdf-faq]: https://www.zenz-solutions.de/faq/
[pdf-svc]: https://github.com/IngoZenz/personaldnsfilter/blob/master/app/src/main/java/dnsfilter/android/DNSFilterService.java
[pdf-res]: https://github.com/IngoZenz/personaldnsfilter/tree/master/app/src/main/res
[play-a11y]: https://support.google.com/googleplay/android-developer/answer/10964491
[play-vpn]: https://support.google.com/googleplay/android-developer/answer/12564964
[mb-apm]: https://www.malwarebytes.com/blog/mobile/2026/03/google-cracks-down-on-android-apps-abusing-accessibility
[fab]: https://www.bankfab.com/en-ae/personal/help-and-support/fraud-and-security/android-unsafe-apps
[wise]: https://wise.com/help/articles/2VY1UipwbdHKjqRdXzq2t6/the-wise-app-does-not-work-due-to-an-accessibility-setting-what-can-i-do
[g-safemode]: https://support.google.com/android/answer/7665064
[canopy-review]: https://allaboutcookies.org/canopy-parental-control-app-review
[truple-faq]: https://truple.io/faq
