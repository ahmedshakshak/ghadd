# Privacy policy: Ghadd: Gaze Guard

<!-- Hosting: tools/site/build_site.py renders this file to <https://ahmedshakshak.github.io/ghadd/privacy/>. See docs/store/release-checklist.md, section C. Keep it in step with docs/store/play-console.md, section 5. -->

---

## English

**Ghadd: Gaze Guard. Privacy policy.**
Last updated: 23 December 2026

**Short version.** Ghadd has no server, no account, no ads and no analytics. The developer receives no data from your phone, unless you choose to send a report. Your settings stay on your phone, unless you send a report. Three things use the network: block-list downloads, on slow phones one model download, and encrypted DNS lookups. All are explained below.

**Who we are.** Ghadd is free software (AGPL-3.0) by Ahmed Shakshak. Source code: <https://github.com/ahmedshakshak/ghadd>. Contact: ghadd.support@gmail.com.

### What Ghadd does on your phone

- **Site filter.** Ghadd sets up a local VPN on your phone. Only DNS lookups enter it. A DNS lookup is the question your phone asks to turn a website name into an address. Ghadd compares each name with block lists stored on your phone. It blocks the names on the lists and turns on safe search. It does not read pages, messages or passwords. This VPN does not hide your IP address and is not a privacy VPN.
- **Screen shield.** Ghadd uses Android's Accessibility Service. It takes screenshots when the screen changes, and once a second during some covered ads. It never takes more than three a second. A model on your phone finds people in them. Ghadd then blurs or covers those people. It also reads the names and labels of on-screen elements (for example Close, Skip, Sponsored) and the name of the app in front. Each screenshot is checked in memory and thrown away, unless you switch on "Help improve detection" (see below). Ghadd never sends screenshots or screen text by itself. The shield never taps, types or acts in other apps. It does not record what you type.

### Reports you choose to send (optional)

- "Help improve detection: keep the last minute for reports" is a switch in Settings. It is off unless you switch it on. Test versions of the app, shared for testing, have it on at first.
- While it is on, Ghadd keeps the last minute in its private storage on your phone: small copies of the screenshots it checked, the same pictures with the boxes it found, the text on the screen, and detection notes. The notes name the app in front, the people found, the model's answers and the time each step took. A report also names the app version, the phone model and the Android version. It also notes the shield's state: on or paused, the models, your hide settings, and why checks were skipped.
- Password fields are never read. Older parts of the minute are deleted as new ones come.
- "Report a miss" saves that minute as a report, with a note if you write one. Ghadd keeps at most 20 reports and deletes each one after 24 hours.
- Switching it off deletes the minute and every report at once.
- A report leaves your phone only when you send it yourself: with Send by email, or with Share and the app or person you choose. Ghadd sends nothing by itself. In an email, Ghadd fills in the developer's address, a subject and your note. You still decide whether to send it.
- If you send a report to the developer, the developer uses it only to find and fix detection mistakes. It is deleted when it is no longer needed, or when you ask by email.

### What leaves your phone

1. **DNS lookups.** Lookups for names that are not blocked go, encrypted (DNS over HTTPS), to Cloudflare's public DNS (`cloudflare-dns.com`). When Cloudflare is slow or down, they also go to Quad9's public DNS (`dns10.quad9.net`). These resolvers see the website names you look up and your IP address, as your network's own DNS server did before. Their own privacy policies apply: <https://developers.cloudflare.com/1.1.1.1/privacy/public-dns-resolver/> and <https://quad9.net/privacy/policy/>. Ghadd sends no client subnet. Blocked names are answered on your phone and are never sent.

    **Your own DNS server (optional).** In Settings, Site filter, DNS server, you can choose a DNS-over-HTTPS server instead. Then allowed lookups go, encrypted, to that server. It sees the website names you look up and your IP address. Its own privacy policy applies. Cloudflare and Quad9 then get only two things. They get your server's name, so Ghadd can reach it, unless you enter an IP address. They also get the lookups your server does not answer. Before Ghadd saves the server, it sends the server one test lookup for `example.com`.
2. **Block-list downloads.** Ghadd downloads updated block lists from GitHub (releases of `ahmedshakshak/ghadd`). GitHub sees your IP address and the app's User-Agent, as any website would. Ghadd sends no identifier, account or setting. GitHub's privacy statement applies.
3. **One model download, on slow phones only.** On a phone where detection is slow, Ghadd downloads one more detection model, about 78 MB, from the same GitHub releases. It downloads only on Wi-Fi or another unmetered network, never on mobile data. GitHub sees your IP address and the app's User-Agent, as for the block lists. Ghadd sends no identifier, account or setting. Ghadd checks the file before it uses it.
4. **Reports you share.** Only when you tap Send by email or Share on a report (see above). It goes through your email app, or to the app or person you choose in Android's share sheet.

Nothing else leaves your phone.

### What Ghadd stores on your phone

Your settings (who to hide, how the shield hides, the apps each part ignores, list choices) and the downloaded block lists. While "Help improve detection" is on, also the last minute and your saved reports (see above). The detection models come inside the app. On a slow phone, the downloaded model is stored too. They stay on your phone. Uninstalling Ghadd deletes them. Backups are switched off for the app.

### What we collect

Nothing, unless you send a report. The developer runs no server and receives no data, no crash reports and no analytics. A report you send yourself is the only data the developer can hold. To have it deleted, write to ghadd.support@gmail.com. To delete the data held on your phone, switch off "Help improve detection", or uninstall the app.

The website names in your DNS lookups go to the resolver that answers them, as described above. Ghadd sends them only to get the answer. It shares them with no one else and does not store them. The developer never receives them. This is optional: you can decline the VPN.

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

**غضّ: عونك على غضّ البصر. سياسة الخصوصية.**
آخر تحديث: 23 ديسمبر 2026

**باختصار.** ليس لغضّ خادم ولا حساب ولا إعلانات ولا أدوات تحليل. ولا يتلقّى المطوّر أي بيانات من هاتفك، إلا إذا اخترت إرسال تقرير. وتبقى إعداداتك على هاتفك، إلا إذا أرسلت تقريرًا. ويستخدم غضّ الشبكة لثلاثة أمور: تنزيل قوائم الحجب، وتنزيل نموذج واحد على الهواتف البطيئة، وطلبات DNS المشفّرة، ويأتي شرحها أدناه.

**من نحن.** «غضّ» برنامج حر (AGPL-3.0) من تطوير أحمد شكشك. الكود المصدري: <https://github.com/ahmedshakshak/ghadd>. للتواصل: ghadd.support@gmail.com.

### ما يفعله غضّ على هاتفك

- **حجب المواقع.** يُنشئ غضّ شبكة VPN محلية على هاتفك، ولا يدخلها إلا طلبات DNS. وطلب DNS هو السؤال الذي يرسله هاتفك ليعرف عنوان الموقع من اسمه. ويقارن غضّ كل اسم بقوائم حجب محفوظة على هاتفك، ويحجب الأسماء الموجودة فيها، ويفعّل البحث الآمن. ولا يقرأ الصفحات ولا الرسائل ولا كلمات المرور. وشبكة VPN هذه لا تُخفي عنوان IP الخاص بك، وليست شبكة VPN للخصوصية.
- **ستر الشاشة.** يستخدم غضّ خدمة «إمكانية الوصول» في أندرويد. ويلتقط لقطات للشاشة عندما تتغيّر، ومرةً كل ثانية أثناء بعض الإعلانات المغطّاة، بحد أقصى ثلاث لقطات في الثانية. ويكتشف نموذجٌ على هاتفك الأشخاص فيها، ثم يموّههم غضّ أو يغطّيهم. ويقرأ أيضًا أسماء العناصر على الشاشة وتسمياتها (مثل «إغلاق» و«تخطّي» و«مُموَّل») واسم التطبيق الظاهر أمامك. تُفحص كل لقطة في الذاكرة ثم تُحذف، إلا إذا فعّلت «المساعدة في تحسين الكشف» (التفاصيل أدناه). ولا يرسل غضّ لقطات الشاشة ولا نصوصها من تلقاء نفسه أبدًا. ولا يضغط ستر الشاشة ولا يكتب ولا يتصرّف في التطبيقات الأخرى أبدًا، ولا يسجّل ما يُكتب.

### تقارير تُرسَل باختيارك (اختياري)

- «المساعدة في تحسين الكشف: الاحتفاظ بآخر دقيقة للتقارير» مفتاح في الإعدادات، وهو غير مفعّل إلا إذا فعّلته. أما النسخ التجريبية من التطبيق، التي تُشارَك للاختبار، فيكون المفتاح فيها مفعّلًا في البداية.
- ما دام المفتاح مفعّلًا، يحتفظ غضّ بآخر دقيقة في مساحته الخاصة على هاتفك: نسخ صغيرة من لقطات الشاشة التي فحصها، واللقطات نفسها مع الإطارات التي وجدها، ونصوص الشاشة، وملاحظات الكشف. وتذكر الملاحظات التطبيق الظاهر أمامك، والأشخاص الذين اكتُشفوا، وإجابات النموذج، والوقت الذي استغرقته كل خطوة. ويذكر التقرير أيضًا إصدار التطبيق وطراز الهاتف وإصدار أندرويد. ويسجّل كذلك حالة ستر الشاشة: هل كان يعمل أو متوقفًا مؤقتًا، وحالة نماذج الكشف، وإعدادات الإخفاء التي اخترتها، وأسباب تخطّي الفحص.
- لا تُقرأ حقول كلمات المرور أبدًا. وتُحذف الأجزاء الأقدم من الدقيقة كلما جاءت أجزاء جديدة.
- زر «الإبلاغ عن خطأ» يحفظ تلك الدقيقة في تقرير، مع ملاحظة إن كتبتها. ولا يحتفظ غضّ بأكثر من 20 تقريرًا، ويحذف كل تقرير بعد 24 ساعة.
- إيقاف المفتاح يحذف الدقيقة وكل التقارير فورًا.
- لا يغادر التقرير هاتفك إلا إذا أرسلته بنفسك: بزر «إرسال بالبريد»، أو بزر «مشاركة» مع التطبيق أو الشخص الذي تختاره. ولا يرسل غضّ شيئًا من تلقاء نفسه. وفي رسالة البريد يملأ غضّ مسبقًا بريد المطوّر وموضوع الرسالة وملاحظتك، ويبقى قرار الإرسال لك.
- إذا أرسلت تقريرًا إلى المطوّر، فلا يستخدمه إلا لإيجاد أخطاء الكشف وإصلاحها. ويُحذف حين لا تبقى إليه حاجة، أو إذا طلبت ذلك بالبريد الإلكتروني.

### ما يغادر هاتفك

1. **طلبات DNS.** تُرسَل طلبات الأسماء غير المحجوبة مشفّرةً (DNS عبر HTTPS) إلى خدمة DNS العامة من Cloudflare (`cloudflare-dns.com`). وإذا كان Cloudflare بطيئًا أو معطّلًا، تُرسَل أيضًا إلى خدمة DNS العامة من Quad9 (`dns10.quad9.net`). ويرى هذان الخادمان أسماء المواقع التي يسأل عنها هاتفك وعنوان IP الخاص بك، كما كان يراها خادم DNS في شبكتك من قبل. وتسري على كلٍّ منهما سياسة الخصوصية الخاصة به: <https://developers.cloudflare.com/1.1.1.1/privacy/public-dns-resolver/> و <https://quad9.net/privacy/policy/>. ولا يرسل غضّ الشبكة الفرعية للعميل (client subnet). أما الأسماء المحجوبة فيُجاب عنها على هاتفك، ولا تُرسَل أبدًا.

    **خادم DNS الخاص بك (اختياري).** يمكنك بدلًا من ذلك اختيار خادم DNS عبر HTTPS، من «الإعدادات»، ثم «حجب المواقع»، ثم «خادم DNS». وحينها تُرسَل الطلبات المسموح بها مشفّرةً إلى ذلك الخادم. ويرى هذا الخادم أسماء المواقع التي يسأل عنها هاتفك وعنوان IP الخاص بك، وتسري عليه سياسة الخصوصية الخاصة به. ولا يصل إلى Cloudflare وQuad9 حينها إلا أمران. الأول اسم خادمك، ليتمكّن غضّ من الوصول إليه، إلا إذا أدخلت عنوان IP. والثاني الطلبات التي لا يجيب عنها خادمك. وقبل أن يحفظ غضّ الخادم، يرسل إليه طلب اختبار واحدًا عن `example.com`.
2. **تنزيل قوائم الحجب.** يُنزّل غضّ قوائم الحجب المحدّثة من GitHub (إصدارات المستودع `ahmedshakshak/ghadd`). ويرى GitHub عنوان IP الخاص بك وترويسة User-Agent الخاصة بالتطبيق، كما يراهما أي موقع آخر. ولا يرسل غضّ أي معرِّف أو حساب أو إعداد. ويسري بيان الخصوصية الخاص بـGitHub.
3. **تنزيل نموذج واحد، على الهواتف البطيئة فقط.** على الهاتف الذي يكون فيه الكشف بطيئًا، يُنزّل غضّ نموذج كشف إضافيًا واحدًا، بحجم 78 ميغابايت تقريبًا، من إصدارات GitHub نفسها. ولا يُنزّله إلا عبر شبكة Wi-Fi أو أي شبكة غير محدودة الاستهلاك، ولا يُنزّله عبر بيانات الجوّال أبدًا. ويرى GitHub عنوان IP الخاص بك وترويسة User-Agent الخاصة بالتطبيق، كما في قوائم الحجب. ولا يرسل غضّ أي معرِّف أو حساب أو إعداد. ويتحقّق غضّ من الملف قبل استخدامه.
4. **التقارير التي شاركتها.** فقط إذا ضغطت على «إرسال بالبريد» أو «مشاركة» في تقرير (التفاصيل أعلاه). ويذهب التقرير عبر تطبيق البريد، أو إلى التطبيق أو الشخص الذي اخترته في قائمة المشاركة في أندرويد.

لا يغادر هاتفك شيء آخر.

### ما يخزّنه غضّ على هاتفك

إعداداتك («من يُخفيه غضّ»، و«طريقة الإخفاء»، والتطبيقات المستثناة من كل جزء، واختيارات القوائم)، وقوائم الحجب المنزّلة. وما دام خيار «المساعدة في تحسين الكشف» مفعّلًا، يخزّن غضّ أيضًا آخر دقيقة وتقاريرك المحفوظة (التفاصيل أعلاه). أما نماذج الكشف فتأتي داخل التطبيق، ويُخزَّن معها على الهاتف البطيء النموذج المنزَّل. وتبقى كلها على هاتفك، وإلغاء تثبيت تطبيق غضّ يحذفها. والنسخ الاحتياطي معطّل لهذا التطبيق.

### ما نجمعه

لا شيء، إلا إذا أرسلت تقريرًا. لا يشغّل المطوّر أي خادم، ولا يتلقّى أي بيانات ولا تقارير أعطال ولا بيانات تحليل. والتقرير الذي أرسلته بنفسك هو البيانات الوحيدة التي يمكن أن يحتفظ بها المطوّر. ولطلب حذفه، يمكنك الكتابة إلى ghadd.support@gmail.com. ولحذف البيانات المحفوظة على هاتفك، يمكنك إيقاف «المساعدة في تحسين الكشف»، أو إلغاء تثبيت التطبيق.

أسماء المواقع في طلبات DNS تذهب إلى الخادم الذي يجيب عنها، كما سبق شرحه. ولا يرسلها غضّ إلا ليحصل على الإجابة. ولا يشاركها مع أي طرف آخر، ولا يخزّنها، ولا يتلقّاها المطوّر أبدًا. وهذا اختياري: يمكنك رفض شبكة VPN.

### الأطفال

«غضّ» مخصّص للبالغين. ولم يُصمَّم للأطفال، ولا يجمع عن علمٍ أي بيانات عن أي أحد.

### التحكم

- إيقاف حجب المواقع مؤقتًا بالضغط على «إيقاف مؤقت» في الصفحة الرئيسية، أو إيقاف شبكة VPN من إعدادات الهاتف.
- إيقاف ستر الشاشة مؤقتًا أو تمامًا من إعدادات الهاتف، ثم «إمكانية الوصول» (أو «تسهيل الاستخدام»)، ثم «غضّ».
- يمكنك رفض أيٍّ من الإذنين أثناء الإعداد، ويعمل التطبيق حينها بالجزء الآخر وحده.
- إيقاف «المساعدة في تحسين الكشف» من الإعدادات يحذف آخر دقيقة وكل التقارير.

### التغييرات

إذا تغيّرت هذه السياسة، فستُنشر النسخة الجديدة هنا بتاريخ جديد، ويُذكر التغيير في ملاحظات الإصدار.
