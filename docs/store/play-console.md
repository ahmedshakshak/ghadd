# Play Console answers: Ghadd: Gaze Guard (`play` flavor)

Everything to fill in when you submit the `play` build. Decision: `docs/decisions/0037-release-channels-and-signing.md`.

Companion files:

- `docs/store/play-disclosures.md`: the in-app disclosure text (English and Arabic) and the first draft of the declarations. This file is the working version for submission. If the two disagree, fix both.
- `docs/store/privacy-policy.md`: the policy to host and link in the listing.
- `docs/store/release-checklist.md`: the order of the steps.

Facts used here come from the code and decisions on 2026-12-17 (0007, 0011, 0013, 0023, 0026, 0027, 0028, 0029, 0031, 0045, 0047). Re-check them against the code before you submit.

Contents:

1. App identity and set-up forms
2. VpnService declaration
3. Accessibility API declaration and video script
4. Foreground service declarations
5. Data safety form
6. Content rating, target audience, ads
7. Store listing, English and Arabic
8. Review risk notes (decision 0011) and fallback plan

## 1. App identity and set-up forms

| Form | Answer | Reason |
| --- | --- | --- |
| Package name | `com.ghadd.app` | `applicationId` in `android/app/build.gradle.kts` |
| App or game | App | |
| Free or paid | Free | Decision 0002: no paid tier. This cannot be changed later. |
| App category | Tools | Not Health, not Lifestyle: it is a device tool |
| Contact email | ghadd.support@gmail.com | Required and shown on the listing |
| Privacy policy URL | The hosted `privacy-policy.md` (see the release checklist) | Required: the app uses the VPN and Accessibility APIs |
| App access | All functionality is available without login or special access | No account exists |
| Ads | No, the app contains no ads | Decision 0002 and 0007 |
| Government app | No | |
| Financial features | None | |
| Health features | None | |
| News app | No | |
| COVID-19 app | No | |
| Advertising ID | Not used | The app has no ad or analytics SDK. Declare "No". |
| `QUERY_ALL_PACKAGES` | Not used | The app uses a launcher `<queries>` entry (decision 0026). No declaration needed. |
| Upload format | Android App Bundle (AAB) from `bundlePlayRelease` | Decision 0030 |
| Target API | 36 | `targetSdk` in the app module. Check Play's current minimum before you submit. |

## 2. VpnService declaration

**Filled in on 2026-12-21 (the console marked it overdue).** The form asked five things. Answers given:

- Core purpose (is a VPN the core functionality): **No**. Permitted use: **Device security (including anti-virus, firewall)**.
  - The first answer was Yes. Google rejected 1.0.2 on 2026-12-21 under "Play Console Requirements": VPN apps need an organization account, and this account is personal. Ghadd's VPN is an on-device DNS filter, not a VPN service, so No with the firewall use is the accurate answer.
- General VPN service: No.
- Video instructions and prominent disclosure video: the demo video `https://www.youtube.com/watch?v=eR9rb0pS0tc`.
- Data collection: Yes, "Web browsing history" only (the DNS lookups, as in section 5).
- Monetization (redirects or manipulates traffic): No.

The text below is background for review notes. The form has no free-text field.


Play Console path: Policy and programs, App content, VpnService.

**Core functionality (paste):**

> Ghadd: Gaze Guard is a self-managed content filter that people install on their own phone to guard their gaze. The adult who installs it sets it up and controls it. No one else controls it. The app uses VpnService to receive DNS lookups only. It blocks website names found in block lists stored on the phone (adult, gambling, dating, malware and filter-bypass sites), and rewrites search engines to their safe-search addresses. The rest of the device traffic does not enter the tunnel.

**Which VpnService use applies:** a self-managed content filter, in the parental-control and device-security (firewall) family of allowed uses.

- The VpnService policy (https://support.google.com/googleplay/android-developer/answer/12564964) allows parental control and device security, for example a firewall. Ghadd filters DNS lookups on the device as those apps do.
- Ghadd is not a parental-control lock. It has no PIN, and no other person controls it. The listing says so (section 7). The declaration names the same kind of filter, set up by the user for themselves.
- It is not a tunnel to a remote server, so the "VPN app" definition that needs a VPN server does not apply. The declaration says so plainly: the app has no server, and the VPN does not hide the user's IP address.

**What traffic enters the tunnel:**

- Only DNS lookups. The tunnel routes the virtual DNS addresses and the addresses of the known DNS-over-HTTPS resolvers (decision 0028). Nothing else is routed.
- The app does not read, store or change web pages, messages, passwords or any other payload.

**What leaves the device:**

- Allowed DNS lookups go, encrypted (DNS over HTTPS), to Cloudflare (`cloudflare-dns.com`). They also go to Quad9 (`dns10.quad9.net`, without its threat filter) when Cloudflare is slow or down. Both resolvers see the queried names and the device IP address, as the network's own resolver did before.
- The user can choose their own DNS-over-HTTPS server in Settings instead (decision 0048). Allowed lookups then go, encrypted, to that server. Cloudflare and Quad9 then get only that server's name and the lookups it does not answer. The app offers no list of servers. Plain DNS is not offered.
- Blocked names are answered on the device and never leave it.
- No client subnet (ECS) is sent.
- Block-list downloads come from GitHub Releases. GitHub sees the device IP address and the app's User-Agent. No identifier or setting is sent (decision 0023).
- On slow phones the shield also downloads one model file (about 78 MB) from the same GitHub Releases, on Wi-Fi only. It sends nothing either (decision 0057, amended 2026-12-20).
- Nothing else leaves the device. The app has no server, no account and no analytics.

**Declarations to tick:**

| Question | Answer |
| --- | --- |
| Does the app use `VpnService`? | Yes |
| Is VPN the core functionality? | No: permitted use is device security (firewall), see above |
| Does the app encrypt traffic to a remote server? | No remote tunnel. Allowed DNS lookups use DNS over HTTPS to a public resolver. |
| Does the app collect or share personal data through the VPN? | See section 5. Describe the DNS lookups truthfully. |
| Does the app change ads, insert ads, or block ads in other apps? | No. The VPN does not touch ads. The `play` build ships no ad-network lists (decision 0007). It has one small "observe" list (about 50 ad-SDK domains) that never blocks: it only warns the shield (decision 0027). The screen shield's ad cover is not a VPN feature. Section 3 declares it, and section 8 explains it. |
| Does the app route traffic to hide the user's identity or location? | No. Say it in the listing: it does not hide your IP address. |

**In-app disclosure:** the VPN disclosure screen with **Agree** and **Not now**, before the system prompt (decision 0026). Text: `docs/store/play-disclosures.md`, section 1.

**Review notes to add in "App access" or the notes box:**

> Ghadd is a local DNS content filter. On the first screen, choose whom to hide and tap Continue. On "Block harmful sites", tap "Agree and turn on". Android asks for notifications, then shows its VPN consent dialog once. Open a blocked name (for example a name on the adult list) in a browser to see it blocked. Home has a Pause button next to "Site filter"; the VPN can also be switched off in Android settings.

## 3. Accessibility API declaration

Play Console path: Policy and programs, App content, Accessibility API (or the declaration form linked from the policy status page).

**Is the app designed to help people with disabilities (an accessibility tool)?** No.

- The service never sets `android:isAccessibilityTool`. The manifest config says so in a comment. Check the merged manifest before every release.
- Do not describe any disability use anywhere in the listing or the video.

**Note (2026-12-21):** the current Accessibility form has no free-text field. It asks for purposes (App functionality), personal data and a video link only. Keep the text below for review notes.

**Core functionality that needs the API (paste):**

> Ghadd: Gaze Guard helps Muslims lower their gaze. The screen shield uses the Accessibility Service to take screenshots of the screen (`AccessibilityService.takeScreenshot` and `takeScreenshotOfWindow`), find people in them with a model that runs on the device, and draw an overlay (`TYPE_ACCESSIBILITY_OVERLAY`) that blurs or covers those people. It reads the class names and labels of on-screen elements (for example Close, Skip, Sponsored) to decide when to check sooner, to cover a Sponsored post in a feed while it checks that post for people, and to leave a gap over a Close button so the user can close an ad. It covers a full-screen ad while it checks the ad for people, and keeps it covered if a person in it needs hiding. The user can also turn off the checks during normal scrolling; the shield then still checks full-screen ads, Sponsored posts and the start of Reels and Shorts for people. While an ad is covered, the screenshot is also searched for the ad's close button (X), so the cover can leave a gap over it. It also draws a small floating button, in the same kind of overlay. The user taps it to pause the shield for 15 minutes, or to turn the shield back on. The button acts on Ghadd only, and Settings can switch it off. The service performs no actions: it never taps, scrolls, types or sends Back or Home. Only if the user switches on "Help improve detection" in Settings, the app keeps the last minute of scaled-down screenshots, the screen text (password fields left out) and detection notes in its private storage, so the user can report a detection mistake. A report leaves the device only when the user shares it through Android's share sheet.

**Why the API is needed:** no other Android API shows the content of other apps' screens without asking for screen-recording consent in every session. The overlay must sit above other apps.

**Which permissions and flags the service uses (from `accessibility_service_config.xml`):**

| Item | Value | Why |
| --- | --- | --- |
| Event types | window state changed, window content changed, view scrolled | Know when the screen changed, so a new screenshot is needed |
| `canTakeScreenshot` | true | The shield needs screenshots |
| `canRetrieveWindowContent` | true | Read labels and class names of Close, Skip, Sponsored |
| Flags | retrieve interactive windows, report view ids, include not-important views | Find the Close button and the foreground window |
| `isAccessibilityTool` | not declared | Not an accessibility tool |

**Data the service reads:**

- Screenshots, up to three per second: after the screen changes, and once a second for up to a minute while Ghadd looks for the close button of a covered ad (decision 0014). Each is checked in memory and discarded. While "Help improve detection" is on, a scaled-down copy is kept for about a minute (decision 0046).
- While a full-screen ad is covered, each screenshot is also searched at its four corners for the ad's close button (X) (decision 0014). The user can switch this search off ("Hole over the ad's X").
- Android 11 to 13 have only screenshots of the whole display, which show Ghadd's own cover. There the shield lifts its cover for about a twentieth of a second, takes one screenshot of the ad, and covers it again. It does this at most twice per ad (decision 0060). The ad may flash for that moment.
- Class names, view ids and short labels of on-screen elements, to find Close, Skip and Sponsored. For a Sponsored post it also reads the bounds of the post and its list, so it covers only that post, not the screen (decision 0049).
- While "Help improve detection" is on only: the text of the window in front, at most once a second, for the same rolling minute. Password fields are never read.
- The foreground app's package name, to apply the user's list of apps the shield ignores.

**Parts the user can switch off (decisions 0047, 0059):**

- In Settings → Screen shield → Advanced the user can switch parts of the shield off. The parts: hiding people while scrolling, covering full-screen ads, covering a Sponsored post first (only the post, not the screen, decision 0049), and covering first at the start of Reels and Shorts. All are on by default. The hole over an ad's X and the corner peek are always on.
- "Hide people while scrolling" off stops the checks during normal scrolling: no screenshots and no detection model there.
- The shield still checks people in three special cases, while their rows are on: a full-screen ad, a Reels or Shorts player, and a Sponsored post (only inside that post).
- Inside a special case the shield works exactly as with the switch on. A full-screen ad is covered, checked for people, and shown after a short check of about 2 seconds when nobody needs hiding.
- The user cannot switch person hiding off completely. If no special case would be left, the app refuses and offers to pause the shield instead.
- Reels, Shorts and Sponsored posts need Android 14 or later. On Android 11 to 13 only full-screen ads are a special case (decision 0060). There "Hide people while scrolling" can go off only while "Cover full-screen ads" is on.
- A full-screen ad is a window whose class name is on the ad rules list (`ad_rules.json`), for example AdMob's `AdActivity`.
- The user still has every way out of a covered ad: the gap over the ad's close button, the corners that open after 5 seconds, the edges that open after the user's delay, and Android's own Back.
- The shield does not block, skip, mute, close or change the ad. The ad runs under the cover. The shield performs no accessibility actions.
- Section 8 explains the review risk of covering ads, and what to tell the reviewer.

**What the service does not do:**

- It never taps, scrolls, types or performs any action, and it never acts on its own. It does not send Back or Home. Touches pass through the covers to the app below. Only Ghadd's own small pause button takes the touches on itself (decision 0058). The user closes ads with the ad's own close button (through the cut-out or a corner peek) or with Android's own Back.
- It does not record or store what the user types. It never reads password fields.
- It never sends screenshots or screen text by itself. It keeps them only while the user has "Help improve detection" on: the last minute, and the reports the user saves (at most 20, each deleted after 24 hours). Switching it off deletes them. A report leaves the device only when the user shares it.
- It does not change settings, install apps or grant permissions.

**User control:** the user turns the service on in Android settings and off there. Home has a Pause button next to "Screen shield" (15 minutes, 1 hour, a custom time, or until turned back on); its pause sheet links to the accessibility settings (decisions 0031, 0045). A floating pause button, on by default, pauses the shield for 15 minutes with one tap and turns it back on with the next. The user can drag it to an X to hide it, or switch it off in Settings → Screen shield (decision 0058).

**In-app disclosure:** the Accessibility disclosure screen with **Agree** and **Not now**, before the system step. Text: `docs/store/play-disclosures.md`, section 2.

### Video script (60 to 90 seconds)

Record on a phone with Android 14 or later. Use screen recording with no voice. Add on-screen captions in English. Upload to YouTube as unlisted (not private) and paste the link. Use a clean test account. Show no real person: use a stock photo of a person on a plain web page, or a plain cartoon figure. Do not show your own contacts.

| Time | Shot | Caption |
| --- | --- | --- |
| 0:00 to 0:05 | Home screen. Open Ghadd. Title card. | "Ghadd: Gaze Guard. Screen shield demo." |
| 0:05 to 0:15 | The welcome screen (choose whom to hide), "Not now" on the site filter screen, then the "Hide people on your screen" disclosure. Scroll the whole text. Pause on the text for three seconds. | "Prominent disclosure, shown before any permission." |
| 0:15 to 0:20 | Tap **Not now**. Show Done ("Screen shield: Not set up"), then Home with the shield row "Not set up". Tap **Turn on**: the disclosure comes again. | "The user can refuse. The app works without the shield." |
| 0:20 to 0:25 | Tap **Agree and open settings**. | "The user agrees." |
| 0:25 to 0:40 | Android Settings, Accessibility, Ghadd. Show the service description. Switch it on. Accept the system dialog. Ghadd comes back by itself. | "The user switches the service on in Android settings." |
| 0:40 to 0:55 | Open a browser on a page with a stock photo of a person. The person is covered or blurred. | "The shield finds a person and covers them, on the phone." |
| 0:55 to 1:05 | Scroll the page. Tap a link under the overlay: the tap reaches the page. | "Touches pass through. The shield never taps for the user." |
| 1:05 to 1:15 | "Cover risky moments first" (Smart Strict): show a full-screen test ad (use a test ad page). It is covered, then checked, then revealed because it has no person. Then an ad with a person to hide: it stays covered until it ends, with the Close button gap. Show the user closing it with the ad's own close button, through the gap or a corner peek. | "Cover, check, reveal if safe. The user closes ads themselves." |
| 1:15 to 1:25 | Back in Ghadd: tap **Pause** next to "Screen shield", then "For 15 minutes". The overlay disappears. Open Settings, Accessibility, Ghadd, switch it off. | "The user can pause or switch it off at any time." |
| 1:25 to 1:30 | End card: "No screenshot or screen text leaves the phone, unless the user shares a report." | |

If the video must be shorter, drop the pause shot and keep the shots from 0:05 to 1:15.

The floating pause button (decision 0058) is on by default, so a new recording shows it over other apps. The video approved on 2026-12-18 does not show it. In a new take, either tap it in the 1:15 shot ("One tap pauses the shield"), or switch it off in Settings first.

The video shows the default settings. With "Hide people while scrolling" off, ads behave as in the 1:05 to 1:15 shot, so no extra clip is needed.

## 4. Foreground service declarations

Play Console path: Policy and programs, App content, Foreground service permissions. Declare one entry per foreground service type the merged manifest requests.

Check the merged manifest of the `play` release before you submit (`android/app/build/intermediates/merged_manifests/`). Since decision 0040 it holds:

| Service | Type | Permission | Declare? |
| --- | --- | --- | --- |
| `GhaddVpnService` (feature:vpn) | `systemExempted` | `FOREGROUND_SERVICE_SYSTEM_EXEMPTED` | Yes |
| Accessibility service | not a foreground service | none | No declaration |

**`systemExempted` (the filter):**

- Task: keeps the local DNS filter alive. The VPN connection is the user's visible, consented action.
- Why this type: Android allows `systemExempted` for VPN apps that the user has consented to. No other type fits a VpnService.
- User-visible: yes. The notification says the filter is on, and has Pause and "Turn back on" actions.
- What happens if it is interrupted: the filter stops, and DNS lookups go to the network's own resolver. Nothing breaks.
- Video: a short clip of the notification in the shade and the VPN key icon in the status bar. Reuse the VPN part of the demo: disclosure, Agree, the system VPN dialog, the running notification.

**`dataSync` (gone):** LiteRT's Play asset-pack libraries used to bring a disabled `dataSync` service and its permission. Decision 0040 excludes those libraries, and the app manifest removes the permission that LiteRT itself still lists. Nothing to declare. If a new dependency brings `dataSync` back, remove it the same way; do not invent a use that the app does not have.

**Other permissions in the merged manifest to know about:** `WAKE_LOCK` and `RECEIVE_BOOT_COMPLETED` come from WorkManager (the daily list refresh). They need no declaration. `POST_NOTIFICATIONS` is runtime, optional, and the filter works without it.

## 5. Data safety form

**Decided 2026-12-17 (Ahmed): declare the DNS lookups.** The app has no server and keeps nothing, but allowed DNS lookups leave the device and reach Cloudflare (or Quad9), or a DNS-over-HTTPS server the user chooses (decision 0048). The names looked up are web browsing history. Play counts data sent off the device as "collected" unless an exemption applies. The safest truthful answer is to declare it. A form that is stricter than needed cannot get the app removed. A form that hides a data flow can.

The shorter answer ("No data collected or shared") is not used. `docs/store/play-disclosures.md`, section 6, keeps its text only as history. The privacy policy says the same as the rows below: the names go to the resolver as a service provider, are not shared, are not stored, and the VPN is optional.

### Overview section

| Question | Answer | Reason |
| --- | --- | --- |
| Does your app collect or share any of the required user data types? | Yes | DNS lookups carry web browsing history to a public resolver. Debug reports the user chooses to share (decision 0046). |
| Is all of the user data collected by your app encrypted in transit? | Yes | DNS over HTTPS and HTTPS for downloads. A report goes through the user's email app, or the app the user picks in the share sheet. |
| Do you provide a way for users to request that their data is deleted? | Yes: by email (the privacy policy contact) | The developer holds only reports that users sent. The resolver keeps data under its own policy. |
| Independent security review | No | |
| Committed to the Play Families Policy | No | Not designed for children |

### Data types

For every type not listed here, answer "not collected". Do not tick a type for data that stays on the device.

Debug reports (decision 0046) add three optional, user-initiated rows: screenshots, screen text and diagnostics. The "Help improve detection" switch is off by default in store builds. A report leaves the device only when the user taps Send by email, or Share and picks an app or person in Android's share sheet. An email gets the support address, a subject and the user's note filled in; the user still sends it. Nothing is sent automatically. For each of these rows answer: Collected: Yes. Shared: No. Processed ephemerally: No. Required or optional: Optional (the user can choose). Purpose: App functionality (finding and fixing detection mistakes).

| Data type | Collected? | Shared? | Notes |
| --- | --- | --- | --- |
| Web browsing history (domain names in DNS lookups) | Yes | No: sent to a service provider (Cloudflare, or Quad9) that resolves the lookup on the user's behalf. Resolving is the purpose of the transfer. | Processed ephemerally by the app (held in memory, not stored). Optional: the user can decline the VPN. Purpose: App functionality. |
| Approximate location | No | | The resolver may infer it from the IP address. The app does not read location. |
| Personal info (name, email, address, ids) | No | | No account |
| Financial info | No | | |
| Health and fitness | No | | |
| Messages | No | | The app does not read them. Text that happens to be on screen goes under "Other user-generated content" in a shared report. If review asks, also tick "Other in-app messages" as optional. |
| Photos and videos: Photos | Yes, optional | No | Debug reports only: scaled-down screenshots of the last minute, plain and with detection boxes. Sent only when the user shares a report. Without "Help improve detection", screenshots are checked in memory and discarded; on-device processing is not collection. |
| Audio | No | | |
| Files and docs | No | | |
| Calendar, contacts | No | | |
| App activity: Other user-generated content | Yes, optional | No | Debug reports only: the text on the screen of the app in front, password fields left out. It can include messages or posts visible on screen. |
| App activity: App interactions | Yes, optional | No | Debug reports only: which app was in front at each check, and when. The lists of apps each part ignores stay on the device. |
| Web browsing history, other than the above | No | | |
| Device or other IDs | No | | The app sends no advertising id or device id. |
| App info and performance: Diagnostics | Yes, optional | No | Debug reports only: detection logs (boxes, scores, answers, hide decisions, stage timings, model backend), app version, phone model and Android version. The shield's state: service on, models, hide settings, pause, and skipped-check counts. There is no crash reporter. Play collects its own vitals. |
| App info and performance: Crash logs | No | | |

Notes for the "Browsing history" row:

- It is a short-lived, in-memory pass-through of the DNS name. The app stores no history.
- The user can choose their own DNS-over-HTTPS server (decision 0048). The user types its address. Lookups then go to that server, and Cloudflare and Quad9 get only its name and the lookups it does not answer. Play's guidance does not count a transfer that the user starts and expects as sharing. Keep "Shared: No", and check this before you submit. Every server is DNS over HTTPS, so "encrypted in transit" stays true.
- If Google answers that a public DNS resolver is a "third party" and the row must be "shared", answer "Shared: Yes" and the purpose "App functionality". Do not argue.
- Block-list downloads show the device IP address to GitHub. An IP address alone is not a data type on the form. The privacy policy says so.
- The model download on slow phones (decision 0057, amended 2026-12-20) is the same: one HTTPS GET from GitHub Releases, on Wi-Fi only. It sends no identifier, setting or user data. No row changes. "Encrypted in transit" stays Yes.

### Security practices

| Question | Answer |
| --- | --- |
| Data encrypted in transit | Yes |
| Users can request deletion | Yes: by email. The developer holds only reports that users sent. |

## 6. Content rating, target audience, ads

**Content rating (IARC questionnaire).** Category: "Utility, Productivity, Communication, or Other" (the app is a tool).

| Question | Answer | Reason |
| --- | --- | --- |
| Violence, blood, fear, horror | No | The app shows none |
| Sexual content or nudity | No | The app contains none. It hides or blocks such content on other sites and apps. |
| Language, crude humor, drugs, gambling | No | The app lists gambling sites only to block them. It contains no gambling and no simulated gambling. |
| User-generated content, user interaction | No | No accounts, no sharing |
| Shares the user's location | No | |
| Lets users purchase digital goods | No | |
| Unrestricted web access | No | The app is not a browser. It filters access. Answer "No" and explain in the notes if asked. |
| Declares itself for children | No | |

Expected result: the lowest rating (Everyone, PEGI 3, and the matching local ratings). Submitted 2026-12-18: Everyone / PEGI 3 / 3+ in every region. The rating and the target audience are separate forms.

**Target audience.** Decided 2026-12-18 (Ahmed): 13 and over (13–15, 16–17, 18 and over). Do not tick any age group under 13. Reasons:

- Teens can use Ghadd to guard their own gaze. It has no PIN or lock (decision 0013), so it is not a parental-control app.
- Under 13 would bring in the full Families policy and a stricter review.
- With 13–15 ticked, Play asks the app to follow the Families rules when a child uses it: suitable content, no unsuitable ads, child-privacy laws. Ghadd shows no ads, has no account, and only hides content.

If the form asks whether the app appeals to children, answer No. The app has no child-directed themes or characters.

**Ads.** The app contains no ads. It does not block ads in other apps in the `play` build. The screen shield draws a cover over full-screen ads on the screen (sections 3 and 8). By default it covers an ad for a check of about 2 seconds. It keeps the ad covered until it ends when a person in it needs hiding. The user can also keep every ad covered to its end: "Keep it covered to the end".

**Other App content forms:** Data safety (section 5), Advertising ID (not used), Government (no), Financial (none), Health (none).

## 7. Store listing

Limits: title 30, short description 80, full description 4,000 characters.

Rules:

- No pictures of people anywhere in the screenshots, icon or feature graphic. The app shows none by design (decision 0026). Use the abstract closed-eye icon and screenshots of Home, Settings and the disclosure screens.
- Do not claim ad blocking in this build.
- Name the VPN and Accessibility uses, why, and the limits.
- No keyword stuffing, no competitor names, no claims of religious authority or certification.
- No "100% protection" or "never shows" claims.

### English (en-US)

**Title (17):** `Ghadd: Gaze Guard`

**Short description (70):** `Lower your gaze: blocks haram sites, blurs or covers people on screen.`

**Feature bullets (for the graphic and the top of the page):**

- Blocks adult, immodest, gambling and dating sites, and filter bypasses
- Safe search and YouTube Restricted Mode (Moderate)
- Blur or cover people on screen: women, men, or all people
- "Cover risky moments first": covers full-screen ads and the start of short videos, then checks
- Works on your phone only: no account, no ads, no tracking
- Free and open source (AGPL-3.0), in English and Arabic

**Full description (3144 characters):**

```text
Ghadd comes from "ghadd al-basar", lowering the gaze (Quran 24:30). It is a free, open-source tool that helps you guard your gaze on your phone. No account. No tracking. No payment.

It has two layers. Use either one or both.

<b>Site filter (a local VPN, DNS only)</b>
• Blocks adult, immodest, gambling and dating sites, malware, and ways around the filter.
• Turns on safe search for major search engines and YouTube Restricted Mode (Moderate).
• Block lists are stored on your phone. They update from GitHub.
• Ghadd does not block ads in other apps.
• The VPN sees DNS lookups only. A DNS lookup is the question your phone asks to turn a site name into an address. Your other traffic does not pass through Ghadd. This is not a privacy VPN and does not hide your IP address.
• Allowed lookups go, encrypted, to Cloudflare's public DNS. They also go to Quad9 when Cloudflare is slow or down. Blocked names never leave your phone.
• You can choose your own DNS-over-HTTPS server.

<b>Screen shield (Accessibility Service)</b>
• Finds people on your screen with a model that runs on your phone. It blurs or covers the people you chose: women, men, or all people.
• "Blur after it shows" blurs people.
• "Cover risky moments first" (default) covers first at risky moments, such as full-screen ads and the start of short videos. It checks, then uncovers if it is safe. Cover-first needs Android 14 or later. Android 11 to 13 cover only full-screen ads first, with a short check; the rest uses Blur.
• "Cover every change first" (beta) covers more of the screen.
• Apps the shield ignores, and a pause from Home: 15 minutes, 1 hour, a custom time, or until you turn it back on.
• Screenshots are checked in memory and thrown away. Ghadd never sends them. Only if you switch on "Help improve detection" does it keep the last minute on your phone, for a report you share yourself. The shield never taps, scrolls or types in other apps, and never performs any action for you.

<b>Honest limits</b>
• It is not perfect. It can hide too much, and it can miss someone. Gender from a whole body is uncertain, so Ghadd leans toward hiding.
• By default, a person can show for a moment before the cover appears, for example while you scroll. If Ghadd stays unsure, they keep showing, except at risky moments such as full-screen ads. To cover each new person until checked, turn on "Safety check first".
• There is no PIN or lock. Ghadd is for people who chose to install it, and one tap pauses it. It is not a parental-control lock app.
• Ghadd is not an accessibility tool for people with disabilities. It uses the Accessibility Service only for the shield.
• Android 11 or later. There is no iPhone version yet: iOS does not let apps see other apps' screens.

<b>Privacy</b>
Ghadd has no server, no account, no analytics and no ads. Settings stay on your phone. The network is used only for block-list downloads, one model download over Wi-Fi on slow phones (GitHub sees your IP address), and the encrypted DNS lookups described above.

Free software under the AGPL-3.0. Source code, issues and block-list sources: https://github.com/ahmedshakshak/ghadd
```

### Arabic (ar)

**Title (23):** `غضّ: عونك على غضّ البصر`

**Short description (70):** `غضّ البصر: يحجب المواقع المحرّمة، ويموّه الأشخاص على شاشتك أو يغطّيهم.`

**Feature bullets:**

- يحجب المواقع الإباحية وغير المحتشمة ومواقع القمار والمواعدة، وطرق تجاوز الحجب
- البحث الآمن، و«وضع تقييد المحتوى» في يوتيوب (معتدل)
- تمويه الأشخاص على الشاشة أو تغطيتهم: النساء أو الرجال أو الجميع
- «تغطية ذكية»: يغطّي أولًا في اللحظات الخطرة، ثم يفحص
- يعمل على هاتفك فقط: بلا حساب ولا إعلانات ولا تتبّع
- مجاني ومفتوح المصدر (AGPL-3.0)، بالعربية والإنجليزية

**Full description (2846 characters):**

```text
اسم «غضّ» مأخوذ من «غضّ البصر» في سورة النور (الآيتان 30 و31). تطبيق مجاني ومفتوح المصدر يعينك على غضّ بصرك على هاتفك. بلا حساب، ولا تتبّع، ولا مدفوعات.

فيه جزءان، ويمكن استخدام أحدهما أو كليهما.

<b>حجب المواقع (شبكة VPN محلية لطلبات DNS فقط)</b>
• يحجب المواقع الإباحية وغير المحتشمة ومواقع القمار والمواعدة والبرمجيات الخبيثة، وطرق تجاوز الحجب.
• يفعّل البحث الآمن في محركات البحث الكبرى، و«وضع تقييد المحتوى» في يوتيوب (معتدل).
• تُحفظ قوائم الحجب على هاتفك، وتتحدّث من GitHub.
• لا يحجب غضّ الإعلانات في التطبيقات الأخرى.
• لا ترى شبكة VPN إلا طلبات DNS، وطلب DNS هو السؤال الذي يرسله هاتفك ليعرف عنوان الموقع من اسمه. أما بقية بياناتك فلا تمرّ عبر غضّ. وهي ليست شبكة VPN للخصوصية، ولا تُخفي عنوان IP الخاص بك.
• تُرسَل الطلبات المسموح بها مشفّرةً إلى خدمة DNS العامة من Cloudflare، وإلى Quad9 أيضًا إذا كان Cloudflare بطيئًا أو معطّلًا. أما الأسماء المحجوبة فلا تغادر هاتفك أبدًا.
• يمكنك اختيار خادم DNS عبر HTTPS خاص بك.

<b>ستر الشاشة (خدمة «إمكانية الوصول»)</b>
• يكتشف الأشخاص على شاشتك بنموذج يعمل على هاتفك، ثم يموّه أو يغطّي من اخترتهم: النساء أو الرجال أو الجميع.
• «تمويه بعد الظهور»: يموّه الأشخاص.
• «تغطية ذكية» (الافتراضي): يغطّي الشاشة أولًا في اللحظات الخطرة، مثل إعلانات ملء الشاشة وبداية المقاطع القصيرة، ثم يفحص ويكشف ما هو آمن. التغطية المسبقة تحتاج إلى أندرويد 14 أو أحدث، وفي أندرويد 11 إلى 13 لا تُغطّى أولًا إلا إعلانات ملء الشاشة مع فحص قصير، وما سواها يُموَّه.
• «تغطية شاملة» (تجريبية): تغطّي جزءًا أكبر من الشاشة.
• تطبيقات مستثناة من ستر الشاشة، وإيقاف مؤقت من الصفحة الرئيسية: 15 دقيقة، أو ساعة، أو مدة أخرى، أو حتى استئنافه يدويًا.
• تُفحص لقطات الشاشة في الذاكرة ثم تُحذف، ولا يرسلها غضّ أبدًا. ولا يحتفظ بآخر دقيقة على هاتفك إلا إذا فعّلت «المساعدة في تحسين الكشف»، وذلك لتقرير لا يُرسَل إلا إذا شاركته بنفسك. ولا يضغط ستر الشاشة أو يمرّر أو يكتب في التطبيقات الأخرى، ولا ينفّذ أي إجراء نيابةً عنك.

<b>حدود نذكرها بصراحة</b>
• غضّ ليس كاملًا: قد يُخفي أكثر من اللازم، وقد يفوته أحد. وتمييز الجنس من الجسم كله غير مؤكد، لذلك يميل غضّ إلى الإخفاء.
• افتراضيًا قد يظهر شخص لحظةً قبل تغطيته، مثلًا أثناء التمرير. وإذا بقي غضّ غير متأكد، يظل الشخص ظاهرًا، إلا في اللحظات الخطرة مثل إعلانات ملء الشاشة. ولتغطية كل شخص جديد حتى يُفحص، فعّل «الفحص قبل الإظهار».
• لا يوجد رمز PIN ولا قفل. غضّ لمن اختار تثبيته بنفسه، ولمسة واحدة توقفه مؤقتًا. وليس تطبيق رقابة أبوية.
• غضّ ليس أداة لذوي الإعاقة، ويستخدم خدمة «إمكانية الوصول» لستر الشاشة فقط.
• يعمل على أندرويد 11 أو أحدث. ولا توجد نسخة للآيفون بعد، لأن iOS لا يسمح للتطبيقات برؤية شاشات التطبيقات الأخرى.

<b>الخصوصية</b>
ليس لغضّ خادم ولا حساب ولا أدوات تحليل ولا إعلانات. تبقى إعداداتك على هاتفك. ولا يستخدم الشبكة إلا لتنزيل قوائم الحجب، وتنزيل نموذج واحد عبر Wi-Fi على الهواتف البطيئة (ويرى GitHub عنوان IP الخاص بك)، ولطلبات DNS المشفّرة الموصوفة أعلاه.

برنامج حر بترخيص AGPL-3.0. الكود المصدري والمشكلات ومصادر القوائم: https://github.com/ahmedshakshak/ghadd
```

Play shows only `<b>`, `<i>` and `<br>`. If the console shows the tags as text, remove them.

### Graphics and other listing fields

- Icon: the existing abstract closed-eye icon (512 by 512).
- Feature graphic (1024 by 500): the app name and the closed-eye icon on the teal palette. No people.
- Screenshots: at least 4 phone screenshots, taken in English and in Arabic (RTL): Home, Settings, a disclosure screen, the shield status. No person on any screen. For the shield demo, use a plain placeholder picture, not a photo of a person.
- Category: Tools.
- Website: `https://github.com/ahmedshakshak/ghadd`.
- Default language: English (United States). Add Arabic as a translation.

## 8. Review risk notes: decision 0011 (cover-first ads)

**The risk.** Smart Strict ("Cover risky moments first" in the app) covers a full-screen ad before it shows, checks it, and reveals it if nobody in it needs hiding. If a person to hide appears in it, it covers the ad again until the ad ends (decision 0014). A reviewer can read this as "interfering with ads" (Device and Network Abuse policy), or as an autonomous action on another app. Decision 0011 accepts the risk and ships it.

**Why the design is defensible:**

- The shield never taps, skips or mutes an ad, and never closes one on its own. Only the user closes it: with the ad's own Close button (a gap in the cover over it, or a corner that opens 5 seconds after the ad starts), after the edges open once the user's chosen delay has passed, or with Android's own Back (decision 0014). The shield performs no accessibility actions.
- The cover is an overlay for a short check. The app does not block, remove or change the ad. It only draws over it.
- The reveal step is real: an ad with nobody to hide is uncovered after a short check of about 2 seconds (decision 0014, item 23). The cover stays only on a flagged ad, until it ends, with a way out for the user.
- The `play` build ships no ad-network block lists. The one "observe" list never blocks (decision 0027).
- The purpose is to protect the user's own gaze, not to remove ads. The listing says so, and does not say "ad blocker".
- Every ad cover is part of a person check. "Hide people while scrolling" off still checks full-screen ads for people (decision 0059).

**The highest risk: "Keep it covered to the end".** Decision 0047 lets the user keep every full-screen ad covered until it ends, also with nobody in it. It is off by default, and it ships on Play too (decision 0011).

- An ad with nobody in it then stays covered for its whole length. A reviewer can read that as an ad blocker.
- The Device and Network Abuse policy (https://support.google.com/googleplay/android-developer/answer/9888379) counts interference with another app's ads as a violation. It names no exception for a choice the user makes.
- The ads-only mode of decision 0047 is gone (decision 0059). "Hide people while scrolling" off still checks every full-screen ad for people.
- If Play objects to ad covering, the fallback below removes this choice with the rest of the ad cover.

**What to show a reviewer:** the video clip at 1:05 to 1:15: cover, check, reveal if safe, the gap over the ad's own Close button, and the user closing the ad with it. Put this sentence in the notes to the reviewer:

> The shield covers a full-screen ad for a short time so the person-detector can check it before the user sees it. The ad is not blocked, skipped, closed or changed. The ad is revealed after a short check of about 2 seconds that finds nobody the user chose to hide. If such a person appears, the ad stays covered until it ends, and the user can still reach its Close button. The user always closes ads themselves, with the ad's own close button or Android's own Back. The shield never taps, scrolls, types or performs any action.

Tell the reviewer about "Keep it covered to the end" too. Do not wait for them to find it. Put this paragraph after the sentence above:

> In Settings, Screen shield, Advanced, the user can choose to keep every full-screen ad covered until it ends. It is off by default. Users choose it when they do not want to see ad images at all, for the same reason as the rest of the app. The ad is not blocked, skipped, closed, muted or changed, and the app does not block its network traffic. The user closes it with the ad's own close button, through a gap in the cover, or with Android's own Back. Turning off the person checks while scrolling does not change how ads are handled: they are still checked for people.

**Signs of a problem:** a policy email naming "Device and Network Abuse" or "Accessibility API", an update rejected after the first release, a rejection that names ad covering or "Keep it covered to the end", or a request to remove the declaration.

**Fallback plan (decision 0011).** The switch is the BuildConfig boolean `AD_COVER_ALLOWED`, one per flavor, in `android/app/build.gradle.kts`. It is true in both flavors. The Gradle property `-Pghadd.adCoverAllowed=false` builds a flavor with it false, for tests.

With the switch false:

- The shield covers no whole full-screen ad, and covers no Sponsored post first.
- Ad signals only make the shield check sooner: DNS hints, ad windows and Sponsored labels.
- The shield covers only the people it detects.
- "Hide people while scrolling" stays on. Advanced hides the ad rows and the Sponsored row.
- Home and Settings never say that the shield covers full-screen ads.
- The stored settings do not change.
- The switch removes all ad covering on Play. It cannot remove only "Keep it covered to the end".

To try it before a rejection: `cd android && ./gradlew assemblePlayDebug -Pghadd.adCoverAllowed=false` (release checklist, section A).

Steps if Play rejects or warns:

1. Do not argue in the first reply. Read the exact policy line quoted.
2. In `android/app/build.gradle.kts`, change the default of `AD_COVER_ALLOWED` in the `play` flavor from `true` to `false`. Keep `true` in the `apk` flavor: the APK channel keeps the ad cover.
3. Build the `play` release. Test it on a phone (release checklist, section A).
4. Update the video, the disclosure text (`play-disclosures.md`) and the listing line about full-screen ads. Remove the cover-first ad claims for Play. The app's own screens already follow the switch.
5. Resubmit. Keep the in-app text and the listing in step.
6. Tell users in the changelog that the Play version does not cover full-screen ads; it covers the people in them. The APK still covers ads first.

**Other review risks, in order:**

1. Accessibility declaration is the most reviewed form. Keep the "not an accessibility tool" answer and the video exact.
2. VPN declaration: reviewers may expect a VPN server. The text says plainly: local DNS filter, no server, no IP hiding.
3. Data safety mismatch: the form, the policy, the in-app text and the listing must say the same about DNS lookups.
4. Android 17 Advanced Protection Mode revokes accessibility for non-accessibility tools. The app detects it and explains. Tell the reviewer in the notes.
5. Closed testing: a personal developer account created after 13 November 2023 must run a closed test before production. At least 12 testers must be opted in for 14 days (https://support.google.com/googleplay/android-developer/answer/14151465). Check the account type in the console. Plan at least two weeks for it (see the release checklist).
