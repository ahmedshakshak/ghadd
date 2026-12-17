# Play Console answers: Ghadd: Gaze Guard (`play` flavor)

Everything to fill in when you submit the `play` build. Decision: `docs/decisions/0037-release-channels-and-signing.md`.

Companion files:

- `docs/store/play-disclosures.md`: the in-app disclosure text (English and Arabic) and the first draft of the declarations. This file is the working version for submission. If the two disagree, fix both.
- `docs/store/privacy-policy.md`: the policy to host and link in the listing.
- `docs/store/release-checklist.md`: the order of the steps.

Facts used here come from the code and decisions on 2026-12-16 (0007, 0011, 0013, 0023, 0026, 0027, 0028, 0029, 0031, 0045). Re-check them against the code before you submit.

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
| Contact email | Your public support email | Required and shown on the listing |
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

Play Console path: Policy and programs, App content, VpnService.

**Core functionality (paste):**

> Ghadd: Gaze Guard is a content filter that people install on their own phone to guard their gaze. It works like a parental-control filter, but the adult who installs it controls it for themselves. The app uses VpnService to receive DNS lookups only. It blocks website names found in block lists stored on the phone (adult, gambling, dating, malware and filter-bypass sites), and rewrites search engines to their safe-search addresses. The rest of the device traffic does not enter the tunnel.

**Which VpnService use applies:** device-level filtering of network traffic as a content filter, in the parental-control family of uses. It is not a tunnel to a remote server, so it does not fall under the "VPN app" definition that needs a VPN server. The declaration says so plainly: the app has no server, and the VPN does not hide the user's IP address.

**What traffic enters the tunnel:**

- Only DNS lookups. The tunnel routes the virtual DNS addresses and the addresses of the known DNS-over-HTTPS resolvers (decision 0028). Nothing else is routed.
- The app does not read, store or change web pages, messages, passwords or any other payload.

**What leaves the device:**

- Allowed DNS lookups go, encrypted (DNS over HTTPS), to Cloudflare (`cloudflare-dns.com`). They also go to Quad9 (`dns10.quad9.net`, without its threat filter) when Cloudflare is slow or down. Both resolvers see the queried names and the device IP address, as the network's own resolver did before.
- The user can choose their own DNS-over-HTTPS server in Settings instead (decision 0048). Allowed lookups then go, encrypted, to that server. Cloudflare and Quad9 then get only that server's name and the lookups it does not answer. The app offers no list of servers. Plain DNS is not offered.
- Blocked names are answered on the device and never leave it.
- No client subnet (ECS) is sent.
- Block-list downloads come from GitHub Releases. GitHub sees the device IP address and the app's User-Agent. No identifier or setting is sent (decision 0023).
- Nothing else leaves the device. The app has no server, no account and no analytics.

**Declarations to tick:**

| Question | Answer |
| --- | --- |
| Does the app use `VpnService`? | Yes |
| Is VPN the core functionality? | Yes: the site filter |
| Does the app encrypt traffic to a remote server? | No remote tunnel. Allowed DNS lookups use DNS over HTTPS to a public resolver. |
| Does the app collect or share personal data through the VPN? | See section 5. Describe the DNS lookups truthfully. |
| Does the app change ads, insert ads, or block ads in other apps? | No. The `play` build ships no ad-network lists (decision 0007). It has one small "observe" list (about 50 ad-SDK domains) that never blocks: it only warns the shield (decision 0027). |
| Does the app route traffic to hide the user's identity or location? | No. Say it in the listing: it does not hide your IP address. |

**In-app disclosure:** the VPN disclosure screen with **Agree** and **Not now**, before the system prompt (decision 0026). Text: `docs/store/play-disclosures.md`, section 1.

**Review notes to add in "App access" or the notes box:**

> Ghadd is a local DNS content filter. On the first screen, choose whom to hide and tap Continue. On "Block harmful sites", tap "Agree and turn on". Android asks for notifications, then shows its VPN consent dialog once. Open a blocked name (for example a name on the adult list) in a browser to see it blocked. Home has a Pause button next to "Site filter"; the VPN can also be switched off in Android settings.

## 3. Accessibility API declaration

Play Console path: Policy and programs, App content, Accessibility API (or the declaration form linked from the policy status page).

**Is the app designed to help people with disabilities (an accessibility tool)?** No.

- The service never sets `android:isAccessibilityTool`. The manifest config says so in a comment. Check the merged manifest before every release.
- Do not describe any disability use anywhere in the listing or the video.

**Core functionality that needs the API (paste):**

> Ghadd: Gaze Guard helps Muslims lower their gaze. The screen shield uses the Accessibility Service to take screenshots of the screen (`AccessibilityService.takeScreenshot` and `takeScreenshotOfWindow`), find people in them with a model that runs on the device, and draw an overlay (`TYPE_ACCESSIBILITY_OVERLAY`) that blurs or covers those people. It reads the class names and labels of on-screen elements (for example Close, Skip, Sponsored) only to decide when to check sooner, and to leave a gap over a Close button so the user can close an ad. The service performs no actions: it never taps, scrolls, types or sends Back or Home. Only if the user switches on "Help improve detection" in Settings, the app keeps the last minute of scaled-down screenshots, the screen text (password fields left out) and detection notes in its private storage, so the user can report a detection mistake. A report leaves the device only when the user shares it through Android's share sheet.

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

- Screenshots, up to three per second and only after the screen changes. Each is checked in memory and discarded. While "Help improve detection" is on, a scaled-down copy is kept for about a minute (decision 0046).
- Class names, view ids and short labels of on-screen elements, to find Close, Skip and Sponsored.
- While "Help improve detection" is on only: the text of the window in front, at most once a second, for the same rolling minute. Password fields are never read.
- The foreground app's package name, to apply the user's list of apps the shield ignores.

- The user can switch parts of the shield off in Settings → Screen shield → Advanced (decision 0047): hiding people, covering full-screen ads, the hole over an ad's X, the corner peek, and covering first on Sponsored posts or at the start of Reels and Shorts. All are on by default. With hiding people off, the shield takes screenshots only while a full-screen ad is covered.

**What the service does not do:**

- It never taps, scrolls, types or performs any action, and it never acts on its own. It does not send Back or Home. Touches pass through the overlay to the app below. The user closes ads with the ad's own close button (through the cut-out or a corner peek) or with Android's own Back.
- It does not record or store what the user types. It never reads password fields.
- It never sends screenshots or screen text by itself. It keeps them only while the user has "Help improve detection" on: the last minute, and the reports the user saves (at most 20, each deleted after 24 hours). Switching it off deletes them. A report leaves the device only when the user shares it.
- It does not change settings, install apps or grant permissions.

**User control:** the user turns the service on in Android settings and off there. Home has a Pause button next to "Screen shield" (15 minutes, 1 hour, a custom time, or until turned back on); its pause sheet links to the accessibility settings (decisions 0031, 0045).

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

**Recommended approach: declare the DNS lookups.** The app has no server and keeps nothing, but allowed DNS lookups leave the device and reach Cloudflare (or Quad9), or a DNS-over-HTTPS server the user chooses (decision 0048). The names looked up are web browsing history. Play counts data sent off the device as "collected" unless an exemption applies. The safest truthful answer is to declare it. A form that is stricter than needed cannot get the app removed. A form that hides a data flow can.

If you prefer the shorter answer ("No data collected or shared"), the text in `docs/store/play-disclosures.md`, section 6, argues for it. That answer depends on a reading of Play's exemptions that Google has not confirmed. This file recommends the cautious answer. Decide once, then update the privacy policy to match.

### Overview section

| Question | Answer | Reason |
| --- | --- | --- |
| Does your app collect or share any of the required user data types? | Yes | DNS lookups carry web browsing history to a public resolver. Debug reports the user chooses to share (decision 0046). |
| Is all of the user data collected by your app encrypted in transit? | Yes | DNS over HTTPS and HTTPS for downloads. A report goes through the app the user picks in the share sheet, such as email. |
| Do you provide a way for users to request that their data is deleted? | Yes: by email (the privacy policy contact) | The developer holds only reports that users sent. The resolver keeps data under its own policy. |
| Independent security review | No | |
| Committed to the Play Families Policy | No | Not designed for children |

### Data types

For every type not listed here, answer "not collected". Do not tick a type for data that stays on the device.

Debug reports (decision 0046) add three optional, user-initiated rows: screenshots, screen text and diagnostics. The "Help improve detection" switch is off by default in store builds. A report leaves the device only when the user taps Share and picks an app or person in Android's share sheet. Nothing is sent automatically. For each of these rows answer: Collected: Yes. Shared: No. Processed ephemerally: No. Required or optional: Optional (the user can choose). Purpose: App functionality (finding and fixing detection mistakes).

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
| App info and performance: Diagnostics | Yes, optional | No | Debug reports only: detection logs (boxes, scores, answers, hide decisions, stage timings, model backend), app version, phone model and Android version. There is no crash reporter. Play collects its own vitals. |
| App info and performance: Crash logs | No | | |

Notes for the "Browsing history" row:

- It is a short-lived, in-memory pass-through of the DNS name. The app stores no history.
- The user can choose their own DNS-over-HTTPS server (decision 0048). The user types its address. Lookups then go to that server, and Cloudflare and Quad9 get only its name and the lookups it does not answer. Play's guidance does not count a transfer that the user starts and expects as sharing. Keep "Shared: No", and check this before you submit. Every server is DNS over HTTPS, so "encrypted in transit" stays true.
- If Google answers that a public DNS resolver is a "third party" and the row must be "shared", answer "Shared: Yes" and the purpose "App functionality". Do not argue.
- Block-list downloads show the device IP address to GitHub. An IP address alone is not a data type on the form. The privacy policy says so.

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

Expected result: the lowest rating (Everyone, PEGI 3, and the matching local ratings). The ratings do not conflict with the adult target audience: the target audience is a separate form.

**Target audience.** Select 18 and over only. Do not tick any child age group. Reasons:

- The app is for adults who guard their own gaze (decision 0013: no PIN, no lock).
- It is not designed for children, and it does not give parents a lock. A family profile may come later as a new decision.
- Selecting child age groups would bring in the Families policy and a stricter review.

If the form asks whether the app appeals to children, answer No. The app has no child-directed themes or characters.

**Ads.** The app contains no ads. It does not block ads in other apps in the `play` build. It covers a full-screen ad only for a short check (section 8).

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
- "Cover risky moments first": covers, then checks
- Works on your phone only: no account, no ads, no tracking
- Free and open source (AGPL-3.0), in English and Arabic

**Full description (2881 characters):**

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
• "Cover risky moments first" (default) covers first at risky moments, such as full-screen ads and the start of short videos. It checks, then uncovers if it is safe. Cover-first needs Android 14 or later. Older phones use Blur.
• "Cover every change first" (beta) covers more of the screen.
• Apps the shield ignores, and a pause from Home: 15 minutes, 1 hour, a custom time, or until you turn it back on.
• Screenshots are checked in memory and thrown away. Ghadd never sends them. Only if you switch on "Help improve detection" does it keep the last minute on your phone, for a report you share yourself. The shield never taps, scrolls or types in other apps, and never performs any action for you.

<b>Honest limits</b>
• It is not perfect. It can hide too much, and it can miss someone. Gender from a whole body is uncertain, so Ghadd leans toward hiding.
• With "Blur after it shows", a person can show for a moment before the blur appears, for example while you scroll.
• There is no PIN or lock. Ghadd is for people who chose to install it, and one tap pauses it. It is not a parental-control lock app.
• Ghadd is not an accessibility tool for people with disabilities. It uses the Accessibility Service only for the shield.
• Android 11 or later. There is no iPhone version yet: iOS does not let apps see other apps' screens.

<b>Privacy</b>
Ghadd has no server, no account, no analytics and no ads. Settings stay on your phone. The only network use is the block-list download (GitHub sees your IP address) and the encrypted DNS lookups described above.

Free software under the AGPL-3.0. Source code, issues and block-list sources: https://github.com/ahmedshakshak/ghadd
```

### Arabic (ar)

**Title (15):** `غضّ: حارس البصر`

**Short description (70):** `غضّ البصر: يحجب المواقع المحرّمة ويموّه الأشخاص أو يغطّيهم على الشاشة.`

**Feature bullets:**

- يحجب مواقع المحتوى الإباحي وغير المحتشم والقمار والمواعدة وطرق تجاوز المرشّح
- البحث الآمن ووضع «المقيّد» في يوتيوب (المعتدل)
- تمويه أو تغطية الأشخاص على الشاشة: النساء أو الرجال أو جميع الأشخاص
- «تغطية اللحظات الخطرة أولًا»: يغطّي ثم يفحص
- يعمل على هاتفك فقط: بلا حساب ولا إعلانات ولا تتبّع
- مجاني ومفتوح المصدر (AGPL-3.0)، بالعربية والإنجليزية

**Full description (2602 characters):**

```text
اسم «غضّ» مأخوذ من «غضّ البصر» (سورة النور، الآية 30). تطبيق مجاني ومفتوح المصدر يعينك على غضّ بصرك على هاتفك. بلا حساب، وبلا تتبّع، وبلا دفع.

له طبقتان. استخدم إحداهما أو كلتيهما.

<b>مرشّح المواقع (VPN محلي، لاستعلامات DNS فقط)</b>
• يحجب مواقع المحتوى الإباحي والمحتوى غير المحتشم والقمار والمواعدة، والبرمجيات الخبيثة، وطرق تجاوز المرشّح.
• يفعّل البحث الآمن في محركات البحث الرئيسية، ووضع «المقيّد» في يوتيوب (المعتدل).
• تُحفظ قوائم الحجب على هاتفك وتتحدّث من GitHub.
• لا يحجب غضّ الإعلانات في التطبيقات الأخرى.
• لا يرى الـVPN إلا استعلامات DNS. استعلام DNS هو السؤال الذي يرسله هاتفك ليحوّل اسم الموقع إلى عنوان. أما بقية بياناتك فلا تمرّ عبر التطبيق. هذه ليست VPN للخصوصية ولا تُخفي عنوان IP الخاص بك.
• تُرسَل الاستعلامات المسموح بها مشفّرة إلى خادم DNS العام من Cloudflare، وإلى Quad9 أيضًا عندما يكون Cloudflare بطيئًا أو متعطّلًا. أما الأسماء المحجوبة فلا تغادر هاتفك.
• يمكنك أن تختار خادم DNS عبر HTTPS خاصًّا بك.

<b>درع الشاشة (خدمة إمكانية الوصول)</b>
• يجد الأشخاص على شاشتك بنموذج يعمل على هاتفك، ثم يموّه أو يغطّي من اخترتهم: النساء أو الرجال أو جميع الأشخاص.
• «تمويه بعد الظهور» يموّه الأشخاص.
• «تغطية اللحظات الخطرة أولًا» (الافتراضي) يغطّي أولًا في اللحظات الخطرة، مثل الإعلانات بملء الشاشة وبداية المقاطع القصيرة. ثم يفحص، ويكشف إن كان آمنًا. التغطية الأولى تحتاج أندرويد 14 أو أحدث، وتستخدم الهواتف الأقدم التمويه.
• «تغطية كل تغيّر أولًا» (تجريبي) يغطّي مساحة أكبر من الشاشة.
• تطبيقات يتجاهلها الدرع، وإيقاف مؤقت من الشاشة الرئيسية: 15 دقيقة أو ساعة أو مدة أخرى أو حتى تعيد تشغيله.
• تُفحص لقطات الشاشة في الذاكرة ثم تُتلف. ولا يرسلها غضّ أبدًا. وإذا فعّلت «ساعد في تحسين الكشف» فقط، يحتفظ بآخر دقيقة على هاتفك لتقرير تشاركه بنفسك. ولا ينقر الدرع ولا يمرّر ولا يكتب في التطبيقات الأخرى، ولا ينفّذ أي إجراء نيابةً عنك.

<b>حدود نذكرها بصراحة</b>
• التطبيق ليس كاملًا. قد يخفي أكثر من اللازم، وقد يفوّت شخصًا. وتمييز الجنس من الجسم كله غير مؤكد، لذلك يميل التطبيق إلى الإخفاء.
• مع «تمويه بعد الظهور» قد يظهر شخص لحظةً قبل أن يظهر التمويه، مثلًا أثناء التمرير.
• لا يوجد رمز PIN ولا قفل. التطبيق لمن اختار تثبيته بنفسه، ونقرة واحدة توقفه مؤقتًا. وليس تطبيق قفل للرقابة الأبوية.
• التطبيق ليس أداة لذوي الإعاقة. وهو يستخدم خدمة إمكانية الوصول للدرع فقط.
• يعمل على أندرويد 11 أو أحدث. لا توجد نسخة للآيفون بعد، لأن iOS لا يسمح للتطبيقات برؤية شاشات التطبيقات الأخرى.

<b>الخصوصية</b>
ليس لغضّ خادم ولا حساب ولا تحليلات ولا إعلانات. تبقى إعداداتك على هاتفك. الاستخدام الوحيد للشبكة هو تنزيل قوائم الحجب (يرى GitHub عنوان IP الخاص بك) واستعلامات DNS المشفّرة الموصوفة أعلاه.

برنامج حر بترخيص AGPL-3.0. الشيفرة والمشكلات ومصادر القوائم: https://github.com/ahmedshakshak/ghadd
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

**What to show a reviewer:** the video clip at 1:05 to 1:15: cover, check, reveal if safe, the gap over the ad's own Close button, and the user closing the ad with it. Put this sentence in the notes to the reviewer:

> The shield covers a full-screen ad for a short time so the person-detector can check it before the user sees it. The ad is not blocked, skipped, closed or changed. The ad is revealed after a short check of about 2 seconds that finds nobody the user chose to hide. If such a person appears, the ad stays covered until it ends, and the user can still reach its Close button. The user always closes ads themselves, with the ad's own close button or Android's own Back. The shield never taps, scrolls, types or performs any action.

**Signs of a problem:** a policy email naming "Device and Network Abuse" or "Accessibility API", an update rejected after the first release, or a request to remove the declaration.

**Fallback plan (decision 0011).** In the `play` build, ad signals only make the shield scan sooner. The shield covers only when it detects a person. The switch must be small and inside `play`, not a second code path.

Steps if Play rejects or warns:

1. Do not argue in the first reply. Read the exact policy line quoted.
2. Ship the fallback in the next `play` build. The APK channel is unaffected: it keeps cover-first.
3. Update the video, the disclosure text (`play-disclosures.md`) and the listing line "covers full-screen ads". Remove the cover-first claims for Play.
4. Resubmit. Keep the in-app text and the listing in step.
5. Tell users in the changelog that the Play version covers ads only after it finds a person, and that the APK covers first.

**Other review risks, in order:**

1. Accessibility declaration is the most reviewed form. Keep the "not an accessibility tool" answer and the video exact.
2. VPN declaration: reviewers may expect a VPN server. The text says plainly: local DNS filter, no server, no IP hiding.
3. Data safety mismatch: the form, the policy, the in-app text and the listing must say the same about DNS lookups.
4. Android 17 Advanced Protection Mode revokes accessibility for non-accessibility tools. The app detects it and explains. Tell the reviewer in the notes.
5. Closed testing: a new personal developer account may need a closed test with a set number of testers for 14 days before production access (the rule was 12 testers when this was written). Check the account type in the console and plan time for it (see the release checklist).
