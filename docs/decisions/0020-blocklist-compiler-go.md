# 0020. Blocklist compiler in Go

- **Status:** Accepted
- **Date:** 2026-12-15
- **Type:** Technical
- **Affects:** `tools/blocklist-compiler`, `blocklists/lists.yaml`, `docs/architecture/blocklist-format.md`, CI and `Makefile`

## Context

The app needs `.ghbl` files and a manifest per build (decisions 0004, 0007, 0010). Something must download, parse, normalize, hash and write them. The contract is `docs/architecture/blocklist-format.md`.

## Decision

- The compiler is a Go 1.26 command in `tools/blocklist-compiler` (`cmd/ghbl`).
- Two dependencies:
  - `gopkg.in/yaml.v3`: reads `lists.yaml` (MIT and Apache-2.0).
  - `golang.org/x/net/idna`: converts internationalized names to punycode (BSD-3-Clause).
  - Both are AGPL-compatible. `golang.org/x/text` comes in indirectly (BSD-3-Clause).
- CLI, run from `tools/blocklist-compiler`:
  - Compile: `go run ./cmd/ghbl -config ../../blocklists/lists.yaml -root ../.. -out ../../dist/blocklists`
  - Check sources only: add `-check-urls`. It prints a table and exits non-zero if any URL fails.
- Output is `<out>/<build>/<id>.ghbl` and `manifest.json` for `play`, `apk` and `ios`. A list absent from `allowedIn` is never written for that build.
- The compiler also expands `blocklists/safesearch.yaml` (`hosts_from: google-domains` becomes `www.<d>` and `<d>`; hosts lowercased, sorted, deduped) into `safesearch.json` next to each `manifest.json`. Content is the same in every build. `manifest.json` does not list it. The `-safesearch` flag overrides the path (default: next to `-config`).
- `apps` entries compile as category `apps`, kind `block`, allowed in all builds, off by default, license `AGPL-3.0`.
- Golden fixture: `docs/architecture/blocklist-golden.txt` and `blocklist-golden.ghbl`. A Go test rebuilds the `.ghbl` and compares bytes. Kotlin tests will read the same files.
- `dist/` is not committed.

## Consequences

- One static binary, no runtime to install in CI.
- Kotlin and Go share test vectors and the golden file, so format drift fails a test.
- A source that fails to download, or parses to zero domains, fails the whole compile.
- Changing the format needs a new version number and a new golden file.

## Alternatives considered

- **Kotlin or Gradle task:** slower startup, and the Android build would depend on the network.
- **Python script:** needs a runtime and a pinned environment; no single binary for CI.
- **Shell with awk:** no safe punycode or binary writing.
