# Privacy policy: Ghadd: Gaze Guard

Draft for hosting. Plain language, English then Arabic. Host it at a stable public URL (see the release checklist) and link it in the app, the Play listing and the F-Droid metadata. Replace `<DATE>` and `<CONTACT EMAIL>` before you publish. Keep it in step with `docs/store/play-console.md`, section 5.

---

## English

**Ghadd: Gaze Guard. Privacy policy.**
Last updated: `<DATE>`

**Short version.** Ghadd has no server, no account, no ads and no analytics. The developer receives no data from your phone, unless you choose to send a report. Your settings stay on your phone. Two things use the network: block-list downloads and encrypted DNS lookups. Both are explained below.

**Who we are.** Ghadd is free software (AGPL-3.0) by Ahmed Shakshak. Source code: https://github.com/ahmedshakshak/ghadd. Contact: `<CONTACT EMAIL>`.

### What Ghadd does on your phone

- **Site filter.** Ghadd sets up a local VPN on your phone. Only DNS lookups enter it. A DNS lookup is the question your phone asks to turn a website name into an address. Ghadd compares each name with block lists stored on your phone. It blocks the names on the lists and turns on safe search. It does not read pages, messages or passwords. This VPN does not hide your IP address and is not a privacy VPN.
- **Screen shield.** Ghadd uses Android's Accessibility Service. It takes screenshots of your screen, up to three per second and only when the screen changes. A model on your phone finds people in them. Ghadd then blurs or covers those people. It also reads the names and labels of on-screen elements (for example Close, Skip, Sponsored) and the name of the app in front. Each screenshot is checked in memory and thrown away, unless you switch on "Help improve detection" (see below). Ghadd never sends screenshots or screen text by itself. The shield never taps, types or acts in other apps. It does not record what you type.

### Reports you choose to send (optional)

- "Help improve detection: keep the last minute for reports" is a switch in Settings. It is off unless you switch it on. Test versions of the app, shared for testing, have it on at first.
- While it is on, Ghadd keeps the last minute in its private storage on your phone: small copies of the screenshots it checked, the same pictures with the boxes it found, the text on the screen, and detection notes. The notes name the app in front, the people found, the model's answers and the time each step took. A report also names the app version, the phone model and the Android version.
- Password fields are never read. Older parts of the minute are deleted as new ones come.
- "Report a miss" saves that minute as a report, with a note if you write one. Ghadd keeps at most 20 reports and deletes each one after 24 hours.
- Switching it off deletes the minute and every report at once.
- A report leaves your phone only when you tap Share and choose an app or a person. Ghadd sends nothing by itself.
- If you send a report to the developer, the developer uses it only to find and fix detection mistakes. It is deleted when it is no longer needed, or when you ask by email.

### What leaves your phone

1. **DNS lookups.** Lookups for names that are not blocked go, encrypted (DNS over HTTPS), to Cloudflare's public DNS (`cloudflare-dns.com`). When Cloudflare is slow or down, they also go to Quad9's public DNS (`dns10.quad9.net`). These resolvers see the website names you look up and your IP address, as your network's own DNS server did before. Their own privacy policies apply: https://developers.cloudflare.com/1.1.1.1/privacy/public-dns-resolver/ and https://quad9.net/privacy/policy/. Ghadd sends no client subnet. Blocked names are answered on your phone and are never sent.

   **Your own DNS server (optional).** In Settings, Site filter, DNS server, you can choose a DNS-over-HTTPS server instead. Then allowed lookups go, encrypted, to that server. It sees the website names you look up and your IP address. Its own privacy policy applies. Cloudflare and Quad9 then get only two things. They get your server's name, so Ghadd can reach it, unless you enter an IP address. They also get the lookups your server does not answer. Before Ghadd saves the server, it sends the server one test lookup for `example.com`.
2. **Block-list downloads.** Ghadd downloads updated block lists from GitHub (releases of `ahmedshakshak/ghadd`). GitHub sees your IP address and the app's User-Agent, as any website would. Ghadd sends no identifier, account or setting. GitHub's privacy statement applies.
3. **Reports you share.** Only when you tap Share on a report (see above). It goes to the app or person you choose, through Android's share sheet.

Nothing else leaves your phone.

### What Ghadd stores on your phone

Your settings (who to hide, how the shield hides, the apps each part ignores, list choices) and the downloaded block lists. While "Help improve detection" is on, also the last minute and your saved reports (see above). The detection models come inside the app. They stay on your phone. Uninstalling Ghadd deletes them. Backups are switched off for the app.

### What we collect

Nothing, unless you send a report. The developer runs no server and receives no data, no crash reports and no analytics. A report you send yourself is the only data the developer can hold. To have it deleted, write to `<CONTACT EMAIL>`. To delete the data held on your phone, switch off "Help improve detection", or uninstall the app.

### Children

Ghadd is for adults. It is not designed for children and does not knowingly collect any data about anyone.

### Control

- Pause the site filter with Pause on Home, or turn off the VPN in Android settings.
- Pause or turn off the shield in Android Settings, Accessibility, Ghadd.
- You can refuse either permission during setup. The app works with the other layer only.
- Switch off "Help improve detection" in Settings to delete the last minute and every report.

### Changes

If this policy changes, the new version will be here with a new date, and the change is listed in the release notes.

---

## العربية

**غضّ: حارس البصر. سياسة الخصوصية.**
آخر تحديث: `<DATE>`

**باختصار.** ليس لغضّ خادم ولا حساب ولا إعلانات ولا تحليلات. لا يستلم المطوّر أي بيانات من هاتفك، إلا إذا اخترت أن ترسل تقريرًا. وتبقى إعداداتك على هاتفك. شيئان فقط يستخدمان الشبكة: تنزيل قوائم الحجب، واستعلامات DNS المشفّرة. وشرحهما أدناه.

**من نحن.** غضّ برنامج حر (AGPL-3.0) من تطوير أحمد شكشك. الشيفرة: https://github.com/ahmedshakshak/ghadd. للتواصل: `<CONTACT EMAIL>`.

### ماذا يفعل غضّ على هاتفك

- **مرشّح المواقع.** ينشئ غضّ شبكة VPN محلية على هاتفك. لا يدخلها إلا استعلامات DNS. استعلام DNS هو السؤال الذي يرسله هاتفك ليحوّل اسم الموقع إلى عنوان. يقارن غضّ كل اسم بقوائم حجب محفوظة على هاتفك، ويحجب الأسماء الموجودة فيها، ويفعّل البحث الآمن. ولا يقرأ الصفحات ولا الرسائل ولا كلمات المرور. هذه الـVPN لا تُخفي عنوان IP الخاص بك، وليست VPN للخصوصية.
- **درع الشاشة.** يستخدم غضّ خدمة إمكانية الوصول في أندرويد. يلتقط صورًا لشاشتك، حتى ثلاث صور في الثانية، وفقط عندما تتغيّر الشاشة. ويجد نموذجٌ على هاتفك الأشخاص فيها، ثم يموّههم غضّ أو يغطّيهم. ويقرأ كذلك أسماء عناصر الشاشة وتسمياتها (مثل «إغلاق» و«تخطّي» و«ممول») واسم التطبيق الظاهر أمامك. تُفحص كل صورة في الذاكرة ثم تُتلف، إلا إذا فعّلت «ساعد في تحسين الكشف» (انظر أدناه). ولا يرسل غضّ صور الشاشة ولا نصوصها من تلقاء نفسه أبدًا. ولا ينقر الدرع ولا يكتب ولا يتصرف في التطبيقات الأخرى. ولا يسجّل ما تكتبه.

### تقارير تختار أن ترسلها (اختياري)

- «ساعد في تحسين الكشف: احتفظ بآخر دقيقة للتقارير» مفتاح في الإعدادات. وهو متوقف إلا إذا فعّلته. أما النسخ التجريبية من التطبيق، التي تُشارَك للاختبار، فيكون مفعّلًا فيها في البداية.
- ما دام مفعّلًا، يحتفظ غضّ بآخر دقيقة في مساحته الخاصة على هاتفك: نسخ صغيرة من صور الشاشة التي فحصها، والصور نفسها مع الإطارات التي وجدها، ونصوص الشاشة، وملاحظات الكشف. تذكر الملاحظات التطبيق الظاهر أمامك، والأشخاص الذين وُجدوا، وإجابات النموذج، والوقت الذي استغرقته كل خطوة. ويذكر التقرير أيضًا إصدار التطبيق وطراز الهاتف وإصدار أندرويد.
- لا تُقرأ حقول كلمات المرور أبدًا. وتُحذف الأجزاء الأقدم من الدقيقة كلما جاءت أجزاء جديدة.
- زر «أبلغ عن خطأ» يحفظ تلك الدقيقة في تقرير، مع ملاحظة إن كتبتها. يحتفظ غضّ بعشرين تقريرًا على الأكثر، ويحذف كل تقرير بعد 24 ساعة.
- إيقاف المفتاح يحذف الدقيقة وكل التقارير فورًا.
- لا يغادر التقرير هاتفك إلا عندما تضغط «مشاركة» وتختار تطبيقًا أو شخصًا. ولا يرسل غضّ شيئًا من تلقاء نفسه.
- إذا أرسلت تقريرًا إلى المطوّر، فلا يستخدمه إلا لإيجاد أخطاء الكشف وإصلاحها. ويُحذف حين لا تعود إليه حاجة، أو حين تطلب ذلك بالبريد الإلكتروني.

### ما الذي يغادر هاتفك

1. **استعلامات DNS.** تُرسَل الاستعلامات عن الأسماء غير المحجوبة مشفّرة (DNS عبر HTTPS) إلى خادم DNS العام من Cloudflare (`cloudflare-dns.com`). وتُرسَل أيضًا إلى خادم Quad9 العام (`dns10.quad9.net`) عندما يكون Cloudflare بطيئًا أو متعطّلًا. يرى هذان الخادمان أسماء المواقع التي تبحث عنها وعنوان IP الخاص بك، كما كان يراها خادم DNS في شبكتك من قبل. وتسري سياسة الخصوصية الخاصة بكل منهما: https://developers.cloudflare.com/1.1.1.1/privacy/public-dns-resolver/ و https://quad9.net/privacy/policy/. لا يرسل غضّ شبكة العميل الفرعية. أما الأسماء المحجوبة فيُجاب عنها على هاتفك ولا تُرسَل أبدًا.

   **خادم DNS الخاص بك (اختياري).** يمكنك أن تختار بدلًا من ذلك خادم DNS عبر HTTPS، من الإعدادات، ثم مرشّح المواقع، ثم خادم DNS. وحينها تُرسَل الاستعلامات المسموح بها مشفّرة إلى ذلك الخادم. وهو يرى أسماء المواقع التي تبحث عنها وعنوان IP الخاص بك. وتسري عليه سياسة الخصوصية الخاصة به. ولا يصل إلى Cloudflare و Quad9 حينها إلا أمران. الأول اسم خادمك، ليصل إليه غضّ، إلا إذا أدخلت عنوان IP. والثاني الاستعلامات التي لا يجيب عنها خادمك. وقبل أن يحفظ غضّ الخادم، يرسل إليه استعلام اختبار واحدًا عن `example.com`.
2. **تنزيل قوائم الحجب.** ينزّل غضّ قوائم الحجب المحدّثة من GitHub (إصدارات المستودع `ahmedshakshak/ghadd`). يرى GitHub عنوان IP الخاص بك واسم التطبيق في ترويسة User-Agent، كأي موقع آخر. ولا يرسل غضّ أي معرّف أو حساب أو إعداد. وتسري سياسة الخصوصية في GitHub.
3. **التقارير التي تشاركها.** فقط عندما تضغط «مشاركة» على تقرير (انظر أعلاه). ويذهب إلى التطبيق أو الشخص الذي تختاره، عبر قائمة المشاركة في أندرويد.

لا يغادر هاتفك شيء آخر.

### ماذا يخزّن غضّ على هاتفك

إعداداتك (من تُخفي، والوضع، وقائمة الاستثناء، واختيارات القوائم) وقوائم الحجب المنزّلة. وما دام «ساعد في تحسين الكشف» مفعّلًا، يخزّن أيضًا آخر دقيقة وتقاريرك المحفوظة (انظر أعلاه). أما نماذج الكشف فتأتي داخل التطبيق. وتبقى كلها على هاتفك. وحذف التطبيق يحذفها. والنسخ الاحتياطي معطّل للتطبيق.

### ماذا نجمع

لا شيء، إلا إذا أرسلت تقريرًا. لا يشغّل المطوّر خادمًا، ولا يستلم بيانات ولا تقارير أعطال ولا تحليلات. والتقرير الذي ترسله بنفسك هو البيانات الوحيدة التي قد يحتفظ بها المطوّر. ولحذفه، راسل `<CONTACT EMAIL>`. ولحذف البيانات الموجودة على هاتفك، أوقف «ساعد في تحسين الكشف»، أو احذف التطبيق.

### الأطفال

غضّ للبالغين. لم يُصمَّم للأطفال، ولا يجمع عمدًا أي بيانات عن أحد.

### التحكم

- أوقف مرشّح المواقع بزر «إيقاف»، أو أوقف VPN من إعدادات أندرويد.
- أوقف الدرع مؤقتًا أو أطفئه من إعدادات أندرويد، ثم إمكانية الوصول، ثم غضّ.
- يمكنك رفض أي من الإذنين أثناء الإعداد. ويعمل التطبيق بالطبقة الأخرى وحدها.
- أوقف «ساعد في تحسين الكشف» من الإعدادات لتحذف آخر دقيقة وكل التقارير.

### التغييرات

إذا تغيّرت هذه السياسة فستُنشر النسخة الجديدة هنا بتاريخ جديد، ويُذكر التغيير في ملاحظات الإصدار.
