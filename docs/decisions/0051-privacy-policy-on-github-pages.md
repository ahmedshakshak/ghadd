# 0051. Privacy policy on GitHub Pages, data safety declares DNS lookups

- **Status:** Accepted
- **Date:** 2026-12-17
- **Type:** Policy
- **Affects:** `site/`, `tools/site/`, `.github/workflows/pages.yml`, `docs/store/privacy-policy.md`, `docs/store/play-console.md` section 5, `docs/store/play-disclosures.md` section 6, `docs/store/release-checklist.md` section C, the About screen in `app`

## Context

Play and F-Droid need a public privacy policy page. A source file view on GitHub is not a page about the app. The data safety form needs one answer for the DNS lookups.

## Decision

- Host the policy at `https://ahmedshakshak.github.io/ghadd/privacy/`, built from `docs/store/privacy-policy.md` by `tools/site/build_site.py` and deployed by `pages.yml`.
- The build fails while `<CONTACT EMAIL>` or `<DATE>` is left in the text.
- The contact is `ghadd.support@gmail.com`.
- The About screen links to the URL.
- The data safety form declares the DNS lookups as web browsing history, sent to a service provider, optional and not stored. The short "no data collected" answer is not used.

## Consequences

- The policy markdown stays the single source. Editing it and pushing redeploys the page.
- The site has no trackers, no external scripts and no remote fonts.
- A policy change needs a new "Last updated" date in both languages.
- Pages must be turned on once, with build type "workflow".

## Alternatives considered

- **The rendered file on GitHub:** not a page about the app, and Play may refuse it.
- **A separate hosting service:** one more account and cost for a static page.
- **"No data collected" on the form:** depends on an exemption reading Google has not confirmed.
