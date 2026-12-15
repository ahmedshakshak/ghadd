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

## Decisions

- [Decision index](decisions/README.md): every accepted decision.
- [Template](decisions/0000-template.md).

## Configuration

- [`blocklists/lists.yaml`](../blocklists/lists.yaml): list sources, licenses, per-build defaults.
- [`blocklists/safesearch.yaml`](../blocklists/safesearch.yaml): safe-search DNS rewrites.
