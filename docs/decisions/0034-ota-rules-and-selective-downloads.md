# 0034. Over-the-air ad rules and selective list downloads

- **Status:** Accepted (missing-list retries amended by 0044; per-app lists also ship in the APK; 0057 reuses the check-then-rename pattern for one model file)
- **Date:** 2026-12-16
- **Type:** Technical
- **Affects:** `docs/architecture/blocklist-format.md` (manifest `extras`, release assets), `docs/architecture/ad-rules-format.md`, `tools/blocklist-compiler`, `.github/workflows/blocklists.yml`, `core:blocklist` (`Manifest`, `ManifestExtra`), `core:data` (`BlocklistStore`, `SelectiveInstaller`), `feature:vpn`, `app` (`GhaddApp.adRulesProviders`). Refines 0023.

## Context

Decisions 0009 and 0021 say fragile screen signals (ad SDK classes, Sponsored labels, Reels view ids) must update without a new app, but `ad_rules.json` shipped only in the APK. Also, each weekly refresh downloaded the whole build zip, 8.6 MB (`play`) to 12.6 MB (`apk`), mostly lists that are off by default.

## Decision

**Manifest `extras`.** `manifest.json` gets an optional `extras` array of `{id, file, sha256}`. The compiler adds `safesearch` (`safesearch.json`) and `ad-rules` (the shield's `ad_rules.json`, copied unchanged after a header check). Old manifests without it still parse; old apps ignore the key. Readers now also reject list or extra file names that are not flat, or that repeat.

**Ad rules over the air.** `BlocklistStore` installs `ad_rules.json` with the lists; `adRulesFile()` gives its path and `downloadedAdRules()` its text. The app hands it to the shield as an `AdRulesProvider` in `ShieldHost.adRulesProviders`. The shield's own selection (decision 0036) keeps the higher `version` that parses for this app, with ties to the download. A broken or too-new download never replaces good rules.

**Per-file release assets.** `ghbl -release` writes `<build>.zip` (kept for older apps) and every file of a build as `<build>-<file>`, including `<build>-manifest.json`. The workflow uploads the manifests last, so a client that reads a new manifest finds the new files, and deletes assets of removed lists. Dated releases keep only the zips.

**Selective download.** `BlocklistStore.refresh()` reads the user's settings and:

1. Downloads `<build>-manifest.json`. On HTTP 404, or a manifest without the `safesearch` extra, it falls back to the zip.
2. Fails the whole update if any list is not allowed in this build (as 0023).
3. Fetches the enabled block lists, every allow and observe list (small; observe lists stay available when turned on offline), and the known extras.
4. Copies a file from the active set instead when its sha256 still matches. Otherwise downloads it and checks sha256, `.ghbl` format and count.
5. Activates the new set with the same atomic swap (0023).

`load()` skips an enabled list that is not downloaded yet and reports it in `LoadedLists.missingLists`, instead of failing the whole set. The running filter then forces one refresh for that set of missing lists (`ListFetchPolicy`); a new network allows one more try.

## Consequences

- A weekly refresh with default settings downloads only the default lists, and nothing that did not change. Turning a list on costs one manifest plus that list.
- Rules updates reach users within a week, with no app release. A field change still needs a new `minAppVersion` (0021).
- Turning a list on while offline has no effect until a download works. The Lists screen does not show this yet.
- Two contract files changed; both Go and Kotlin sides and their tests changed with them.
- More release assets (about 80). GitHub allows far more.
- During the upload, a client can read an old manifest and a new file. The hash check fails and the old set stays, as before.

## Alternatives considered

- **A second rules picker outside the shield:** the shield already chooses among its sources (0036); one place is enough.
- **Separate download for `ad_rules.json`:** a second URL, schedule and verification path. Shipping it as a manifest extra reuses all of 0023.
- **Lists as extras too:** lists already have their own manifest entries with counts and licenses.
- **One zip per list:** zipping `.ghbl` hashes barely shrinks them; plain files are simpler.
- **HTTP conditional requests (ETag) on the zip:** saves bandwidth only when nothing changed, and GitHub redirects to signed URLs that make ETags unreliable.
- **Drop the zip:** breaks every app installed before this change.
