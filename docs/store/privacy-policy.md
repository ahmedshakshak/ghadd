# Privacy policy: Ghadd: Gaze Guard

Draft for hosting. Plain language, English then Arabic. Host it at a stable public URL (see the release checklist) and link it in the app, the Play listing and the F-Droid metadata. Replace `<DATE>` and `<CONTACT EMAIL>` before you publish. Keep it in step with `docs/store/play-console.md`, section 5.

---

## English

**Ghadd: Gaze Guard. Privacy policy.**
Last updated: `<DATE>`

**Short version.** Ghadd has no server, no account, no ads and no analytics. The developer receives no data from your phone. Your settings stay on your phone. Two things use the network: block-list downloads and encrypted DNS lookups. Both are explained below.

**Who we are.** Ghadd is free software (AGPL-3.0) by Ahmed Shakshak. Source code: https://github.com/ahmedshakshak/ghadd. Contact: `<CONTACT EMAIL>`.

### What Ghadd does on your phone

- **Site filter.** Ghadd sets up a local VPN on your phone. Only DNS lookups enter it. A DNS lookup is the question your phone asks to turn a website name into an address. Ghadd compares each name with block lists stored on your phone. It blocks the names on the lists and turns on safe search. It does not read pages, messages or passwords. This VPN does not hide your IP address and is not a privacy VPN.
- **Screen shield.** Ghadd uses Android's Accessibility Service. It takes screenshots of your screen, up to three per second and only when the screen changes. A model on your phone finds people in them. Ghadd then blurs or covers those people. It also reads the names and labels of on-screen elements (for example Close, Skip, Sponsored) and the name of the app in front. Each screenshot is checked in memory and thrown away. Screenshots and screen text are never saved or sent. The shield never taps, types or acts in other apps. It does not record what you type.

### What leaves your phone

1. **DNS lookups.** Lookups for names that are not blocked go, encrypted (DNS over HTTPS), to Cloudflare's public DNS (`cloudflare-dns.com`). If Cloudflare cannot be reached, they go to Quad9's public DNS (`dns10.quad9.net`). These resolvers see the website names you look up and your IP address, as your network's own DNS server did before. Their own privacy policies apply: https://developers.cloudflare.com/1.1.1.1/privacy/public-dns-resolver/ and https://quad9.net/privacy/policy/. Ghadd sends no client subnet. Blocked names are answered on your phone and are never sent.
2. **Block-list downloads.** Ghadd downloads updated block lists from GitHub (releases of `ahmedshakshak/ghadd`). GitHub sees your IP address and the app's User-Agent, as any website would. Ghadd sends no identifier, account or setting. GitHub's privacy statement applies.

Nothing else leaves your phone.

### What Ghadd stores on your phone

Your settings (who to hide, how the shield hides, the apps each part ignores, list choices) and the downloaded block lists. The detection models come inside the app. They stay on your phone. Uninstalling Ghadd deletes them. Backups are switched off for the app.

### What we collect

Nothing. The developer runs no server and receives no data, no crash reports and no analytics. Because the developer holds no data about you, there is nothing to access, correct or delete on the developer's side. To delete the data held on your phone, uninstall the app.

### Children

Ghadd is for adults. It is not designed for children and does not knowingly collect any data about anyone.

### Control

- Pause the site filter with Pause on Home, or turn off the VPN in Android settings.
- Pause or turn off the shield in Android Settings, Accessibility, Ghadd.
- You can refuse either permission during setup. The app works with the other layer only.

### Changes

If this policy changes, the new version will be here with a new date, and the change is listed in the release notes.

---

## العربية

**غضّ: حارس البصر. سياسة الخصوصية.**
آخر تحديث: `<DATE>`

**باختصار.** ليس لغضّ خادم ولا حساب ولا إعلانات ولا تحليلات. لا يستلم المطوّر أي بيانات من هاتفك. وتبقى إعداداتك على هاتفك. شيئان فقط يستخدمان الشبكة: تنزيل قوائم الحجب، واستعلامات DNS المشفّرة. وشرحهما أدناه.

**من نحن.** غضّ برنامج حر (AGPL-3.0) من تطوير أحمد شكشك. الشيفرة: https://github.com/ahmedshakshak/ghadd. للتواصل: `<CONTACT EMAIL>`.

### ماذا يفعل غضّ على هاتفك

- **مرشّح المواقع.** ينشئ غضّ شبكة VPN محلية على هاتفك. لا يدخلها إلا استعلامات DNS. استعلام DNS هو السؤال الذي يرسله هاتفك ليحوّل اسم الموقع إلى عنوان. يقارن غضّ كل اسم بقوائم حجب محفوظة على هاتفك، ويحجب الأسماء الموجودة فيها، ويفعّل البحث الآمن. ولا يقرأ الصفحات ولا الرسائل ولا كلمات المرور. هذه الـVPN لا تُخفي عنوان IP الخاص بك، وليست VPN للخصوصية.
- **درع الشاشة.** يستخدم غضّ خدمة إمكانية الوصول في أندرويد. يلتقط صورًا لشاشتك، حتى ثلاث صور في الثانية، وفقط عندما تتغيّر الشاشة. ويجد نموذجٌ على هاتفك الأشخاص فيها، ثم يموّههم غضّ أو يغطّيهم. ويقرأ كذلك أسماء عناصر الشاشة وتسمياتها (مثل «إغلاق» و«تخطّي» و«ممول») واسم التطبيق الظاهر أمامك. تُفحص كل صورة في الذاكرة ثم تُتلف. لا تُحفظ صور الشاشة ولا نصوصها ولا تُرسَل أبدًا. ولا ينقر الدرع ولا يكتب ولا يتصرف في التطبيقات الأخرى. ولا يسجّل ما تكتبه.

### ما الذي يغادر هاتفك

1. **استعلامات DNS.** تُرسَل الاستعلامات عن الأسماء غير المحجوبة مشفّرة (DNS عبر HTTPS) إلى خادم DNS العام من Cloudflare (`cloudflare-dns.com`). وإذا تعذّر الوصول إليه فإلى خادم Quad9 العام (`dns10.quad9.net`). يرى هذان الخادمان أسماء المواقع التي تبحث عنها وعنوان IP الخاص بك، كما كان يراها خادم DNS في شبكتك من قبل. وتسري سياسة الخصوصية الخاصة بكل منهما: https://developers.cloudflare.com/1.1.1.1/privacy/public-dns-resolver/ و https://quad9.net/privacy/policy/. لا يرسل غضّ شبكة العميل الفرعية. أما الأسماء المحجوبة فيُجاب عنها على هاتفك ولا تُرسَل أبدًا.
2. **تنزيل قوائم الحجب.** ينزّل غضّ قوائم الحجب المحدّثة من GitHub (إصدارات المستودع `ahmedshakshak/ghadd`). يرى GitHub عنوان IP الخاص بك واسم التطبيق في ترويسة User-Agent، كأي موقع آخر. ولا يرسل غضّ أي معرّف أو حساب أو إعداد. وتسري سياسة الخصوصية في GitHub.

لا يغادر هاتفك شيء آخر.

### ماذا يخزّن غضّ على هاتفك

إعداداتك (من تُخفي، والوضع، وقائمة الاستثناء، واختيارات القوائم) وقوائم الحجب المنزّلة. أما نماذج الكشف فتأتي داخل التطبيق. وتبقى كلها على هاتفك. وحذف التطبيق يحذفها. والنسخ الاحتياطي معطّل للتطبيق.

### ماذا نجمع

لا شيء. لا يشغّل المطوّر خادمًا، ولا يستلم بيانات ولا تقارير أعطال ولا تحليلات. ولأن المطوّر لا يحتفظ بأي بيانات عنك، فلا يوجد ما يُطلَب الاطلاع عليه أو تصحيحه أو حذفه لدى المطوّر. ولحذف البيانات الموجودة على هاتفك، احذف التطبيق.

### الأطفال

غضّ للبالغين. لم يُصمَّم للأطفال، ولا يجمع عمدًا أي بيانات عن أحد.

### التحكم

- أوقف مرشّح المواقع بزر «إيقاف»، أو أوقف VPN من إعدادات أندرويد.
- أوقف الدرع مؤقتًا أو أطفئه من إعدادات أندرويد، ثم إمكانية الوصول، ثم غضّ.
- يمكنك رفض أي من الإذنين أثناء الإعداد. ويعمل التطبيق بالطبقة الأخرى وحدها.

### التغييرات

إذا تغيّرت هذه السياسة فستُنشر النسخة الجديدة هنا بتاريخ جديد، ويُذكر التغيير في ملاحظات الإصدار.
