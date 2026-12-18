# Ad rules format (`ad_rules.json`)

Contract between maintainers (write) and `android/core/policy` `AdRules` (read). See decisions 0009, 0011, 0014 and 0021.

The file lives at `android/feature/shield/src/main/assets/ad_rules.json`. The app ships it and can replace it over the air. Ad screens and labels change often, so they live here, not in code.

## Over the air (decision 0034)

The weekly list workflow copies this file, unchanged, into every list release as the `ad-rules` extra of `manifest.json` (`blocklist-format.md`). The app installs it with the lists and checks its `sha256`. `BlocklistStore.downloadedAdRules()` (`core:data`) reads it, and the app passes it to the shield as an `AdRulesProvider` (`ShieldHost.adRulesProviders`). The shield parses it and its bundled asset and keeps the higher `version` that this app can read; on a tie the download wins (decision 0036). So a rules change reaches users within a week of merging, without an app release.

## Versions

| Field | Meaning |
| --- | --- |
| `version` | Revision of the rules. Increase it by one on every published change. The app keeps the highest version it can read. |
| `minAppVersion` | Lowest app `versionCode` that can read this file. Raise it when you add a field or change a meaning. |

The parser reads `minAppVersion` first. An older app rejects the file and keeps its current rules. It never half-reads a newer file.

## Fields

All fields are required unless marked optional. Unknown fields make the file invalid.

```json
{
  "version": 1,
  "minAppVersion": 1,
  "adScreens": [
    {
      "sdk": "Pangle",
      "classNames": ["com.bytedance.sdk.openadsdk.activity.TTFullScreenVideoActivity"],
      "rewardedClassNames": ["com.bytedance.sdk.openadsdk.activity.TTRewardVideoActivity"]
    }
  ],
  "sponsored": [
    {
      "app": "Instagram",
      "packages": ["com.instagram.android"],
      "labels": { "en": ["Sponsored"], "ar": ["مُموَّل"] }
    }
  ],
  "shortVideo": [
    {
      "app": "Instagram Reels",
      "packages": ["com.instagram.android"],
      "classNames": [],
      "viewIds": ["com.instagram.android:id/clips_viewer_view_pager"],
      "contentDescriptions": []
    }
  ],
  "closeLabels": { "en": ["Close", "Skip ad"], "ar": ["إغلاق"] },
  "closeSymbols": ["×", "✕"],
  "closeViewIdWords": ["close", "skip"]
}
```

| Field | What it matches |
| --- | --- |
| `adScreens[].sdk` | Display name of the ad SDK. Unique. |
| `adScreens[].classNames` | Full-screen ad window classes. Matched against the class name of a window state change. |
| `adScreens[].rewardedClassNames` | Optional. Windows that only show rewarded ads. These stay covered with a countdown (0014). |
| `sponsored[].packages` | Apps the labels apply to. A package appears in one entry only. |
| `sponsored[].labels` | Sponsored labels per language. A node whose text or content description equals one is a Sponsored post. |
| `shortVideo[].packages` | Apps with Reels or Shorts. A package appears in one entry only. |
| `shortVideo[].classNames` | Optional. A window of this class is a short-video player. |
| `shortVideo[].viewIds` | Optional. A node with this view id marks a short-video player while the user sees it and it fills half the window or more (2026-12-18: Instagram keeps a hidden Reels page under the feed). Full form: `package:id/name`. |
| `shortVideo[].contentDescriptions` | Optional. A node with this content description marks a short-video player, with the same visible-and-large check. |
| `closeLabels` | Close and skip labels per language. Must have `en`. |
| `closeSymbols` | Close glyphs with no language, such as `×`. May be empty. |
| `closeViewIdWords` | Lowercase words. A view id whose name has one as a whole word is a close button. |

Each `shortVideo` entry needs at least one class name, view id or content description.

Language keys are lowercase ISO 639 codes: `en`, `ar`, `fr`, `tr`, `id`, `ms`, `ur`. The app matches every language at once. Ads often ignore the phone's language.

## Matching

Class names and view ids match exactly.

Labels match the whole text after normalization. "Sponsored" matches "SPONSORED", but not "Sponsored by Ali". Both the label and the on-screen text are normalized the same way:

1. Unicode NFKC, then lowercase (root locale).
2. Remove Arabic diacritics (U+064B to U+065F, U+0670) and tatweel (U+0640).
3. Fold alef with hamza or madda (آ أ إ ٱ) to bare alef (ا).
4. Fold Turkish dotless ı to i, and drop the combining dot (U+0307).
5. Fold curly apostrophes (‘ ’) to `'`.
6. Remove bidi and zero-width marks.
7. Collapse runs of whitespace to one space. Trim spaces and the separators `·`, `•`, `|` at both ends.

View id words: take the part after `:id/`. Split it at `_`, `.` and camelCase boundaries. `iv_close` and `closeButton` match `close`; `closed_captions` does not.

## Validation

The app rejects the whole file if any rule fails. It then keeps its current rules.

- Valid JSON. No unknown fields. Every required field present, with the right type.
- `version` and `minAppVersion` are at least 1.
- `adScreens`, `sponsored`, `shortVideo` and `closeLabels` are not empty.
- Class names are dotted Java names with a package, such as `a.b.C`.
- Package names are dotted, such as `com.instagram.android`.
- View ids have the form `package:id/name`.
- No string has leading or trailing spaces.
- No duplicates: SDK names, class names across all SDKs, packages within a section, labels within a list after normalization.
- No label is empty after normalization.
- `closeViewIdWords` are lowercase ASCII letters only.

`AdRulesTest` parses the shipped file on every build. A bad edit fails CI.

## Adding entries

1. Find the class name, label or view id on a real device. Use `adb shell uiautomator dump` or the Accessibility Scanner.
2. Add it to the right list. Bump `version`.
3. Run `./gradlew :core:policy:test`.
4. If you could not check it on a device, list it below.

## Unverified entries

Nobody has checked any entry on a device yet. The entries below are the least certain. Check them first.

**Ad screens**

- Unity Ads: `com.unity3d.ads.adplayer.FullScreenWebViewDisplay` (Unity Ads 4.x).
- Meta Audience Network: `com.facebook.ads.internal.ipc.RemoteANActivity`.
- AppLovin: `AppLovinFullscreenThemedActivity`, `AppLovinInterstitialActivity`.
- Liftoff Vungle: all three classes. The package moved between SDK 6 and 7.
- Mintegral: both classes. `MBRewardVideoActivity` may also show interstitial video, so it is not marked rewarded.
- Pangle: all five classes, and whether the two `TTReward*` classes show only rewarded ads.
- Chartboost: `com.chartboost.sdk.view.CBImpressionActivity` (SDK 9).
- Digital Turbine Exchange, Yandex Mobile Ads, Amazon Publisher Services, Start.io: all classes.

**Sponsored labels**

- Instagram "Ad" and its translations (`إعلان`, `Publicité`, `Reklam`, `Iklan`, `اشتہار`).
- Arabic `مُموَّل` and Urdu `سپانسر شدہ`, in both apps.
- Indonesian `Bersponsor` and Malay `Ditaja`.
- Facebook Canadian French `Commandité`.
- Facebook Lite (`com.facebook.lite`): it may not expose text to accessibility at all.
- YouTube `Sponsored` and `Ad`; X `Ad` and `Promoted`.

**Short video**

- Every entry. View ids and class names were not read from a current app build.
- YouTube: `reel_recycler`, `reel_player_page_container`, `reel_watch_player`.
- Instagram: `clips_viewer_view_pager`, `clips_video_container`.
- Facebook: `com.facebook.katana.activity.ImmersiveActivity`. It may also host photo and video viewers that are not Reels.
- TikTok: `MainActivity` and `DetailActivity`. These treat all of TikTok as short video, on purpose.

**Close labels**

- `Interstitial close button`: the AdMob close button's content description.
- `Skip video`, and every label that is not English.
