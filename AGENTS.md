# Agent rules for Ghadd

These rules apply to every AI agent and human working in this repository.

## 1. Read before you change anything

1. Read `docs/README.md` first. It indexes the product spec, architecture and every decision.
2. Before changing a module, read the decision records in `docs/decisions/` that list that module under "Affects".
3. If a change would contradict an accepted decision, stop and ask. Do not silently work around a decision.

## 2. Record every decision

- Any business or technical decision (a new dependency, a policy trade-off, a default value users will see, a store-policy choice, a data format) gets a decision record in `docs/decisions/`.
- Copy `docs/decisions/0000-template.md`, use the next free number, and add a line to the table in `docs/decisions/README.md`.
- A decision that replaces an older one marks the old record `Superseded by NNNN`. Never delete records.
- Keep records short: context, decision, consequences, alternatives considered.

## 3. Shared contracts

These files are contracts between components. Change them only with a decision record and matching updates on both sides:

| Contract | Producers | Consumers |
| --- | --- | --- |
| `docs/architecture/blocklist-format.md` (`.ghbl`, `manifest.json` with `extras`, release asset names) | `tools/blocklist-compiler` (Go), `.github/workflows/blocklists.yml` | `android/core/blocklist`, `android/core/data` (Kotlin) |
| `docs/architecture/blocklist-test-vectors.json` | spec | Go and Kotlin unit tests |
| `blocklists/lists.yaml` | maintainers | compiler, app defaults |
| `blocklists/safesearch.yaml` | maintainers | compiler, `android/core/dns` |
| `safesearch.json` (`docs/architecture/safesearch-format.md`) | `tools/blocklist-compiler` (Go) | `android/core/dns` (Kotlin) |
| `models.json` + `.tflite` (`docs/architecture/model-format.md`) | `ml/` export (`models.yml` workflow) | `android/core/detection` (`ModelSpec`) |
| `android/feature/shield/src/main/assets/ad_rules.json` (format: `docs/architecture/ad-rules-format.md`) | maintainers | `core:policy` (`AdRules`), shield; the compiler ships it over the air (decision 0034) |

## 4. Testing and automation

- Every change ships with tests. Pure logic lives in JVM-only modules (`core:*`) so it can be unit tested without a device.
- Run `make test` before pushing. CI runs the same targets on every push and pull request.
- Bug fixes start with a failing test.
- No network access in unit tests. Use fixtures in `src/test/resources` or `testdata/`.
- Keep the build green: lint, unit tests and both Android flavors (`play`, `apk`) must build.

## 5. Making things easy to extend

- New filter categories: add to `blocklists/lists.yaml`; no code change needed.
- New ad SDKs or Sponsored labels: add to `ad_rules.json`; no code change needed.
- New detection models: implement the `PersonDetector` / `FaceDetector` / `GenderClassifier` interfaces in `android/core/detection`.
- New platforms or features: new Gradle module under `feature/`, depending only on `core:*` modules.

## 6. Build flavors and store policy

- `play`: Google Play build. Must never ship ad-network blocklists (decision 0007).
- `apk`: GitHub Releases / F-Droid build. Ad-network lists enabled.
- Both cover full-screen ads. `AD_COVER_ALLOWED` is the Play fallback switch, true in both flavors (decision 0011).
- Anything that touches store policy (Accessibility, VPN, ads) needs a decision record.

## 7. Style

- Kotlin: official Kotlin style, ktlint. Go: gofmt, go vet. Python: ruff.
- Write docs in plain language: short sentences, no jargon without an explanation.
- Every new Arabic string follows decision 0050: its voice, gender-neutral forms, glossary, Latin digits and plurals.
- License: AGPL-3.0. Every new dependency must be AGPL-compatible; note its license in the decision record.
