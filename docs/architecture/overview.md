# Architecture overview

Ghadd: Gaze Guard is a free, open-source (AGPL-3.0) filter for Android, with iOS later. It has two layers:

1. **Domain filter**: a DNS-only VPN on the phone that blocks domains from curated lists and forces safe search.
2. **Screen shield**: an Accessibility Service that detects people on screen, by gender, and blurs or covers them.

## Repository layout

| Path | Language | What it is |
| --- | --- | --- |
| `android/` | Kotlin | The Android app (Gradle multi-module) |
| `tools/blocklist-compiler/` | Go | Downloads and compiles blocklists into `.ghbl` files |
| `ml/` | Python | Model export (to TFLite) and the accuracy evaluation harness |
| `blocklists/` | YAML, text | List sources, safe-search rules, curated lists |
| `docs/` | Markdown | Spec, architecture, decisions, research |

## Android modules

Dependencies only point downward. `core:*` JVM modules hold all logic that can be tested without a device.

```
app
 ├── feature:vpn ──► core:dns ──► core:blocklist ──► core:model
 │       └──────────► core:data ──► core:model
 └── feature:shield ─► core:detection ─► core:policy ─► core:model
         └──────────► core:policy, core:data
```

| Module | Kind | Responsibility |
| --- | --- | --- |
| `core:model` | JVM | Shared types: `GenderTarget`, `ShieldMode`, `Distribution`, `FilterSettings`, `RiskLevel`, `BoundingBox` |
| `core:blocklist` | JVM | `DomainHash` (FNV-1a), `HashedDomainSet` (reads `.ghbl`), `DomainMatcher` (suffix matching, allowlists), `Manifest` |
| `core:dns` | JVM | IPv4/IPv6/UDP packet codec, DNS message codec, `FilterEngine` (block / rewrite / forward), `SafeSearchRules`, `DnsEvent` |
| `core:policy` | JVM | Shield decisions: `HidePolicy` (lean toward hiding), `RiskEvaluator` (Smart Strict triggers), `AdRules` (parses `ad_rules.json`), `CloseButtonFinder` logic over a node abstraction, `Tracker` (IoU) |
| `core:detection` | Android | `Detector` and `GenderClassifier` interfaces, the face path (`FaceDetector`, `FaceGenderClassifier`, `FaceAwareGenderClassifier`, decision 0043), LiteRT implementations, model asset loading |
| `core:data` | Android | `SettingsRepository` (DataStore), list download/update store (`BlocklistStore`, which also serves the over-the-air `ad_rules.json`) |
| `feature:vpn` | Android | `GhaddVpnService`, tunnel I/O loop, DoH upstream (OkHttp), `DnsEventBus` for the shield, `DnsActivityLog` (last 500 decisions, memory only) |
| `feature:shield` | Android | `GhaddAccessibilityService`, `CaptureScheduler`, `OverlayRenderer`, `ShieldController` |
| `app` | Android | Compose UI: onboarding, disclosures, settings; flavors `play` and `apk` |

## Key flows

**DNS query (feature:vpn)**: tunnel packet in → `core:dns` parses → `FilterEngine.decide(name, type)` (built-in protections, safe search, the user's allowed sites, then lists; allow lists such as `never-block` beat block lists) → `Block` (answer `0.0.0.0` / `::`, NXDOMAIN for DoH hosts), `Rewrite(target)` (resolve target upstream, answer CNAME + A/AAAA), or `Forward` (DoH upstream) → packet out. Every decision is emitted as a `DnsEvent` on the in-process bus and kept in the in-memory activity log. Ad-domain events reach the shield as early warnings (decision 0007).

**Screen (feature:shield)**: accessibility event → `RiskEvaluator` (window class names, Sponsored labels, Reels/Shorts, DNS ad events) → `CaptureScheduler` (≤3 fps, only on change) → `takeScreenshot` (or `takeScreenshotOfWindow` on Android 14+) → `Detector` → `Tracker` → `GenderClassifier` on new tracks → `HidePolicy` → `OverlayRenderer` (accessibility overlay, pass-through touches, cut-outs over close buttons and an ad's corners; a small touchable "Close ad" window that sends Back or Home only on the user's tap, decision 0014).

## Shared contracts

See the table in `AGENTS.md`.
