# Google Play declarations: Ghadd: Gaze Guard

Texts for the Play Console forms. The in-app disclosure screens use the same words (`android/app/src/main/res/values*/strings.xml`, keys `disc_vpn_*` and `disc_shield_*`). Change both together. Decision: `docs/decisions/0026-app-onboarding-and-settings.md`.

Rules we keep:

- The app never sets `android:isAccessibilityTool`. It is not an accessibility tool.
- The disclosure screens come before the system prompts, each with an **Agree** button and a **Not now** button.
- No permission is requested without an agreement on the matching screen.
- The `play` build ships no ad-network lists (decision 0007).

## 1. In-app prominent disclosure: VPN (English)

Domain filter: how Ghadd uses the VPN

Before Android asks for VPN access, here is what Ghadd does with it.

- Ghadd sets up a local VPN on your phone. Android shows a VPN icon while it runs.
- Only DNS lookups enter this VPN. A DNS lookup is the question your phone asks to turn a website name into an address. The rest of your traffic does not pass through Ghadd.
- Ghadd compares each website name with block lists stored on your phone. It blocks adult, gambling, dating, malware and filter-bypass sites, and turns on safe search.
- Ghadd does not read pages, messages or passwords.
- Ghadd has no server and no account. It does not keep or share the sites you visit. Allowed lookups go, encrypted, to Cloudflare's public DNS (1.1.1.1) instead of your network's usual DNS. If Cloudflare cannot be reached, Ghadd uses Quad9 (9.9.9.10). The resolver can see the website names and your IP address, as your network's DNS could before. Blocked names never leave your phone.
- Ghadd downloads updated block lists from GitHub. GitHub sees your IP address, as any website would. No setting or identifier is sent.
- To turn it off, tap Stop on the home screen, or switch off the VPN in Android settings. There is no PIN.

Buttons: "Agree" and "Not now".

## 2. In-app prominent disclosure: Accessibility (English)

Screen shield: how Ghadd uses Accessibility

Before you turn on the Accessibility service, here is what Ghadd does with it.

- The shield uses Android's Accessibility Service. You turn it on yourself in Android settings.
- While it runs, Ghadd takes screenshots of your screen, up to three per second and only when the screen changes. It also reads labels and class names in the screen, such as Close, Skip and Sponsored.
- Ghadd uses them to find people in the picture, on your phone only. It then blurs or covers them as you chose. Each screenshot is checked in memory and discarded. It is never saved or sent.
- Ghadd does not record or store what you type, and it does not collect passwords or messages.
- Nothing leaves your device. Ghadd sends no screenshots, screen text or app usage anywhere.
- The shield never taps, types or acts for you. It only draws a cover over people. Your taps always pass through to the app below.
- The shield is not perfect. It can hide too much or miss someone.
- To turn it off, open Android Settings, then Accessibility, then Ghadd, and switch it off. The home screen has a shortcut.

Buttons: "Agree" and "Not now".

## 3. Arabic versions (same screens, `values-ar`)

### VPN

مرشّح المواقع: كيف يستخدم غضّ خدمة VPN

قبل أن يطلب أندرويد إذن VPN، هذا ما يفعله التطبيق به.

- ينشئ التطبيق شبكة VPN محلية على هاتفك. يعرض أندرويد أيقونة VPN أثناء عملها.
- لا يدخل هذه الشبكة إلا استعلامات DNS. استعلام DNS هو السؤال الذي يرسله هاتفك ليحوّل اسم الموقع إلى عنوان. أما بقية بياناتك فلا تمرّ عبر التطبيق.
- يقارن التطبيق كل اسم موقع بقوائم حجب محفوظة على هاتفك. يحجب مواقع المحتوى الإباحي والقمار والمواعدة والبرمجيات الخبيثة وتجاوز المرشّح، ويفعّل البحث الآمن.
- لا يقرأ التطبيق الصفحات ولا الرسائل ولا كلمات المرور.
- ليس للتطبيق خادم ولا حساب، ولا يحتفظ بالمواقع التي تزورها ولا يشاركها. تُرسَل الاستعلامات المسموح بها مشفّرة إلى خادم DNS العام من Cloudflare (‏1.1.1.1) بدل خادم DNS المعتاد في شبكتك. وإذا تعذّر الوصول إلى Cloudflare يستخدم التطبيق Quad9 (‏9.9.9.10). يستطيع الخادم رؤية أسماء المواقع وعنوان IP الخاص بك، كما كان يراها خادم شبكتك من قبل. أما الأسماء المحجوبة فلا تغادر هاتفك أبدًا.
- ينزّل التطبيق قوائم الحجب المحدّثة من GitHub. يرى GitHub عنوان IP الخاص بك، كأي موقع آخر. ولا يُرسَل أي إعداد أو معرّف.
- لإيقافه، اضغط «إيقاف» في الشاشة الرئيسية، أو أوقف VPN من إعدادات أندرويد. لا يوجد رمز PIN.

الأزرار: «أوافق» و«ليس الآن».

### Accessibility

درع الشاشة: كيف يستخدم غضّ خدمة إمكانية الوصول

قبل أن تفعّل خدمة إمكانية الوصول، هذا ما يفعله التطبيق بها.

- يستخدم الدرع خدمة إمكانية الوصول في أندرويد. أنت من يفعّلها بنفسك من إعدادات أندرويد.
- أثناء عمل الدرع يلتقط التطبيق صورًا لشاشتك، حتى ثلاث صور في الثانية، وفقط عندما تتغيّر الشاشة. ويقرأ كذلك تسميات وأسماء عناصر الشاشة، مثل «إغلاق» و«تخطّي» و«ممول».
- يستخدمها التطبيق للعثور على الأشخاص في الصورة، على هاتفك فقط. ثم يموّههم أو يغطّيهم بحسب اختيارك. تُفحص كل صورة في الذاكرة ثم تُتلف. لا تُحفظ ولا تُرسَل أبدًا.
- لا يسجّل التطبيق ما تكتبه ولا يخزّنه، ولا يجمع كلمات المرور ولا الرسائل.
- لا يخرج شيء من جهازك. لا يرسل التطبيق صور الشاشة ولا نصوصها ولا بيانات استخدام التطبيقات إلى أي جهة.
- لا ينقر الدرع ولا يكتب ولا يتصرف نيابةً عنك. يرسم غطاءً فوق الأشخاص فقط. وتمرّ لمساتك دائمًا إلى التطبيق الذي تحته.
- الدرع ليس كاملًا. قد يخفي أكثر من اللازم، وقد يفوّت شخصًا.
- لإيقافه، افتح إعدادات أندرويد، ثم إمكانية الوصول، ثم غضّ، وأوقفه. وفي الشاشة الرئيسية اختصار إلى ذلك.

الأزرار: «أوافق» و«ليس الآن».

## 4. Accessibility API declaration form

**Core functionality that needs the API (short description):**

Ghadd: Gaze Guard helps Muslims lower their gaze. The screen shield uses the Accessibility Service to take screenshots of the screen (`AccessibilityService.takeScreenshot`), find people in them with an on-device model, and draw an overlay that blurs or covers those people. It reads the labels and class names of on-screen elements (for example Close, Skip, Sponsored) to decide when to check sooner, and to leave a gap over a Close button so the user can close an ad.

**Why the API is needed:** Android offers no other way to see other apps' screens without asking for screen recording consent in every session. The overlay must sit above other apps.

**What the service does not do:**

- It never taps, scrolls, types or performs any action for the user. Touches pass through the overlay to the app below.
- It does not record or store what the user types, and does not collect passwords or messages.
- Screenshots are processed in memory on the device and discarded. Nothing is saved or sent.
- It does not change settings, install apps or grant permissions.

**Data handling:** No data leaves the device through this service. The app has no account and no analytics.

**User control:** The user turns the service on in Android settings and off there. The home screen has a shortcut.

**Declared as an accessibility tool?** No. The service is declared with `isAccessibilityTool` unset (false). It is not designed to help people with disabilities.

**Demo video:** show the disclosure screen and Agree, the Android settings screen where the service is switched on, a covered person in another app, and the switch-off path. For ad cover (decision 0011), show the full cycle: cover, check, reveal if safe.

## 5. VPN service declaration form

**Core functionality:** a local DNS filter. The app uses `VpnService` to receive DNS lookups only. It blocks website names found in downloaded lists (adult, gambling, dating, malware, filter bypass) and rewrites search engines to their safe-search addresses. The rest of the traffic does not enter the tunnel.

**Why the VPN API is needed:** to filter DNS lookups of all apps on the device without root.

**Data handling:**

- The app does not collect, store or share browsing history.
- Allowed DNS lookups go, encrypted (DNS over HTTPS), to Cloudflare (`cloudflare-dns.com`) in place of the network's DNS. If Cloudflare cannot be reached, they go to Quad9 without its threat filter (`dns10.quad9.net`). The resolver sees the queried names and the device IP address. Cloudflare's and Quad9's own privacy policies apply to that traffic (decision 0028).
- Blocked names are answered on the device and are never sent to any resolver.
- The app sends no client subnet (ECS) with these lookups.
- The app downloads block lists from GitHub. GitHub sees the device IP address. No setting or identifier is sent.
- The app does not route traffic through its own servers. It has none.
- The app does not use the VPN to change ads, to insert ads, or to block ads in other apps in the `play` build.

**Foreground service and notification:** the filter runs as a foreground service of type `systemExempted` (decision 0028), with a notification. On Android 13 and later the app asks for the notification permission just before the VPN prompt. If the user refuses, the filter still runs.

**User control:** Stop on the home screen, or the VPN switch in Android settings. No PIN.

## 6. Data safety form

Superseded for submission by `docs/store/play-console.md`, section 5 (decision 0037). That file recommends declaring the DNS lookups as web browsing history. The table below is the earlier short answer.

| Question | Answer |
| --- | --- |
| Does the app collect or share user data? | No |
| Is data encrypted in transit? | Yes (HTTPS for list downloads, DNS over HTTPS for lookups) |
| Can users ask for data deletion? | Not applicable: no data is collected |
| Account required? | No |

Settings (whom to hide, mode, allowlist) stay on the device. Note on lookups: allowed DNS lookups reach Cloudflare, or Quad9 if Cloudflare is down, as DNS lookups reach the network's resolver without the app (decision 0028). Check whether the "No" in the first row still fits Play's definition of sharing before submitting.

## 7. Permissions and queries

| Item | Why |
| --- | --- |
| `INTERNET` | Download block lists. DoH lookups (VPN feature). |
| `ACCESS_NETWORK_STATE` | Check that the phone is online. Detect another active VPN. |
| `BIND_VPN_SERVICE` (VPN feature) | Local DNS filter. |
| `FOREGROUND_SERVICE`, `FOREGROUND_SERVICE_SYSTEM_EXEMPTED` (VPN feature) | Keep the filter alive with a notification (decision 0028). |
| `POST_NOTIFICATIONS` (VPN feature) | Show that notification on Android 13 and later. Optional: the filter runs without it. |
| `BIND_ACCESSIBILITY_SERVICE` (shield feature) | Screen shield. |
| `<queries>` launcher intent | Show launcher apps in the shield allowlist. The app does not request `QUERY_ALL_PACKAGES`. |

## 8. Store listing notes

- Say plainly in the description that the app uses a VPN (DNS only) and the Accessibility Service, and why.
- Say that the shield can make mistakes and may hide too much or miss someone.
- Do not claim to block ads in the `play` build.
