# 0008. YouTube Restricted Mode default: Moderate

- **Status:** Accepted
- **Date:** 2026-12-15
- **Type:** Business
- **Affects:** `blocklists/safesearch.yaml`, `core:dns` (`SafeSearchRules`), `app` settings

## Context

The filter forces YouTube Restricted Mode by DNS rewrite. YouTube has two levels: Moderate (`restrictmoderate.youtube.com`) and Strict (`restrict.youtube.com`). Strict also hides many harmless lectures and news videos.

## Decision

Default to **Moderate**. A family profile can switch to **Strict**. Google, Bing and DuckDuckGo always use their strict safe search.

## Consequences

- Fewer users turn the filter off because lectures disappear.
- Restricted Mode hides only what Google calls explicit. Immodest content still needs the shield.

## Alternatives considered

- **Strict for everyone:** too many false blocks; users would turn the filter off.
