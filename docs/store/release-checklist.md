# v1 release checklist

Order: GitHub APK first, then F-Droid (optional, slow), then Play (decisions 0011 and 0015: an APK release means a Play rejection does not block launch). Mark each box when done. Steps marked **(you)** need your own accounts or secrets. Decision: `docs/decisions/0037-release-channels-and-signing.md`.

## A. Before any release

- [ ] `main` is green in CI (`ktlintCheck lint test assemblePlayDebug assembleApkDebug`).
- [ ] The shield passed the real-phone test (handover step 11).
- [ ] The Play fallback switch works (decision 0011). Build `play` with ad covering off: `cd android && ./gradlew assemblePlayDebug -Pghadd.adCoverAllowed=false`. Install it on a test phone with Android 14 or later, and check:
  - [ ] A full-screen test ad is not covered. A person in the ad is covered.
  - [ ] A Sponsored post is not covered first.
  - [ ] Settings → Screen shield → Advanced shows no ad rows and no Sponsored row. "Hide people while scrolling" cannot go off.
  - [ ] Home says whom the shield hides. It never says "Covers full-screen ads."
  - [ ] With "Help improve detection" on, logcat (tag `GhaddDebug`) shows `skip ad_cover_not_allowed` for the ad.
  - [ ] Then install the normal `play` build again. Without the property, both flavors cover ads.
- [ ] Models are published and `android/core/detection/models.lock.json` names the dated `models-YYYYMMDD` release to ship, with its four sha256 values (decision 0040). The release build fails if they do not match. Their licenses are written down (see `fdroid.md`, section 5).
- [ ] Block lists are published (`lists-latest` has `play.zip`, `apk.zip`). The `play.zip` holds no ad-network list (decision 0007).
- [ ] `versionName` and `versionCode` in `android/app/build.gradle.kts` are set for the release (`versionName = "1.0.0"` for tag `v1.0.0`). The release workflow fails if the tag and `versionName` differ. `versionCode` goes up on every release.
- [ ] `fastlane/metadata/android/*/changelogs/<versionCode>.txt` exists for this `versionCode`.
- [ ] The README says which APK to pick (decision 0030) and that GitHub, Play and F-Droid builds cannot update each other.
- [ ] The merged `play` manifest has no unused foreground service permission (`dataSync`, see `play-console.md`, section 4).
- [ ] The accessibility config does not declare `isAccessibilityTool`.
- [ ] The in-app disclosure text equals `play-disclosures.md` sections 1 to 3.

## B. Signing and secrets (you)

- [ ] Release keystore created and backed up twice (`signing.md`, sections 2 and 3).
- [ ] The four GitHub secrets set (`signing.md`, section 4).
- [ ] Certificate SHA-256 fingerprint written down in your password manager.

## C. Privacy policy hosting

Decision: `docs/decisions/0051-privacy-policy-on-github-pages.md`. The final URL is `https://ahmedshakshak.github.io/ghadd/privacy/`.

- [ ] Turn on GitHub Pages: Settings, Pages, Source "GitHub Actions" (build type "workflow"). (you)
- [x] The contact email is `ghadd.support@gmail.com`. It is filled in, in English and Arabic.
- [ ] Push to `main`. The `pages.yml` workflow builds `site/` and the policy with `tools/site/build_site.py`, then deploys.
- [ ] The build fails on purpose if `<CONTACT EMAIL>` or `<DATE>` ever comes back. No placeholder page can go live.
- [ ] Open the URL. It needs no login. It shows both languages, English then Arabic.
- [ ] The app's About screen links to the URL ("Privacy policy"). This is done in the app.
- [ ] Add the URL to the Play listing and the README.
- [ ] The text still matches the code and `play-console.md`, section 5.
- [ ] After any policy edit, change "Last updated" in both languages. Push to deploy again.

## D. Release 1: GitHub APK

- [ ] Tag the commit: `git tag v1.0.0` then `git push origin v1.0.0` (you).
- [ ] The Release workflow is green. Check the logs have no "Signing secrets are missing" warning.
- [ ] The GitHub release has four APKs (arm64-v8a, armeabi-v7a, x86_64, universal) and `SHA256SUMS.txt`.
- [ ] Verify one APK with `apksigner verify --print-certs`. The fingerprint equals yours.
- [ ] Install the universal APK on a clean test phone (Android 11, 14, and the newest you have). Test:
  - [ ] Onboarding, both disclosures, Agree and Not now.
  - [ ] Android 13+ "Restricted setting" step for a sideloaded accessibility service.
  - [ ] VPN start, a blocked name, safe search, Stop, Pause and Resume.
  - [ ] Shield: Blur after it shows, Cover risky moments first, close-button gap, pause (15 min, 1 h, custom, until turned back on), apps the shield ignores.
  - [ ] Arabic and RTL.
- [ ] Edit the release notes. Mark it a pre-release if you want a soft launch.

## E. F-Droid (optional, slow)

- [ ] Read `docs/store/fdroid.md`. Settle the model-file question (section 3) first.
- [ ] Add the screenshots and icon under `fastlane/metadata/android/*/images/` (no people).
- [ ] Open a merge request to `fdroiddata` with the recipe. Expect review questions about native libraries and the DNS resolvers.

## F. Release 2: Google Play (you)

Account and app:

- [ ] Play Developer account is verified (identity check).
- [ ] A personal account created after 13 November 2023 needs a closed test first: at least 12 testers opted in for 14 days (`play-console.md`, section 8). Plan at least two weeks.
- [ ] Create the app: name, default language, free, app (see `play-console.md`, section 1).
- [ ] Enroll in Play App Signing (`signing.md`, section 5).

Forms (copy from `play-console.md`):

- [ ] Privacy policy URL.
- [ ] VpnService declaration (section 2).
- [ ] Accessibility API declaration and the video link (section 3). Record the video first.
- [ ] Foreground service declarations (section 4).
- [ ] Data safety (section 5).
- [ ] Content rating, target audience 18+, ads: none (section 6).
- [ ] Store listing in English and Arabic, screenshots without people (section 7).
- [ ] Reviewer notes from sections 2 and 8.

Release:

- [ ] Upload the AAB from the Release workflow artifacts to an internal or closed test track first. Before the public release, run the Release workflow by hand (Actions, Release, Run workflow). It builds the signed AAB as an artifact and makes no GitHub release.
- [ ] Install from the test track on a real phone and repeat the tests in D.
- [ ] Promote to production with a staged rollout (for example 20 percent).
- [ ] Watch the policy status page and your email for review messages.
- [ ] If ad covering is rejected, follow the fallback plan (`play-console.md`, section 8): set `AD_COVER_ALLOWED` to false in the `play` flavor only.

## G. After launch

- [ ] Check Play vitals and GitHub issues daily for the first week.
- [ ] Add the three store links and the signing fingerprints to the README.
- [ ] Record the release in `docs/HANDOVER.md` (the lead agent does this).
