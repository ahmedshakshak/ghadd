# 0059. Hide people while scrolling: the special cases still check people

- **Status:** Accepted 2026-12-20 (not shipped yet; amended by 0060: on Android 11 to 13 the switch may go off for full-screen ads)
- **Date:** 2026-12-20
- **Type:** Business
- **Affects:** `core:model` (`FilterSettings.hidePeople`, `HidePeopleWhileScrolling.kt`: `hasSpecialCases`, `doesNothing`, `asRun`), `core:policy` (`SpecialCase`, `RiskEvaluator.specialCase`), `feature:shield` (`ShieldController`, `FrameAnalyzer` region, `SkipLog`, `CaptureLog`, `OverlayScene`), `app` (`AdvancedShieldScreen`, `SettingsScreen`, `SettingsViewModel`, `HomeScreen`, `HomeViewModel`, `AppContainer`, `strings_hide_people.xml` in English and Arabic), `docs/store/play-console.md`, `docs/store/play-disclosures.md`, `docs/testing/real-phone-test-guide.md`. Amends 0011, 0014, 0021, 0046, 0047, 0049, 0053 and 0055.

## Context

Decision 0047 lets the user switch "Hide people" off. Then no person is checked anywhere. A full-screen ad stays covered to its end with no check. A Sponsored post stays covered with no check. Ahmed decided on 2026-12-20 that users must not switch person hiding off completely. The switch should only stop the checks during normal scrolling. He confirmed two details: Reels are checked while the player shows, and a Sponsored post only inside the post.

## Decision

### The switch

| | English | Arabic |
| --- | --- | --- |
| Name | Hide people while scrolling | إخفاء الأشخاص أثناء التمرير |
| Line under it | Off: people are still hidden in full-screen ads, Reels and Shorts, and Sponsored posts, if those are on. | عند الإيقاف يظل غضّ يُخفي الأشخاص في إعلانات ملء الشاشة ومقاطع Reels وShorts والمنشورات المموّلة، إن كانت مفعّلة. |

- The stored field stays: `FilterSettings.hidePeople`, the same key, on by default.
- Only its meaning changes. Users who had it off now get person checks in the special cases.
- Users who had it off in Blur after it shows now get person checks everywhere (see "Nothing left").

### What the switch does

| | Switch on | Switch off |
| --- | --- | --- |
| Normal scrolling | People are checked and hidden | No checks, no screenshots, no models run |
| Full-screen ad (if "Cover full-screen ads" is on) | As before | As with the switch on: covered first, people checked, the ad shows after its checks as the ad settings say |
| Reels and Shorts (if "Start of Reels and Shorts" is on) | As before | People are checked on every swipe and change, for as long as the player shows |
| Sponsored post (if "Sponsored posts" is on) | As before | People are checked inside that post's frame only, not in the rest of the feed |

### The special cases

One principle decides them: a special case is a moment the mode covers first with the switch on. Inside it the shield works exactly as with the switch on.

| Special case | When it starts and ends | Modes |
| --- | --- | --- |
| Full-screen ad | Its window comes to the front. It ends when the ad's window closes (0014). | Cover risky moments first, Cover every change first |
| Reels and Shorts | A tree read finds the player, shown and filling half the window or more (0021). It ends when a tree read no longer finds it. | Cover risky moments first |
| Sponsored post | A tree read finds a Sponsored label on screen (0049). It ends when a tree read finds none. | Cover risky moments first |

- All three need Android 14 or newer. The Sponsored post also needs a build that may cover ads (0011).
- The rows of Advanced decide too: "Cover full-screen ads", "Sponsored posts", "Start of Reels and Shorts".
- Inside a special case these apply as with the switch on: Who to hide, Sensitivity, How the shield hides, Safety check first, light mode, Cover the rest, Apps that block screenshots and every ad setting.

### Each mode with the switch off

| How the shield hides | Scrolling | Full-screen ad | Reels and Shorts | Sponsored post |
| --- | --- | --- | --- | --- |
| Cover risky moments first | Not checked | Covered first, checked, shown after the 2 s settle when nobody needs hiding. With a person to hide, or "Keep it covered to the end", covered to its end. | Each start and swipe covered first for 2 s. Every change checked while the player shows. | The post covered first at its frame, checked, then shown. People inside the frame checked on every change while it shows. |
| Cover every change first | Not checked | The ad cover, as with the switch on | Not a special case: its row works only in Cover risky moments first | Not a special case |
| Blur after it shows | The switch cannot go off. This mode covers nothing first, so it has no special case. | — | — | — |

### The Sponsored post frame

- Only people mostly inside a post's frame are checked: half their box or more. Others are not classified or covered.
- The frame follows the post's view while the feed scrolls (0049).
- With the switch off, a checked post stays in the shield's list, shown. So its frame stays known.
- A checked post back on screen asks for a capture at once.
- A label with no frame covers the window first and checks it, as with the switch on (0049). The whole window is then checked while the label shows.
- With a full-screen ad or a Reels player at the same time, the whole window is checked.

### Nothing left

The shield must never be left doing nothing. With the switch off, it does nothing when no special case can happen.

| Mode, phone, build | Refused when |
| --- | --- |
| Cover risky moments first | Cover full-screen ads, Sponsored posts and Start of Reels and Shorts are all off |
| Cover every change first | Cover full-screen ads is off |
| Blur after it shows | Always |
| Android 11 to 13 | Always (as before) |
| A build without ad covering (0011) | Always (as before) |

- Turning the switch off, or the last special case left, is refused. The dialog of 0047 shows: "The shield would do nothing", with "Pause the shield" and "Keep it on".
- A mode change that leaves nothing turns the switch on, and stores it. Example: picking Blur after it shows.
- Settings stored before this record can have the switch off with nothing left: Blur after it shows with Cover full-screen ads on. They read as on (`asRun`), as `withAdCoverAllowed` does. The stored value stays.

Dialog texts (the title stays):

| Case | English | Arabic |
| --- | --- | --- |
| Cover risky moments first, Cover every change first | Without Hide people while scrolling, the shield checks people only in full-screen ads, Reels and Shorts, and Sponsored posts. None of them is on now, so the shield would do nothing. You can pause the shield instead, until you turn it back on. | من دون «إخفاء الأشخاص أثناء التمرير» لا يفحص ستر الشاشة الأشخاص إلا في إعلانات ملء الشاشة ومقاطع Reels وShorts والمنشورات المموّلة. ولا يعمل أيٌّ منها الآن، فلن يفعل ستر الشاشة شيئًا. ويمكن بدلًا من ذلك إيقافه مؤقتًا حتى استئنافه يدويًا. |
| Blur after it shows | Blur after it shows has no risky moments, so without Hide people while scrolling the shield would do nothing. You can pause the shield instead, until you turn it back on. | لا لحظات خطرة في «تمويه بعد الظهور»، فمن دون «إخفاء الأشخاص أثناء التمرير» لن يفعل ستر الشاشة شيئًا. ويمكن بدلًا من ذلك إيقافه مؤقتًا حتى استئنافه يدويًا. |
| Android 11 to 13 | On Android 13 and older the shield cannot cover first, so without Hide people while scrolling it would do nothing. You can pause the shield instead, until you turn it back on. | في أندرويد 13 وما قبله لا يستطيع ستر الشاشة التغطية أولًا، فمن دون «إخفاء الأشخاص أثناء التمرير» لن يفعل شيئًا. ويمكن بدلًا من ذلك إيقافه مؤقتًا حتى استئنافه يدويًا. |
| Without ad covering | This copy of Ghadd does not cover ads, so Hide people while scrolling stays on. You can pause the shield instead, until you turn it back on. | هذه النسخة من غضّ لا تغطّي الإعلانات، فيبقى «إخفاء الأشخاص أثناء التمرير» مفعّلًا. ويمكن بدلًا من ذلك إيقاف ستر الشاشة مؤقتًا حتى استئنافه يدويًا. |

### Android 11 to 13

The rule stays: the switch cannot go off there.

- These phones cannot cover first (0005, 0009). With the switch on, they treat ads, Reels and Sponsored posts like any screen.
- No ad cover, no Reels cover and no Sponsored frame exists there. Tree reads for Reels and Sponsored posts do not run.
- So "as with the switch on" gives no special case. The switch off would do nothing.
- Checking people only on ad screens there would be a new trigger, not the switch-on behaviour. We did not build it.

### Screens

- No row is dimmed for the switch any more. Who to hide, Sensitivity, How the shield hides, Apps that block screenshots, Safety check first, light mode, Cover the rest, "When an ad has nobody to hide", Sponsored posts and Start of Reels and Shorts all apply.
- The notes "Needs Hide people." and "Needs Hide people, in Advanced." are gone.
- The risky-moment rows keep their own notes: "Only in Cover risky moments first" and "Needs Android 14 or newer".

| Where | English | Arabic |
| --- | --- | --- |
| Home, switch off | On, hiding women at risky moments only. / On, hiding men at risky moments only. / On, hiding all people at risky moments only. | يعمل، ويُخفي النساء في اللحظات الخطرة فقط. / يعمل، ويُخفي الرجال في اللحظات الخطرة فقط. / يعمل، ويُخفي الجميع في اللحظات الخطرة فقط. |
| Settings, the Advanced row, switch off | Hides people at risky moments only | يُخفي الأشخاص في اللحظات الخطرة فقط |

- "Risky moments" is the app's own term: the mode "Cover risky moments first" names full-screen ads as one.
- Removed strings: `home_shield_on_ads`, `home_shield_on_ads_sponsored`, `settings_advanced_ads_only`, `settings_advanced_ads_only_sponsored`, `settings_needs_people`, `advanced_needs_people`, and the cover label `shield_label_sponsored_covered` ("Sponsored post covered").
- New strings live in `strings_hide_people.xml`. The changed ones keep their names in `strings.xml`.

### Logs and reports

- `skip people_off <package>` stays. It now means: switch off, no special case on screen.
- New debug line, while "Help improve detection" is on: `capture people_off <ad|short_video|sponsored> <package>`. A capture ran for that special case. At most once every 2 s per case and app, like the skip lines.
- `log.json`, per capture: `"specialCase": "ad"`, `"short_video"` or `"sponsored"`. Null with the switch on. The logcat line adds `people_off <case>`.
- `report.json`, `shield.settings.hidePeople`: the same name. It now means "Hide people while scrolling", as the shield runs it (`asRun`). False: people are checked only in special cases.
- `ad window event ignored: window <id> is gone`: see the cold-start fix below.

### A cold-start fix for the ad cover (amends 0014)

On the emulator, a cold start of a test ad app ended the ad cover after 0.3 s.

- Android 16 sent the app's starting window (`android.widget.FrameLayout`) after the ad's own window.
- The shield took it for another screen. With the switch off, the ad was then no special case. Its portrait showed unchecked.
- Now a window event of the covered ad's app is ignored when Android no longer lists its window, and still lists the ad's.
- A listed window of the app still ends the ad, as 0014 says. So does the ad's window leaving the list.

### Removed

- The ads-only mode of 0047 rule 2 and its 2026-12-18 amendment: ads covered to their end with no check, and Sponsored posts covered with no check, in every mode.

## Consequences

- Users who had the switch off now get person checks inside ads, Reels and Sponsored posts. That costs battery there, and models run there.
- An ad with nobody in it now shows after its 2 s check, unless "Keep it covered to the end" is on. Before, every ad stayed covered with the switch off.
- Old switch-off settings in Blur after it shows read as on. Those users get person checks everywhere.
- In Cover every change first, Reels and Sponsored posts are not checked with the switch off.
- The Play ads-only risk (0011) is gone: every covered ad is checked for people. Play Console texts change (`docs/store/play-console.md`).
- A Reels special case starts when a tree read finds the player. Tree reads run at most twice a second. A Short's first half second can show unchecked.
- A tree read that misses the player ends the special case. Covers drop until the next read finds it.
- Tree reads still run while scrolling in apps with Reels or Sponsored rules. They tell when a special case starts.
- Unit tests: `HidePeopleWhileScrollingTest`, `RiskEvaluatorTest`, `SponsoredFramesTest`, `FrameAnalyzerTest`, `ShieldControllerTest`, `SkipLogTest`, `CaptureLogTest`, `SettingsViewModelTest`, `AdvancedShieldScreenTest`, `HomeScreenTest`, `AdvancedShieldArabicTest`, `HidePeopleArabicTest`.
- Emulator (Android 16, 2026-12-20, switch off, Cover risky moments first):
  - Chrome and the YouTube home feed: only `skip people_off` lines, no capture, people shown.
  - The AdMob test ad with nobody: covered, 6 checks, shown after about 2 s.
  - The Vungle test ad with a portrait, cold start: covered first, the woman found, the ad kept covered. Before the cold-start fix it showed.
  - YouTube Shorts: people covered; a swipe covered first ("Checking this for you…"); back on Home, checks stopped.
  - Settings, Advanced, the dialog and Home in English and Arabic.
- Not checked: a Sponsored post on a real feed, a real phone, Android 11 to 13.

## Alternatives considered

- **Keep "off means off":** Ahmed ruled it out.
- **Check people in ads in Blur after it shows:** with the switch on, that mode treats ads like any screen. "Cover full-screen ads" would then mean "check people in ads", which its row does not say.
- **Refuse a mode change that leaves nothing:** it blocks a normal choice. The mode's own text says it hides people.
- **Reels and Sponsored posts as special cases in Cover every change first:** their rows work only in Cover risky moments first. The table would not match the screen.
- **A label with no frame checks nothing:** people in the post would show unchecked. With the switch on, 0049 covers the window then.
- **A new stored field:** the old key keeps every user's choice. Only the meaning changes, as Ahmed asked.
- **Leave the ad cover's cold-start gap:** with the switch on, the person covers hide it a moment later. With the switch off, nothing would.

## Amended by 0060 (2026-12-20): Android 11 to 13

- A full-screen ad is now a special case on Android 11 to 13 too. Reels and Sponsored posts are not.
- So the switch may go off there while Cover full-screen ads is on and the mode covers first.

| Mode, phone, build | Refused when |
| --- | --- |
| Android 11 to 13, Cover risky moments first or Cover every change first | Cover full-screen ads is off |
| Android 11 to 13, Blur after it shows | Always |

- The section "Android 11 to 13" above no longer holds. Checking people only in ads there is now the switch-on behaviour: the ad is covered and peeked at.
- The dialog for Android 11 to 13 now says: "On Android 13 and older, without Hide people while scrolling, the shield checks people only in full-screen ads. Cover full-screen ads is off now, so the shield would do nothing. You can pause the shield instead, until you turn it back on."
- Arabic: «في أندرويد 13 وما قبله، من دون «إخفاء الأشخاص أثناء التمرير» لا يفحص ستر الشاشة الأشخاص إلا في إعلانات ملء الشاشة. ولا تعمل «تغطية إعلانات ملء الشاشة» الآن، فلن يفعل ستر الشاشة شيئًا. ويمكن بدلًا من ذلك إيقافه مؤقتًا حتى استئنافه يدويًا.»
- On Android 11 to 13 in Blur after it shows, the Blur dialog shows.

## Amended by 0050 (2026-12-23): the Arabic name

- The switch is now «إخفاء الأشخاص أثناء الاستخدام العادي» in Arabic. With it off, no person is checked outside the special cases, also when the screen is still. «أثناء التمرير» did not say that. The English name stays.
- The Arabic texts quoted above are the earlier ones. The current ones are in the string files.
