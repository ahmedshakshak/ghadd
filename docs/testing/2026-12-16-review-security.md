# Ghadd review: security, privacy, Play, licenses (main @ a700fc8)

## High

1. **Home skips the disclosures (Play VPN and Accessibility policy).** Onboarding writes `vpnDisclosureAccepted` and `shieldDisclosureAccepted` (OnboardingViewModel.kt:95,106). No code reads them. A user taps "Not now", then Home's Start (HomeScreen.kt:144 → Platform.kt:37 `VpnService.prepare`). The system VPN dialog opens with no disclosure. "Accessibility settings" (HomeScreen.kt:152, KeepRunningScreen.kt:41) does the same. This breaks decision 0026. Fix: gate both buttons on the flags; show the disclosure first.

## Medium

2. **A bad safe-search target crashes the whole process (VPN and shield).** Targets get a blank check only (SafeSearchRules.kt:23; Go safesearch.go:65 has none). DnsQueryHandler.kt:149 encodes the target outside the IOException catch (:83). DnsWriter.kt:79 throws for a label over 63 bytes. TunnelLoop.kt:62 runs it in a scope with no handler (GhaddVpnService.kt:236). Result: a crash on every Google or YouTube lookup, after each restart. Trigger: a safesearch.yaml typo or a tampered release. Fix: validate targets with `encodeName` in both parsers; catch `Exception` in `resolve()`.
3. **Proprietary Google libraries ship in both flavors.** LiteRT pulls play-services-basement 18.4.0, play-services-tasks, asset-delivery, core-common and ai-delivery. The merged manifests (play = apk) hold `com.google.android.gms.version` and `PlayCoreDialogWrapperActivity`. docs/store/fdroid.md:116 says "NonFreeDep: No". F-Droid will reject it. The AGPL binary carries non-free code with no section 7 exception. Fix: exclude groups `com.google.android.gms` and `com.google.android.play` from litert (core/detection/build.gradle.kts:34-35), then test; or add the exception and declare NonFreeDep.
4. **The model NOTICE never ships.** FetchModelsTask (core/detection/build.gradle.kts:97-106) fetches models.json and the .tflite files only. AboutScreen.kt shows no model credits and no library licenses. Decision 0025:84 requires NOTICE.txt on screen. TinyCLIP (MIT) and Open Images (CC BY) attribution are license terms. Fix: bundle NOTICE.txt; render it and the Apache-2.0 library notices on About.
5. **Signing secrets reach every release step.** release.yml:23-28 puts the keystore and passwords in job env. Third-party actions (setup-android@v4 :42, setup-gradle@v6 :45) see them. A hijacked tag can steal the update key. Fix: set them only on "Prepare signing" and the Gradle step. Tag pins versus SHA pins: judgment call.

## Low

6. **The play app does not enforce decision 0007 itself.** `AD_LISTS_ALLOWED` only hides ads lists in the UI (ListsViewModel.kt:108, AboutViewModel.kt:39). ListResolver.kt:15-27 loads any list whose manifest `allowedIn` has play. A bad manifest adds a hidden ad block list the user cannot switch off. Fix: drop `kind=BLOCK, category=ads` for PLAY in ListResolver.
7. **One bad list file turns all lists off.** Manifest.kt:50-52 lets a list be named `manifest.json`. SelectiveInstaller.kt:52-53 then overwrites it. BlocklistStore.kt:81-87 maps the error to an empty matcher, silently. Fix: reserve those names; skip one bad list, keep the rest. Needs a bad release (unconfirmed in practice).
8. **blocklists.yml token exposure.** `contents: write` is workflow-wide (:8-9). Checkout persists the token (:15) while `make lists` fetches third-party content. Fix: `persist-credentials: false`; split compile (read) and publish (write).
9. **Release models are not pinned.** The signed APK bundles whatever `models-latest` holds at build time (build.gradle.kts:149-152). Nothing in git ties the binary to its model. Fix: pin a dated tag and sha256 in the repo.
10. **CNAME cloaking passes.** Forwarded answers are not checked (DnsQueryHandler.kt:100-105). An allowed name with a CNAME to a blocked name resolves. Fix: match CNAME targets; block on a hit.

## Checked and clean

DNS parser, packet codec, zip traversal and size cap, .ghbl and ad_rules checks. Immutable explicit PendingIntents; protected exported components. No `isAccessibilityTool`, gestures or `performAction`. Play manifest: no QUERY_ALL_PACKAGES, battery-exemption or dataSync. Backup off. No analytics. Release logs and notifications name no domains or apps. No `${{ }}` in `run:`, no `pull_request_target`.
