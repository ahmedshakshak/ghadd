# Architecture overview

Ghadd: Gaze Guard is a free, open-source (AGPL-3.0) filter for Android, with iOS later. It has two layers:

1. **Site filter**: a DNS-only VPN on the phone that blocks domains from curated lists and forces safe search.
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
| `core:policy` | JVM | Shield decisions: `HidePolicy` (lean toward hiding), `Votes` (a reveal needs two agreeing votes), `RiskEvaluator` (Smart Strict triggers), `AdRules` (parses `ad_rules.json`), `CloseButtonFinder` and `XShapeDetector` (a close button in the element tree, or an X in pixels), `AdCoverController` (when a covered ad may be revealed), `Tracker` (IoU) |
| `core:detection` | Android | `PersonDetector` (YOLO11n) and `GenderClassifier` interfaces, the face path (`FaceDetector` with BlazeFace, `FaceGenderClassifier`, `FaceAwareGenderClassifier`; one TinyCLIP 39M encoder with face and body heads, decision 0043), LiteRT implementations, model asset loading, pinned in `models.lock.json` |
| `core:data` | Android | `SettingsRepository` (DataStore), list download/update store (`BlocklistStore`, which also serves the over-the-air `ad_rules.json`) |
| `feature:vpn` | Android | `GhaddVpnService`, tunnel I/O loop, DoH upstream (OkHttp; Cloudflare first, Quad9 after 80 ms or on error; or the user's own DoH server with Cloudflare and Quad9 as stand-in; serve-stale cache), `FilterPause`, `FilterRestore` (back after a kill), `DnsEventBus` for the shield, `DnsActivityLog` (last 500 decisions, memory only) |
| `feature:shield` | Android | `GhaddAccessibilityService`, `CaptureScheduler`, `FrameAnalyzer`, `OverlayRenderer`, `ShieldController`, `ViewAnchors` and `ScrollPredictor` (covers follow scrolling), `FrontAppWatch`, debug reports (`DebugRecorder`, opt-in, decision 0046) |
| `app` | Android | Compose UI: first run with disclosures, Home (status, per-feature pause), settings by feature, lists, activity, reports; flavors `play` and `apk` |

## Key flows

**DNS query (feature:vpn)**: tunnel packet in → `core:dns` parses → `FilterEngine.decide(name, type)` (built-in protections, safe search, the user's allowed sites, then lists; allow lists such as `never-block` beat block lists) → `Block` (answer `0.0.0.0` / `::`, NXDOMAIN for DoH hosts), `Rewrite(target)` (resolve target upstream, answer CNAME + A/AAAA), or `Forward` (DoH upstream) → packet out. Every decision is emitted as a `DnsEvent` on the in-process bus and kept in the in-memory activity log. Ad-domain events reach the shield as early warnings (decision 0007).

**Screen (feature:shield)**: accessibility event → front app check (the launcher, recents, System UI and share sheets are never captured) → `RiskEvaluator` (window class names, Sponsored labels, Reels/Shorts) → `CaptureScheduler` (≤3 fps, only on change) → `takeScreenshot` (or `takeScreenshotOfWindow` on Android 14+) → `PersonDetector` and `FaceDetector` → `Tracker` → `GenderClassifier` on new tracks → `HidePolicy` → `OverlayRenderer` (accessibility overlay, pass-through touches). Between captures, covers follow their views (anchors, per-frame refresh, scroll shift). A full-screen ad is covered first, checked, and revealed after 3 safe checks in a row and at least 2 s; once anyone needs hiding, it stays covered until the ad ends. The ways out are cut-outs over the ad's own X, corner peeks 5 s after the ad opened, edges that open after the user's delay, and Android's own Back (decision 0014). The shield performs no accessibility actions.

## Shared contracts

See the table in `AGENTS.md`.
