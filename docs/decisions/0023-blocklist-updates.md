# 0023. Blocklist updates: download, verify, swap

- **Status:** Accepted (downloads refined by 0034: per-file assets, selective download, manifest extras; the pattern reused by 0057 for one model file)
- **Date:** 2026-12-15
- **Type:** Technical
- **Affects:** `android/core/data`, `.github/workflows/blocklists.yml`, `app` (scheduling), privacy text

## Context

The lists are GPL or CC BY-SA and are not bundled in the APK (0010). The app must fetch them, trust only checked bytes, and never store a list its build may not use (0007). A bad download must not break filtering.

## Decision

- **Source:** GitHub Releases of `ahmedshakshak/ghadd`. The weekly workflow publishes a dated release `lists-YYYYMMDD` (kept for history) and also updates a rolling release `lists-latest`. Assets of `lists-latest` are replaced on each run.
- **URL:** `https://github.com/ahmedshakshak/ghadd/releases/download/lists-latest/<build>.zip`, where `<build>` is `play`, `apk` or `ios`. The URL never changes.
- **Zip:** `manifest.json`, one `.ghbl` per list, `safesearch.json`. Flat names only. Entry names with a path, a duplicate name, or more than 256 MB unpacked fail the update.
- **Verification:** the manifest must parse. Every list must pass `Manifest.requireAllowed` for this build. If any list is not allowed (for example an ad list in `play`), the whole update fails. Every `.ghbl` must match its `sha256`, parse as a valid `.ghbl`, and have the manifest `count`. `safesearch.json` must be present. Files not in the manifest are deleted.
- **Atomic swap:** the zip is unpacked into a new `set-<id>` directory. Files are synced to disk. The `CURRENT` pointer file is replaced by one atomic rename. Older sets are deleted. Any failure deletes the new directory and keeps the old set.
- **Loading:** each enabled `.ghbl` is memory-mapped read-only. Allow lists always load. A block list loads if its id is in `blockedApps`, else if `listOverrides` sets it, else if `defaultOn` is true for the build. Before onboarding (no settings) only defaults load.
- **Interval:** the store offers `refresh()` and `refreshIfDue()` with a default minimum of 24 hours since the last install. WorkManager scheduling lives in `app`.
- **First run:** no list is installed. `load()` returns an empty matcher and `isFirstRun = true`. The VPN starts with safe search only (its file is also absent until the first download) and blocks nothing by list. The app should trigger a refresh as soon as the network is available.
- **Privacy:** a download shows the device IP address and the app's User-Agent to GitHub. No identifier, account or setting is sent. The privacy text must say this.

## Consequences

- Filtering keeps working with the last good set if GitHub is down, a release is broken, or a file is corrupt.
- A mispackaged `play` zip blocks all updates until the workflow is fixed. This is deliberate.
- A device can lag up to the weekly build plus the update interval.
- Each refresh downloads the whole zip, even if nothing changed. A conditional request can be added later.
- The `lists-latest` release is briefly inconsistent only while its assets upload. Clients verify hashes, so they fail safe.

## Alternatives considered

- **Own server or CDN:** costs money and adds a service to run.
- **Query the GitHub API for the newest release:** rate limits, and a larger privacy surface. A fixed URL is simpler.
- **Delete and recreate `lists-latest` each run:** leaves a window with no assets. Replacing assets in place does not.
- **Bundle lists in the APK:** license duty and stale lists (0010).
- **Sign the manifest:** not needed now. GitHub HTTPS and per-file hashes are the trust root. Revisit if lists move off GitHub.

## Reused by 0057 (2026-12-20): one model file on slow phones

The graphics chip model downloads with the same pattern: a fixed GitHub release URL, a sha256 check, then an atomic rename.

- Source: the models release the build pins, `releases/download/<tag>/gender-gpu.tflite`.
- Check: `sha256` and `size` from the bundled `models.json`. A wrong file is deleted.
- The part file lives outside the folder the app reads. It resumes with an HTTP range after a break.
- Scheduling: WorkManager, as `ListRefreshWorker`. The constraint is `UNMETERED`, not `CONNECTED`. Mobile data never downloads it.
- Privacy: GitHub sees the IP address and the User-Agent, as for the lists.
