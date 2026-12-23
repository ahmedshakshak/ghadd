# 0050. Arabic voice, terms, digits and plurals

- **Status:** Accepted (amended 2026-12-23: clearer wording, see the end)
- **Date:** 2026-12-17
- **Type:** Business
- **Affects:** every `values-ar` file in `app`, `feature:shield` and `feature:vpn`; `core:data` (`LatinDigits`); `MainActivity`, `GhaddAccessibilityService`, `GhaddVpnService` and the notifiers (`VpnNotifications`, `AndroidShieldStoppedNotifier`, `DebugReportNotifier`); `docs/store/play-console.md` section 7; `docs/store/play-disclosures.md` section 3; `fastlane/metadata/android/ar`. Amends 0045 (the Arabic wording it left for native review).

## Context

The first Arabic text (0045) read as a translation. Core terms copied the English: درع الشاشة, مرشّح المواقع, حارس البصر. Buttons and status lines spoke only to men (أنت محميّ, شغّله). Some words had the wrong ring, such as فحص الجنس and يتجاهل. Setting names did not match what Android shows. Regional Arabic, such as ar-EG, mixed Latin and Arabic-Indic digits on one screen. Counts such as "%1$s نطاقًا" were right only for some numbers. Ahmed, a native speaker, reviewed a full rewrite and approved it on 2026-12-17.

## Decision

Every Arabic string follows the rules below. New strings follow them too.

### Voice

- Write the Arabic first, then check it against the English. Keep every fact.
- Use plain modern standard Arabic that reads the same in Cairo and Riyadh. Keep sentences short.
- Join clipped English fragments with و or ، rather than copy each full stop.
- Speak to a sincere effort to lower the gaze. Be warm, with no preaching, no guilt and no religious authority. Use the words people already use: غضّ البصر, عون, الأحوط.
- Describe limits calmly and honestly: ليس كاملًا، فقد يُخفي أكثر من اللازم أو يفوته أحد.
- Avoid words with the wrong ring: الجسم, not الجسد. تمييز الجنس, not فحص الجنس. استثناء, not يتجاهل. المهكّرة, not المكسورة. البروكسي, not الوكلاء.
- Use Arabic punctuation: «», ،, ؟ and …. Loading lines use جارٍ …. A line that must start with a Latin word starts with U+200F (RLM), so Android lays it out right to left.

### Addressing rule

Men and women both use Ghadd, so the text uses only forms that read the same for both in unvocalized writing.

1. Buttons, switches, options, titles, menu rows and numbered steps use the verbal noun: تشغيل, استئناف, الموافقة والتشغيل, إلغاء الاستثناء, الضغط على «سماح». Android's own Arabic buttons do the same.
2. Status lines and explanations describe the app in the third person (يحجب, ستر الشاشة يعمل) or use the passive (تُحذف التقارير).
3. A line that must speak to the user uses gender-neutral forms only: the ك suffix (هاتفك, شاشتك), the past tense (شاركت, اخترتهم, فعّلت), أنت, and يمكنك, يمكن, يكفي, يلزم, يُرجى.
4. No imperatives (افتح, اضغط, شغّله) and no present-tense "you" verbs (تريد, تختار, تزور). Each has a separate feminine form. No adjectives about the user (محميّ, متصلًا).
5. Never use the masculine generic. The rewrite did not need it once.
6. The first person is neutral too. It is fine where the English says "I", as in حتى أستأنفه بنفسي.

### Glossary

One term for each idea, in the app, the notifications, the disclosures, the store text and the graphic.

| English | Arabic | Note |
| --- | --- | --- |
| Ghadd: Gaze Guard (store title) | غضّ: عونك على غضّ البصر | `app_name` is the bare brand غضّ. |
| Lower your gaze, with help (welcome) | عونك على غضّ البصر | Same words as the store title. |
| Site filter | حجب المواقع | Short form الحجب. Filter bypass: أدوات تجاوز الحجب. |
| Screen shield | ستر الشاشة | حماية الشاشة reads as a glass screen protector. |
| Hide people | إخفاء الأشخاص | Covers both blur and cover. |
| Blur / Cover | تمويه / تغطية | حجب is for sites only. |
| Blur after it shows | تمويه بعد الظهور | |
| Cover risky moments first (recommended) | تغطية ذكية (موصى بها) | The mode's name. Its description keeps the earlier words: يغطّي الشاشة أولًا في اللحظات الخطرة (Ahmed's choice). |
| Cover every change first (beta) | تغطية شاملة (تجريبية) | |
| Pause / Turn back on | إيقاف مؤقت / استئناف | Not إعادة التشغيل: Android uses it for reboot. |
| Apps it ignores / Ignore / Stop ignoring | التطبيقات المستثناة / استثناء / إلغاء الاستثناء | One verb everywhere. |
| Full-screen ads | إعلانات ملء الشاشة | |
| Sponsored | مُموَّل | The label Facebook and Instagram show. |
| Help improve detection | المساعدة في تحسين الكشف | |
| Report a miss | الإبلاغ عن خطأ | |
| Wrong cover? | أخفى غضّ شيئًا بالخطأ؟ | |
| Advanced shield settings | إعدادات متقدّمة لستر الشاشة | |
| You are protected | الحماية تعمل | |
| Home (the app's main screen) | الصفحة الرئيسية | In Arabic Android, الشاشة الرئيسية is the launcher. |
| Not set up | لم يُشغَّل بعد | |
| Android settings | إعدادات الهاتف | أندرويد stays where the system itself acts: يعرض أندرويد…. |
| DNS lookups | طلبات DNS | |
| Gender check | تمييز الجنس | |
| Tap | الضغط | One word everywhere, as a verbal noun. |
| VPN | شبكة VPN | As Android writes it. |
| Ghadd, in a sentence | غضّ, or تطبيق غضّ as an object | تطبيق غضّ stops the brand reading as the verb. |

### Android's own labels

- When the text points to a setting, quote Android's label in «».
- If Samsung and Pixel differ and the user must find the setting by hand, name both: «A» (أو «B»). Example: «إمكانية الوصول» (أو «تسهيل الاستخدام»).
- Pixel labels were read on the emulator (Android 16): «تسهيل الاستخدام», «الإعداد محظور», «السماح بالإعدادات المحظورة», «شبكة VPN قيد التشغيل دائمًا», «حظر أي اتصالات بدون شبكة VPN», «عدم تحسين», Private DNS off = «غير مفعّل».
- Samsung labels are not checked on a Samsung yet: «إمكانية الوصول», «إعداد مقيّد», «DNS خاص» and the `keep_steps_samsung` steps. Check them on a Samsung phone and fix the strings if they differ.
- Brand step lists (`keep_steps_*`) use that brand's labels only.

### Digits

- Arabic shows Latin digits everywhere: in `%d` arguments, in numbers typed into strings, in times and dates.
- `LatinDigits` (`core:data`) adds the Unicode extension `-u-nu-latn` to every Arabic locale. The Activity and both services wrap their base context with it. The three notifiers wrap theirs. So `%d` and the VPN pause time are Latin even on ar-EG, where Android would use Arabic-Indic digits.
- The wrapper follows later language changes. It also keeps Latin digits in the configuration AppCompat builds for the in-app language on Android 11 and 12.
- Type numbers into Arabic strings with Latin digits. Never type Arabic-Indic digits.

### Plurals

- A count shown with its noun is a `<plurals>`. English has one and other. Arabic has all six forms: zero, one, two, few, many and other.
- Use the counted noun in each form (فئة أخرى, فئتان أخريان, 4 فئات أخرى). Spell units out (ثانية, ثانيتان, ثوانٍ). No abbreviations such as ث.
- Code uses `pluralStringResource` or `getQuantityString` with the count as the quantity.
- A bare count in parentheses, such as a badge "(2)", stays a plain string.

## Consequences

- 326 Arabic strings changed. Four strings became plurals: the domain count, the close-button delay and the two cover countdowns. `settings_lists_summary` got its counted noun.
- The Arabic store listing, the F-Droid text, changelog 1 and the feature graphic use the new title and terms. Section 3 of `play-disclosures.md` was rebuilt from the new strings. The English did not change.
- The Play demo video needs a new take only if it shows Arabic.
- The Arabic store screenshots were retaken.
- The Arabic part of `docs/store/privacy-policy.md` follows this voice too (2026-12-17). The English did not change.
- Follow-up: check the Samsung labels on a Samsung phone.

## Alternatives considered

- **Keep the first translation:** it read as a calque and spoke only to men.
- **Masculine generic, as many Arabic apps do:** it excludes women, and verbal nouns and the passive made it unnecessary.
- **The phone's own digits (Arabic-Indic on ar-EG):** IP addresses, versions, Android 14, AGPL-3.0 and p95 stay Latin anyway, so screens would still mix digits. Every typed number would also have to become a `%d` argument.
- **Keep the English name as the Arabic app name (غضّ: حارس البصر):** حارس البصر is a calque and can read as eye care. The bare brand reads well where Android shows it ("يريد غضّ إعداد…").
- **حماية الشاشة for the shield:** it reads as a glass screen protector.

## Amended 2026-12-23: clearer wording

A council of four reviewers (UX, UI, audience, Arabic editor) read every Arabic string. Ahmed then chose each text on a review page. 115 strings changed and 6 lines went away, in both languages. The rules above stay, with these additions:

- **Name the actor.** If Ghadd does it, غضّ or ستر الشاشة is the subject. The passive is only for things with no useful actor. Never use a passive that differs from the active by one vowel, such as يُخفى and يُخفي. Write غير مخفيّين instead.
- **A pronoun has one possible owner** in its sentence. Otherwise repeat the noun or name the button: حتى الضغط على «استئناف», not حتى استئنافه.
- **No يكفي for a step the user must do.** Use الحل:, يمكنك with a noun, or إذا with a past verb. Imperatives stay out.
- **A string that stands alone never starts with و.**
- **A settings row does not repeat its switch.** It says what the switch does and, at most, what changes when it is off.
- **Do not promise more than the app does.** In the modes that check after showing, a person can show for a moment, so فور ظهورهم is out.

| English | Before | Now |
| --- | --- | --- |
| Who to hide | من يُخفى | من يُخفيه غضّ |
| Block lists and apps | قوائم الحجب والتطبيقات | المواقع والتطبيقات المحجوبة |
| Keep Ghadd running | إبقاء غضّ يعمل | منع توقف غضّ |
| Hide people while scrolling | إخفاء الأشخاص أثناء التمرير | إخفاء الأشخاص أثناء الاستخدام العادي |
| YouTube Restricted Mode | الوضع المقيّد في يوتيوب | وضع تقييد المحتوى في يوتيوب (YouTube's own Arabic name, read from its app) |
| How covers look; Solid | شكل الأغطية; مُصمت | شكل الغطاء; لون واحد |
| Ad warnings for the shield | تنبيهات الإعلانات لستر الشاشة | تغطية أسرع للإعلانات |
| domain (in counts) | نطاق | موقع |

- Kept: تغطية ذكية, الفحص قبل الإظهار, الحساسية, المساعدة في تحسين الكشف.
- Ahmed kept the earlier text of `cover_rest`, `cover_rest_desc`, `home_shield_on_risky_women` and `home_shield_on_risky_men`. `home_shield_on_risky_all` keeps its earlier text too, so the three lines match.
- The lines removed: `safety_check_mode_on`, `safety_check_mode_off`, `cover_rest_mode_on`, `cover_rest_mode_off`, `advanced_cover_ads_desc`, `advanced_intro`.
- `disc_shield_does_2` changed in English too. It said screenshots happen only when the screen changes. While Ghadd looks for the close button of a covered ad, it also takes one a second for up to a minute (0014).
- `docs/store/play-disclosures.md`, `docs/store/play-console.md` and the Arabic store text follow. Nothing was sent to Google Play. `docs/store/privacy-policy.md` has the same screenshot sentence and the name من يُخفيه غضّ too (Ahmed approved it the same day; a push publishes it).
- Not tested with users.
