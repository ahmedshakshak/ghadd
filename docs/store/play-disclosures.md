# Google Play declarations: Ghadd: Gaze Guard

Texts for the Play Console forms. The in-app disclosure screens use the same words (`android/app/src/main/res/values*/strings.xml`, keys `disc_*`, `onb_shield_step_*`, `onb_shield_next`, `onb_shield_warning` and the Agree labels `onb_vpn_agree`, `onb_shield_agree`). Change both together. Decisions: `docs/decisions/0026-app-onboarding-and-settings.md`, `docs/decisions/0045-ux-redesign.md`.

Sections 1 to 3 are generated from the string files, so they match the app word for word. The screens group every fact under three headings: what it does, what it never does, how to turn it off (decision 0045). Rewording them needs a new Play demo video.

The model download on slow phones (decision 0057, amended 2026-12-20) changes sections 6 and 7 only. Sections 1 to 3 stay. The download sends no user data, and a new wording would need a new demo video. The privacy policy and About describe it.

The floating pause button (decision 0058) changes section 4 only. Sections 1 to 3 are unchanged: "Your taps pass through to the app below" is about the covers, and the button is Ghadd's own control.

Rules we keep:

- The app never sets `android:isAccessibilityTool`. It is not an accessibility tool.
- The disclosure screens come just before their system steps, each with an **Agree** button ("Agree and turn on", "Agree and open settings") and a **Not now** button. Agree opens the step at once.
- No permission is requested without an agreement on the matching screen. Home's "Turn on" shows the same screen first when the user has not agreed (decision 0040).
- The `play` build ships no ad-network lists (decision 0007).

## 1. In-app prominent disclosure: VPN (English)

Block harmful sites

Ghadd checks website names on your phone. It blocks adult, gambling and similar sites. It turns on safe search.

**What it does**

- Sets up a local VPN on your phone. Android shows a key icon.
- Only DNS lookups enter it: the website names your phone asks for. Other traffic does not.
- Checks each name against block lists stored on your phone. It blocks adult, gambling, dating, malware and filter-bypass sites.
- Sends allowed lookups, encrypted, to Cloudflare (1.1.1.1), and also to Quad9 (9.9.9.10) when Cloudflare is slow or down. You can choose your own DNS-over-HTTPS server instead. Then Cloudflare and Quad9 get only your server's name and the lookups it does not answer. These servers see the names and your IP address. Blocked names never leave your phone.
- Downloads new block lists from GitHub. GitHub sees your IP address. No setting or identifier is sent.

**What it never does**

- Read pages, messages or passwords.
- Keep or share the sites you visit. Ghadd has no server and no account.

**How to turn it off**

- On Home, tap Pause next to Site filter. Or switch off the VPN in Android settings. There is no PIN.

Buttons: "Agree and turn on" and "Not now".

## 2. In-app prominent disclosure: Accessibility (English)

Hide people on your screen

Next, Android settings open. Do this:

1. Tap Ghadd
2. Switch it on
3. Tap Allow

Android warns that Ghadd can see your screen. That is normal for this kind of app.

**What it does**

- Uses Android's Accessibility Service. You turn it on yourself.
- Takes screenshots when the screen changes, and once a second during some covered ads. Never more than three a second. Each one is checked in memory, then thrown away.
- Reads screen labels and class names, such as Close, Skip and Sponsored.
- Finds people on your phone only, then blurs or covers them. Your taps pass through to the app below.
- It is not perfect. It can hide too much or miss someone.
- One exception: if "Help improve detection" is on in Settings, it keeps the last minute of screenshots, screen text and detection notes on your phone. Passwords are left out.
- "Report a miss" saves that minute as a report. A report leaves your phone only if you share it. Reports are deleted after 24 hours.

**What it never does**

- Send screenshots, screen text or app use by itself. Without "Help improve detection", it saves none of them.
- Record what you type, or collect passwords or messages.
- Tap, type or act for you.

**How to turn it off**

- On Home, tap Pause next to Screen shield. To switch it off, open Android Settings, then Accessibility, then Ghadd. There is no PIN.

Buttons: "Agree and open settings" and "Not now".

## 3. Arabic versions (same screens, `values-ar`)

### VPN

حجب المواقع الضارة

يفحص غضّ أسماء المواقع على هاتفك، ويحجب المواقع الإباحية ومواقع القمار وما شابهها، ويفعّل البحث الآمن.

**ما يفعله**

- يُنشئ شبكة VPN محلية، أي داخل هاتفك فقط. ولهذا يعرض أندرويد رمز مفتاح أعلى الشاشة.
- لا يمرّ بها إلا أسماء المواقع التي يطلبها هاتفك (طلبات DNS). أما بقية بياناتك فلا تمرّ بها.
- يقارن كل اسم بقوائم حجب محفوظة على هاتفك، ويحجب المواقع الإباحية ومواقع القمار والمواعدة والبرمجيات الخبيثة وتجاوز الحجب.
- أسماء المواقع المحجوبة لا تغادر هاتفك أبدًا. أما الطلبات المسموح بها فتُرسَل مشفّرةً إلى Cloudflare (‏1.1.1.1)، وإلى Quad9 (‏9.9.9.10) أيضًا إذا كان Cloudflare بطيئًا أو معطّلًا. ويمكنك اختيار خادم DNS عبر HTTPS خاص بك بدلًا منهما، وحينها لا يصل إليهما إلا اسم خادمك والطلبات التي لا يجيب عنها. وترى هذه الخوادم أسماء المواقع وعنوان IP الخاص بك.
- يُنزّل قوائم الحجب الجديدة من GitHub، ويرى GitHub عنوان IP الخاص بك. ولا يُرسَل أي إعداد أو معرِّف.

**ما لا يفعله أبدًا**

- قراءة الصفحات أو الرسائل أو كلمات المرور.
- الاحتفاظ بالمواقع التي زرتها أو مشاركتها. ليس لغضّ خادم ولا حساب.

**طريقة إيقافه**

- من الصفحة الرئيسية: الضغط على «إيقاف مؤقت» بجانب «حجب المواقع»، أو إيقاف شبكة VPN من إعدادات الهاتف. ولا يطلب غضّ رمز PIN للإيقاف.

الأزرار: «الموافقة والتشغيل» و«ليس الآن».

### Accessibility

إخفاء الأشخاص على شاشتك

الخطوات في إعدادات الهاتف:

1. الضغط على «غضّ»
2. تفعيل المفتاح
3. الضغط على «سماح»

سيُنبّه أندرويد إلى أن غضّ يستطيع رؤية شاشتك، وهذا تنبيه عادي لهذا النوع من التطبيقات.

**ما يفعله**

- يستخدم خدمة «إمكانية الوصول» في أندرويد، ولا تعمل إلا إذا فعّلتها بنفسك.
- يلتقط لقطات للشاشة عندما تتغيّر، ومرةً كل ثانية أثناء بعض الإعلانات المغطّاة، بحد أقصى ثلاث لقطات في الثانية. وتُفحص كل لقطة في الذاكرة المؤقتة، ثم تُحذف.
- يقرأ نصوص الأزرار والعناصر على الشاشة، مثل «إغلاق» و«تخطّي» و«مُموَّل»، والاسم البرمجي لنوع كل عنصر.
- يجري اكتشاف الأشخاص داخل هاتفك فقط، ثم يموّههم غضّ أو يغطّيهم. وتمرّ لمساتك عبر الغطاء إلى التطبيق الذي تحته.
- ليس كاملًا، فقد يُخفي أكثر من اللازم أو يفوته أحد.
- استثناء واحد: إذا فُعّل خيار «المساعدة في تحسين الكشف» في الإعدادات، يحتفظ على هاتفك بآخر دقيقة من لقطات الشاشة ونصوصها وملاحظات الكشف، دون كلمات المرور.
- زر «الإبلاغ عن خطأ» يحفظ تلك الدقيقة في تقرير. ولا يغادر التقرير هاتفك إلا إذا شاركته. وتُحذف التقارير بعد 24 ساعة.

**ما لا يفعله أبدًا**

- إرسال لقطات الشاشة أو نصوصها أو بيانات استخدام التطبيقات من تلقاء نفسه. ومن دون «المساعدة في تحسين الكشف» لا يحفظ أيًّا منها.
- تسجيل ما يُكتب، أو جمع كلمات المرور أو الرسائل.
- الضغط أو الكتابة أو التصرّف نيابةً عنك.

**طريقة إيقافه**

- من الصفحة الرئيسية: الضغط على «إيقاف مؤقت» بجانب «ستر الشاشة». ولإيقافه تمامًا: فتح إعدادات الهاتف، ثم «إمكانية الوصول» (أو «تسهيل الاستخدام»)، ثم «غضّ». ولا يطلب غضّ رمز PIN للإيقاف.

الأزرار: «الموافقة وفتح الإعدادات» و«ليس الآن».


## 4. Accessibility API declaration form

**Core functionality that needs the API (short description):**

Ghadd: Gaze Guard helps Muslims lower their gaze. The screen shield uses the Accessibility Service to take screenshots of the screen (`AccessibilityService.takeScreenshot`), find people in them with an on-device model, and draw an overlay that blurs or covers those people. It reads the labels and class names of on-screen elements (for example Close, Skip, Sponsored) to decide when to check sooner, to cover a Sponsored post in a feed while it checks that post for people, and to leave a gap over a Close button so the user can close an ad. It covers a full-screen ad while it checks the ad for people, and keeps it covered if a person in it needs hiding. The user can also turn off the checks during normal scrolling; the shield then still checks full-screen ads, Sponsored posts and the start of Reels and Shorts for people. While an ad is covered, the screenshot is also searched for the ad's close button (X). It also draws a small floating button, in the same kind of overlay. The user taps it to pause the shield for 15 minutes, or to turn the shield back on. The button acts on Ghadd only, and Settings can switch it off. The service performs no actions: it never taps, scrolls, types or sends Back or Home.

**Why the API is needed:** Android offers no other way to see other apps' screens without asking for screen recording consent in every session. The overlay must sit above other apps.

- The user can switch parts of the shield off in Settings → Screen shield → Advanced (decision 0047): hiding people while scrolling, covering full-screen ads, and covering first on Sponsored posts or at the start of Reels and Shorts. All are on by default. The hole over an ad's X and the corner peek are always on.
- "Hide people while scrolling" off stops the checks during normal scrolling (decision 0059). The shield still checks people in full-screen ads, Reels and Shorts, and Sponsored posts. Person hiding cannot be switched off completely. The full text is in `docs/store/play-console.md`, section 3.
- Android 11 to 13 can only take screenshots of the whole display, which show Ghadd's own cover. There the shield lifts its cover over a full-screen ad for about a twentieth of a second, takes one screenshot, and covers it again; at most twice per ad (decision 0060). The ad may flash for that moment.

**What the service does not do:**

- It never taps, scrolls, types or performs any action, and it never acts on its own. It does not send Back or Home. Touches pass through the covers to the app below. Only Ghadd's own small pause button takes the touches on itself (decision 0058). The user closes ads with the ad's own close button (through the cut-out or a corner peek) or with Android's own Back.
- It does not record or store what the user types, and never reads password fields.
- Screenshots are processed in memory on the device and discarded. The only exception is the optional "Help improve detection" switch (decision 0046): while it is on, the last minute of scaled-down screenshots, screen text and detection notes stays in private storage for a report. Nothing is sent by the app.
- It does not change settings, install apps or grant permissions.

**Data handling:** No data leaves the device through this service by itself. A debug report leaves it only when the user sends it by email or shares it through Android's share sheet. The app has no account and no analytics.

**User control:** The user turns the service on in Android settings and off there. Home has a Pause button for the screen shield (15 minutes, 1 hour, a custom time, or until the user turns it back on). Its pause sheet links to Android's accessibility settings. A floating pause button, on by default, pauses the shield for 15 minutes with one tap and turns it back on with the next. The user can drag it to an X to hide it, or switch it off in Settings (decision 0058).

**Declared as an accessibility tool?** No. The service is declared with `isAccessibilityTool` unset (false). It is not designed to help people with disabilities.

**Demo video:** show the disclosure screen and Agree, the Android settings screen where the service is switched on, a covered person in another app, and the switch-off path. For ad cover (decisions 0011, 0014), show the full cycle: cover, check, reveal if safe; and an ad with a person to hide that stays covered until it ends, with the Close button gap and the user closing the ad with its own button.

## 5. VPN service declaration form

**Core functionality:** a local DNS filter. The app uses `VpnService` to receive DNS lookups only. It blocks website names found in downloaded lists (adult, gambling, dating, malware, filter bypass) and rewrites search engines to their safe-search addresses. The rest of the traffic does not enter the tunnel.

**Why the VPN API is needed:** to filter DNS lookups of all apps on the device without root.

**Data handling:**

- The app does not collect, store or share browsing history.
- Allowed DNS lookups go, encrypted (DNS over HTTPS), to Cloudflare (`cloudflare-dns.com`) in place of the network's DNS. They also go to Quad9 without its threat filter (`dns10.quad9.net`) when Cloudflare is slow or down. Both resolvers see the queried names and the device IP address. Cloudflare's and Quad9's own privacy policies apply to that traffic (decision 0028).
- The user can choose their own DNS-over-HTTPS server in Settings instead (decision 0048). Allowed lookups then go, encrypted, to that server. Cloudflare and Quad9 then get only that server's name and the lookups it does not answer. The app offers no list of servers.
- Blocked names are answered on the device and are never sent to any resolver.
- The app sends no client subnet (ECS) with these lookups.
- The app downloads block lists from GitHub. GitHub sees the device IP address. No setting or identifier is sent.
- The app does not route traffic through its own servers. It has none.
- The app does not use the VPN to change ads, to insert ads, or to block ads in other apps in the `play` build.

**Foreground service and notification:** the filter runs as a foreground service of type `systemExempted` (decision 0028), with a notification. On Android 13 and later the app asks for the notification permission just before the VPN prompt. If the user refuses, the filter still runs.

**User control:** Pause next to Site filter on Home (15 minutes, 1 hour, a custom time, or until the user turns it back on), or the VPN switch in Android settings. No PIN.

## 6. Data safety form

**Not used (Ahmed, 2026-12-17).** The data safety form declares the DNS lookups, because the "No" answer rests on a reading of Play's exemptions that Google has not confirmed. Do not copy this table.

Superseded for submission by `docs/store/play-console.md`, section 5 (decision 0037). That file recommends declaring the DNS lookups as web browsing history, and the optional debug reports of decision 0046. The table below is the earlier short answer.

| Question | Answer |
| --- | --- |
| Does the app collect or share user data? | No |
| Is data encrypted in transit? | Yes (HTTPS for list and model downloads, DNS over HTTPS for lookups) |
| Can users ask for data deletion? | Not applicable: no data is collected |
| Account required? | No |

Settings (who to hide, how the shield hides, the apps each part ignores) stay on the device. Note on lookups: allowed DNS lookups reach Cloudflare, and also Quad9 when Cloudflare is slow or down, or a DNS-over-HTTPS server the user chooses, as DNS lookups reach the network's resolver without the app (decisions 0028, 0048). Check whether the "No" in the first row still fits Play's definition of sharing before submitting.

## 7. Permissions and queries

| Item | Why |
| --- | --- |
| `INTERNET` | Download block lists. On slow phones, download one model file for the shield (decision 0057). DoH lookups (VPN feature). |
| `ACCESS_NETWORK_STATE` | Check that the phone is online. Check that the model download runs on Wi-Fi only. Detect another active VPN. |
| `BIND_VPN_SERVICE` (VPN feature) | Local DNS filter. |
| `FOREGROUND_SERVICE`, `FOREGROUND_SERVICE_SYSTEM_EXEMPTED` (VPN feature) | Keep the filter alive with a notification (decision 0028). |
| `POST_NOTIFICATIONS` (VPN feature) | Show that notification on Android 13 and later. Optional: the filter runs without it. |
| `BIND_ACCESSIBILITY_SERVICE` (shield feature) | Screen shield. |
| `<queries>` launcher intent | Show launcher apps in "Apps the shield ignores". The app does not request `QUERY_ALL_PACKAGES`. |

## 8. Store listing notes

- Say plainly in the description that the app uses a VPN (DNS only) and the Accessibility Service, and why.
- Say that the shield can make mistakes and may hide too much or miss someone.
- Do not claim to block ads in the `play` build.
