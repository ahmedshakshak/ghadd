# Safe-search rules format (`safesearch.json`, v1)

Contract between `tools/blocklist-compiler` (Go, writes) and `android/core/dns` (Kotlin, reads `SafeSearchRules`). See decisions 0008 and 0022.

## Source and generation

- Maintainers edit `blocklists/safesearch.yaml`.
- The compiler expands it into `safesearch.json` next to each build's `manifest.json` (decision 0020). The content is the same in every build. `manifest.json` does not list it.
- `hosts_from: google-domains` becomes `www.<domain>` and `<domain>` for each entry of `google-domains`.
- Hosts are normalized like blocklist entries (`blocklist-format.md`), then sorted and deduplicated.

## Shape

```json
{
  "version": 1,
  "rules": [
    {
      "id": "google",
      "target": "forcesafesearch.google.com",
      "hosts": ["google.ad", "google.com", "www.google.com"]
    },
    {
      "id": "youtube",
      "target": "restrictmoderate.youtube.com",
      "strictTarget": "restrict.youtube.com",
      "hosts": ["m.youtube.com", "www.youtube.com"]
    }
  ]
}
```

| Field | Type | Meaning |
| --- | --- | --- |
| `version` | int | Format version. Readers reject any value other than 1. |
| `rules[].id` | string | Stable id. Unique. Shown in `DnsEvent.listId` for rewrites. |
| `rules[].target` | string | Host whose records answer queries for `hosts`. |
| `rules[].strictTarget` | string, optional | Used instead of `target` when the user picks strict YouTube (`YouTubeRestriction.STRICT`). Only YouTube has one today. |
| `rules[].hosts` | string array | Exact host names to rewrite. Not empty. |

Unknown keys are ignored, so v1 can gain optional fields.

## Rules the reader enforces

- Ids are unique and not blank.
- Targets (`target`, `strictTarget`) are host names: ASCII letters, digits and hyphens, labels of 1 to 63 bytes that do not start or end with a hyphen, at most 253 bytes, one optional trailing dot. The compiler checks the same rule (decision 0041).
- A host appears in one rule only. Matching ignores ASCII case and one trailing dot.
- A host matches exactly. Subdomains are not rewritten: `images.google.com` is not covered by `google.com`.
- No `target` or `strictTarget` is itself a rewritten host, so rewrites cannot loop.

A file that breaks a rule throws `SafeSearchFormatException`. The caller should then keep its previous rules.

## Behavior in the app

See decision 0022. In short: a query for a host gets a CNAME to the target plus the target's records. HTTPS and SVCB queries for a host get NODATA.
