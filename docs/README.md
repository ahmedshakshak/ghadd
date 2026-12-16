# Ghadd docs

Start here. Agents: read this, then `AGENTS.md`, then the decisions that affect your module.

## Product

- [Product spec](https://claude.ai/artifact/4REeNZKGN11RXMg8UVyBry): features, research, store policy, release plan.
- [Handover](HANDOVER.md): current status, next steps, known risks.
- [Competitor research](research/competitors.md): what other filters do, and lessons for v1.

## Architecture

- [Overview](architecture/overview.md): modules, dependencies, key flows.
- [Blocklist format](architecture/blocklist-format.md): `.ghbl` binary format and `manifest.json`. A contract.
- [Blocklist test vectors](architecture/blocklist-test-vectors.json): FNV-1a hashes that Go and Kotlin tests must pass.
- [Safe-search format](architecture/safesearch-format.md): `safesearch.json` rewrite rules. A contract.
- [Ad rules format](architecture/ad-rules-format.md): `ad_rules.json` for the shield. A contract.
- [Model format](architecture/model-format.md): `models.json` and the `.tflite` inputs and outputs. A contract.

## Decisions

- [Decision index](decisions/README.md): every accepted decision.
- [Template](decisions/0000-template.md).

## Store and release

- [Play Console answers](store/play-console.md), [disclosures](store/play-disclosures.md), [privacy policy](store/privacy-policy.md).
- [Signing](store/signing.md), [release checklist](store/release-checklist.md), [F-Droid](store/fdroid.md).

## Testing

- [Real-phone test guide](testing/real-phone-test-guide.md): install, checklist, measurements, release gate, report template.
- [Emulator: domain filter](testing/2026-12-16-emulator-domain-filter.md), [emulator: regression](testing/2026-12-16-emulator-regression.md), [emulator: v1](testing/2026-12-16-emulator-v1.md), [emulator: shield](testing/2026-12-16-emulator-shield.md), [emulator: final regression](testing/2026-12-16-emulator-final.md), [accessibility pass](testing/2026-12-16-accessibility-pass.md).
- Reviews: [security, privacy, Play policy](testing/2026-12-16-review-security.md), [correctness](testing/2026-12-16-review-correctness.md).

## Configuration

- [`blocklists/lists.yaml`](../blocklists/lists.yaml): list sources, licenses, per-build defaults.
- [`blocklists/safesearch.yaml`](../blocklists/safesearch.yaml): safe-search DNS rewrites.
