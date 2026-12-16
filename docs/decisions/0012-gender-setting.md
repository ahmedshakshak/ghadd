# 0012. Gender setting: women, men or both

- **Status:** Accepted (amended by 0045: three choices, Women, Men, All people)
- **Date:** 2026-12-15
- **Type:** Business
- **Affects:** `core:model` (`GenderTarget`), `core:policy` (`HidePolicy`), `app` settings

## Context

Users differ in whom they want hidden. Gender from the body alone is uncertain (about 81%, see 0006).

## Decision

The user picks **women, men or both**. The app also offers:

- **Hide all people:** skips the gender check.
- **Per-app allowlist:** the shield ignores chosen apps.

## Consequences

- `HidePolicy` takes the target and the classifier's confidence, and leans toward hiding.
- "Hide all people" is also the honest answer when the classifier is weak.

## Alternatives considered

- **Women only:** does not serve all users.
