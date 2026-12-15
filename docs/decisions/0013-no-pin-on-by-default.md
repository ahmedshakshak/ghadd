# 0013. No PIN or lock; on by default

- **Status:** Accepted
- **Date:** 2026-12-15
- **Type:** Business
- **Affects:** `app` onboarding and settings

## Context

Parental-control apps add PINs and waiting periods to stop users turning them off. This app is for adults who install it by their own choice.

## Decision

- **No PIN, lock or waiting period.** The filter is one tap from off.
- Protection is **on by default** after one system prompt per feature (VPN, Accessibility).
- Recommended lists are preselected. Users opt out, not in.

## Consequences

- Simple onboarding and settings.
- No protection against a user who wants to turn it off. This is intended.
- A family profile with a lock may come later, as a new decision.

## Alternatives considered

- **PIN or delayed off:** adds friction for the intended users and complexity in the app.
