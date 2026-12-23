# Decision records

Every business, technical or policy decision gets a record here. Rules are in `AGENTS.md` section 2. Copy `0000-template.md` and use the next free number.

| # | Decision | Type | Status |
| --- | --- | --- | --- |
| [0001](0001-name-ghadd-gaze-guard.md) | Name: Ghadd: Gaze Guard | Business | Accepted |
| [0002](0002-license-agpl.md) | License: AGPL-3.0, free, no paid tier | Business | Accepted |
| [0003](0003-platforms-android-first.md) | Platforms: Android first, iOS later | Business | Accepted |
| [0004](0004-dns-only-vpn.md) | Android domain filter: in-house DNS-only VPN | Technical | Accepted |
| [0005](0005-shield-capture-accessibility.md) | Shield capture: Accessibility Service screenshots | Technical | Accepted |
| [0006](0006-detection-whole-person.md) | Detection: whole-person detector with a gender label | Technical | Accepted (amended by 0043, 0046) |
| [0007](0007-builds-play-and-apk.md) | Builds: `play` never ships ad-network lists | Policy | Accepted (confirmed 2026-12-17: no ad blocking on Play, opt-in included) |
| [0008](0008-youtube-restricted-moderate.md) | YouTube Restricted Mode default: Moderate | Business | Accepted |
| [0009](0009-shield-modes.md) | Shield modes: Blur, Smart Strict (default), Strict everywhere (beta) | Business | Accepted (amended: DNS ad hints check sooner, no cover; Sponsored posts covered at their own frame, 0049; by 0061: How covers look, Solid or Blurred) |
| [0010](0010-default-lists.md) | Default blocklists per build | Business | Accepted |
| [0011](0011-cover-first-ads-on-play.md) | Cover-first for ads on Play too | Policy | Amended 2026-12-16: a flagged ad stays covered until it ends; settles 2 s first; corner peek and X search; the Close ad button was removed. Amended 2026-12-17: ads-only mode ships on Play; fallback switch `AD_COVER_ALLOWED` built. Amended by 0059: the ads-only mode is gone |
| [0012](0012-gender-setting.md) | Gender setting: women, men or both | Business | Accepted (amended by 0045) |
| [0013](0013-no-pin-on-by-default.md) | No PIN or lock; on by default | Business | Accepted |
| [0014](0014-close-button-reveal.md) | Close button on covered ads | Technical | Amended 2026-12-16: same changes; Ghadd performs no accessibility actions; by 0059: a late event of a gone window does not end a covered ad |
| [0015](0015-release-plan.md) | Release plan: Prototype, v1, v2 | Business | Accepted |
| [0016](0016-ios-no-org-account.md) | iOS: no Apple organization account for now | Business | Accepted |
| [0017](0017-min-sdk-30.md) | `minSdk = 30` (Android 11) | Technical | Accepted |
| [0018](0018-filtered-browser.md) | Filtered browser (v2) | Technical | Accepted |
| [0019](0019-android-toolchain-baseline.md) | Android toolchain baseline | Technical | Accepted |
| [0020](0020-blocklist-compiler-go.md) | Blocklist compiler in Go | Technical | Accepted |
| [0021](0021-shield-policy-and-ad-rules.md) | Shield policy thresholds and ad rules format | Technical | Accepted (reveal rule amended by 0042; Sponsored trigger covers the post, 0049; by 0059: with Hide people while scrolling off, Reels are checked while the player shows) |
| [0022](0022-dns-filter-answers.md) | DNS filter answers and bypass protection | Technical | Accepted (amended by 0028) |
| [0023](0023-blocklist-updates.md) | Blocklist updates from a rolling GitHub release | Technical | Accepted (refined by 0034) |
| [0024](0024-litert-runtime.md) | On-device model runtime: LiteRT | Technical | Accepted (amended by 0057: GPU-only compile; compile cache dropped 2026-12-20) |
| [0025](0025-detection-models.md) | Detection models: YOLO11n and TinyCLIP with a gender head | Technical | Accepted (gender classifier amended by 0043; by 0056: release assets; by 0057: float16 copy for the graphics chip, downloaded on Wi-Fi) |
| [0026](0026-app-onboarding-and-settings.md) | App onboarding, disclosures and settings | Business | Accepted (amended by 0040; first run, Home, Settings replaced by 0045; amended 2026-12-18: real app icons, letter fallback) |
| [0027](0027-observe-only-ad-hints.md) | Observe-only ad hints for the Play build | Policy | Accepted |
| [0028](0028-vpn-routing-and-doh-upstream.md) | VPN routing and DoH upstream | Technical | Amended 2026-12-16: pause rule superseded by 0031; refusals, DoH race, serve stale. The user's own server: 0048 |
| [0029](0029-shield-runtime.md) | Shield runtime: capture, rendering, models, battery | Technical | Amended by 0036, 0039 (also 2026-12-21: covers clipped to their picture), 0040, 0046, 0057, 0061; shroud labels, corner X search; no "Close ad" window (see 0014) |
| [0030](0030-apk-abi-splits.md) | APK ABI splits; Play uses App Bundles | Technical | Accepted |
| [0031](0031-pause-behaviour.md) | Pausing the filter and the shield | Technical | Accepted (amended by 0044, 0045, 0058) |
| [0032](0032-never-block-and-app-bypass.md) | Never-block list and per-app VPN bypass | Technical | Accepted |
| [0033](0033-dns-activity-log.md) | In-memory DNS activity log with one-tap allow | Technical | Accepted (amended 2026-12-18: recording can be switched off) |
| [0034](0034-ota-rules-and-selective-downloads.md) | Over-the-air ad rules and selective list downloads | Technical | Accepted (amended by 0044) |
| [0035](0035-shield-performance-budgets.md) | Shield performance budgets | Technical | Accepted |
| [0036](0036-shield-feedback-and-reliability.md) | Shield feedback and reliability | Technical | Amended 2026-12-16: shown ads and DNS hints; the shield never stops without a word |
| [0037](0037-release-channels-and-signing.md) | Release channels and signing | Policy | Accepted (amended by 0040) |
| [0038](0038-filter-restore-after-kill.md) | Restore the filter after a process kill | Technical | Accepted (amended by 0041) |
| [0039](0039-overlay-motion-and-mapping.md) | Overlay motion, coordinate mapping and backend choice | Technical | Amended 2026-12-16: system UI, system bars, covers follow scrolling in every app; by 0061: blurred covers move their blur; 2026-12-21: a person's cover stays inside their photo or video, then split covers, giant weak boxes, trailing edge |
| [0040](0040-security-review-fixes.md) | Security review fixes | Technical | Accepted |
| [0041](0041-review-fixes-vpn-dns-shield.md) | Correctness review fixes: VPN, DNS, shield | Technical | Amended 2026-12-16: shield front app on connect (see 0036) |
| [0042](0042-reveal-needs-agreeing-votes.md) | Reveal only on agreeing votes; sticky hide | Technical | Amended by 0044: sticky-hide threshold is the user's sensitivity; by 0053 (proposed): agreeing heads on a first capture; by 0055: light mode checks only the 2 biggest people |
| [0043](0043-face-path.md) | Face path; one TinyCLIP 39M encoder for face and body | Technical | Accepted (numbers from the shipping models run; amended 2026-12-18: face first, stop early; by 0055: light mode runs the face path alone) |
| [0044](0044-phone-review-logic-fixes.md) | Phone review fixes: app blocks at once, home screen, sensitivity, developer view | Technical | Amended 2026-12-16: default 0.60; share sheets count as system UI. Amended by 0055: the rest in light mode |
| [0045](0045-ux-redesign.md) | UX redesign: first run, Home with per-feature pause, settings by feature | Business | Amended 2026-12-16: slider direction and default 0.60; about credits from `models.json`; Home loading state; 2026-12-17: Appearance setting; 2026-12-18: real app icons, letter fallback |
| [0046](0046-debug-reports.md) | Opt-in debug reports with screenshots | Policy | Amended 2026-12-16: skip lines in logcat; by 0055: light mode fields; by 0057: gender model and download fields; by 0059: `hidePeople` means Hide people while scrolling, a `specialCase` field per capture; by 0061: cover look fields; 2026-12-21: how each cover was clipped, split, trimmed; skipped boxes |
| [0047](0047-shield-advanced-settings.md) | Advanced shield settings: the user chooses the shield's parts | Business | Accepted (amended 2026-12-22: the X hole and the corner peek are always on; amended by 0059: Hide people becomes Hide people while scrolling; the ads-only mode is gone. Amended 2026-12-17: ads-only mode on Play; ad rows hidden with `AD_COVER_ALLOWED` off. Amended 2026-12-18: ads-only mode covers Sponsored posts; by 0053 (proposed): Safety check first row; by 0055: Light mode and Cover the rest rows; by 0058: Floating pause button switch; by 0061: How covers look sits with the mode) |
| [0048](0048-user-dns-server.md) | The user's own DNS-over-HTTPS server for the site filter | Policy | Accepted (amended 2026-12-22: https:// is added; Check and save dims) |
| [0049](0049-sponsored-post-frame-cover.md) | Sponsored posts: cover the post, not the window | Technical | Accepted (amended: Instagram rows, each post checked once, no sticky covers; ads-only mode covers posts with no check; by 0059: with the switch off, people are checked inside the post only) |
| [0050](0050-arabic-voice.md) | Arabic voice, terms, digits and plurals | Business | Accepted (native review 2026-12-17; amended 2026-12-23: clearer wording, new names) |
| [0051](0051-privacy-policy-on-github-pages.md) | Privacy policy on GitHub Pages, data safety declares DNS lookups | Policy | Accepted |
| [0052](0052-settings-guide-sheet.md) | A short guide before Android settings open, per phone maker and Android version | Business | Accepted |
| [0053](0053-agreeing-heads-early-reveal.md) | New people: agreeing heads show them at once; Safety check first | Technical | Accepted (amended 2026-12-22: Safety check first is off by default in Cover risky moments first; not-sure people stay covered at risky moments; the row moved to How the shield hides) |
| [0054](0054-reset-settings-per-feature.md) | Reset settings for the screen shield and the site filter, each on its own | Business | Accepted (amended by 0055: Light mode and Cover the rest reset too; by 0058: the floating pause button too; by 0061: the cover look too) |
| [0055](0055-light-mode-for-slow-phones.md) | Light mode for slow phones: faces only, the 2 biggest people; Cover the rest | Technical | Accepted 2026-12-19 (not shipped yet; amended 2026-12-22: no milliseconds, download state in the row; amended by 0057; by 0059: its rows apply with Hide people while scrolling off) |
| [0056](0056-gpu-gender-encoder.md) | A second gender encoder for phone GPUs, with calibrated heads | Technical | Accepted 2026-12-20 (not shipped yet; amended: the app downloads the asset) |
| [0057](0057-gpu-gender-model-on-slow-phones.md) | Slow phones run the gender model on the graphics chip, only when it is faster | Technical | Accepted 2026-12-20 (not shipped yet; not measured on a phone; amended 2026-12-20: Wi-Fi download on slow phones, no compile cache) |
| [0058](0058-floating-pause-button.md) | Floating pause button for the screen shield: tap to pause 15 minutes, drag to the X to hide | Business | Accepted 2026-12-20 (not shipped yet) |
| [0059](0059-hide-people-while-scrolling.md) | Hide people while scrolling: off stops checks while scrolling; full-screen ads, Reels and Sponsored posts are still checked | Business | Accepted 2026-12-20 (not shipped yet; by 0050: new Arabic name) |
| [0060](0060-old-phone-ad-peek.md) | Android 11 to 13 cover full-screen ads, then peek at them with one short screenshot | Technical | Accepted 2026-12-20 (not shipped yet; measured on an emulator only) |
| [0061](0061-frosted-covers.md) | Blurred covers from the shield's own screenshots, with a strength slider and a preview | Technical | Accepted 2026-12-21 (reworked the same day: cross-window blur dropped, off on Samsung; not shipped yet; emulator only) |
| [0062](0062-babies-are-shown.md) | Babies (0 to 2 years) are shown; everybody older is treated as an adult | Business | Accepted 2026-12-23 (not shipped yet; measured on test pictures only) |
