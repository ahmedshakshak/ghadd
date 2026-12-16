# Blocklist binary format (v1)

Contract between `tools/blocklist-compiler` (Go, writes) and `android/core/blocklist` and `android/core/data` (Kotlin, read). See decisions 0004, 0023 and 0034.

## Domain normalization

Before hashing, every domain is normalized:

1. Trim whitespace and a single trailing dot.
2. Lowercase (ASCII only).
3. Internationalized names are converted to punycode (`xn--…`) by the compiler. The app hashes the name exactly as it appears in the DNS query, which is already punycode.
4. Reject entries that are empty, contain spaces, are IP addresses, or are `localhost`, `localhost.localdomain`, `local`, `broadcasthost`, `0.0.0.0`.
5. A leading `*.` or `||` / `^` (adblock syntax) is stripped; the entry then blocks the domain and all subdomains (all entries do).

## Hash

FNV-1a 64-bit over the UTF-8 bytes of the normalized domain.

- offset basis `0xcbf29ce484222325`, prime `0x100000001b3`.
- Test vectors: `blocklist-test-vectors.json`. Both implementations must pass them.

## File layout (`*.ghbl`)

All integers little-endian.

| Offset | Size | Field |
| --- | --- | --- |
| 0 | 4 | magic `GHBL` (ASCII) |
| 4 | 2 | version = 1 |
| 6 | 2 | flags = 0 (reserved) |
| 8 | 8 | count N |
| 16 | 8 × N | hashes, sorted ascending, unique |

About 8 MB per million domains. The app memory-maps the file and binary-searches it.

## Matching

A query name `a.b.example.com` is blocked by a list if the hash of any of these is in the list:
`a.b.example.com`, `b.example.com`, `example.com`, `com`.

Query names are not normalized like list entries. The app only lowercases ASCII letters and drops one trailing dot. It never rejects a query name: a label with a space, a `:` or raw UTF-8 cannot equal an entry, but its parent still matches. So `a b.example.com` is blocked when `example.com` is listed.

Allowlists use the same format and are checked first: if any suffix is allowed, the name is not blocked.

Observe lists use the same format and are checked last: a name on no allow or block list, with a suffix on an observe list, is forwarded as usual and reported as an event with the list's category (decision 0027).

Order: allow, then block, then observe. Within one kind, the most specific suffix wins.

Hash collisions (false positives) are about 1 in 3×10^13 per lookup at 500k entries; accepted.

## Manifest (`manifest.json`)

The compiler writes one manifest per build next to the `.ghbl` files:

```json
{
  "formatVersion": 1,
  "generatedAt": "2026-12-15T00:00:00Z",
  "lists": [
    {
      "id": "hagezi-nsfw",
      "category": "adult",
      "file": "hagezi-nsfw.ghbl",
      "count": 102345,
      "sha256": "…",
      "license": "GPL-3.0",
      "attribution": "HaGeZi DNS Blocklists, https://github.com/hagezi/dns-blocklists",
      "kind": "block",
      "defaultOn": { "play": true, "apk": true, "ios": true },
      "allowedIn": ["play", "apk", "ios"]
    }
  ],
  "extras": [
    { "id": "safesearch", "file": "safesearch.json", "sha256": "…" },
    { "id": "ad-rules", "file": "ad_rules.json", "sha256": "…" }
  ]
}
```

File names (`file`) are flat: no `/`, no `\`, not `.` or `..`. Each file name appears once in the whole manifest. Four names are reserved (decision 0041): no list and no extra is named `manifest.json` or `CURRENT`, and `safesearch.json` and `ad_rules.json` belong only to the `safesearch` and `ad-rules` extras. Readers reject a manifest that breaks this. List ids hold only `a-z`, `0-9` and `-`; the compiler checks them.

The app skips a single list file it cannot read and loads the others; it reports the list as missing, so the next refresh downloads it again (decision 0041). The `play` app also drops any `block` list of category `ads`, whatever `allowedIn` says (decision 0007).

`kind` is one of:

| `kind` | Effect of a match |
| --- | --- |
| `block` | The name is blocked (decision 0022 sets the answer). |
| `allow` | The name is never blocked, even if a block list has it. |
| `observe` | The name is forwarded normally. The app only emits a `DnsEvent` with the list's `category` (decision 0027). |

Readers reject any other value. A list not in `allowedIn` for a build must never be shipped or downloaded by that build. An `ads` list with kind `block` is never allowed in `play` (decision 0007); the compiler rejects it.

### `extras` (optional, decision 0034)

Data files that ship next to the lists. Manifests written before decision 0034 have no `extras`; readers treat that as an empty list. Old readers ignore the key.

| Field | Meaning |
| --- | --- |
| `id` | What the file is. Unique in the manifest. |
| `file` | Flat file name. |
| `sha256` | Lowercase hex SHA-256 of the file. |

| `id` | File | Format |
| --- | --- | --- |
| `safesearch` | `safesearch.json` | `safesearch-format.md` |
| `ad-rules` | `ad_rules.json` | `ad-rules-format.md`; the compiler copies the shield's asset unchanged |

Readers fetch the ids they know and may skip others. A zip must contain every extra its manifest names, with that hash.

## Release assets (decisions 0023, 0034)

The workflow publishes these on the rolling `lists-latest` release, for each build `<build>` (`play`, `apk`, `ios`):

| Asset | Content |
| --- | --- |
| `<build>.zip` | `manifest.json` and every file it names, flat. For app versions before decision 0034. |
| `<build>-manifest.json` | The same `manifest.json`. Uploaded last. |
| `<build>-<file>` | Each list and extra file, for example `play-hagezi-nsfw.ghbl` and `play-ad_rules.json`. |

The app downloads `<build>-manifest.json`, then only the files it needs, and checks each `sha256`. If `<build>-manifest.json` is missing (HTTP 404), or has no `safesearch` extra, it downloads `<build>.zip` instead.

## Golden fixture

`blocklist-golden.txt` lists 7 domains; `blocklist-golden.ghbl` is its exact compiled output. Kotlin tests must parse it and match these hashes.
