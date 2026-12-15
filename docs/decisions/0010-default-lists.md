# 0010. Default blocklists per build

- **Status:** Accepted
- **Date:** 2026-12-15
- **Type:** Business
- **Affects:** `blocklists/lists.yaml`, `blocklists/curated/`, `tools/blocklist-compiler`, `core:data`, `app` settings

## Context

No open Islamic-specific blocklist exists. The defaults must be built from general lists, and must respect each build's store policy (see 0007).

## Decision

`blocklists/lists.yaml` is the source of truth for lists and defaults. In short:

- **On in every build:** HaGeZi NSFW, UT1 lingerie and mixed adult, HaGeZi Gambling mini, UT1 dating (with a curated Muslim-marriage-apps allowlist), HaGeZi Threat Intelligence mini, HaGeZi DoH-only, HaGeZi "SafeSearch not supported".
- **Ads:** HaGeZi Multi Normal on in `apk`; Multi Light on in iOS; never in `play`.
- **Off, user can enable:** HaGeZi Pro, Gambling full, Anti-Piracy, full DoH/VPN/proxy bypass list.
- **Per-app blocks** (TikTok, Instagram, Snapchat, Facebook, X, Reddit, music apps): off by default.
- **Never:** newly registered domains.

About 320,000 domains are on by default in `play` and about 500,000 in `apk` and iOS.

## Consequences

- New categories need only a `lists.yaml` entry, no code change.
- HaGeZi lists are GPL-3.0 and UT1 is CC BY-SA 4.0. The app downloads them at runtime and shows attribution. They are not bundled in the APK.
- Every URL in `lists.yaml` must be verified by the compiler work (handover step 5).

## Alternatives considered

- **OISD lists:** kept as possible stricter options; HaGeZi has finer categories.
- **Bundle lists in the APK:** creates license obligations and stale lists.
