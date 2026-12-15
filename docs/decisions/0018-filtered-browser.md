# 0018. Filtered browser (v2)

- **Status:** Accepted
- **Date:** 2026-12-15
- **Type:** Technical
- **Affects:** future `feature:browser`, future iOS browser

## Context

The browser is the only image filter on iOS, and an option on Android for Strict mode without choppy scrolling. It must stay within store rules and YouTube's terms.

## Decision

- **Android:** WebView. Native code fetches each image in `shouldInterceptRequest`, checks it, then returns the image or a placeholder. This is truly fail-closed. Option: run HaramBlur's extension in GeckoView.
- **iOS:** WKWebView. A page script hides all media; native code checks each image and returns a verdict.
- Run detection natively, not inside the page.
- **Never block YouTube's own ads.** Filter the people in them instead.
- **Never download or cache video streams.**
- YouTube works signed out, because Google blocks sign-in in embedded browsers.

## Consequences

- No unsafe pixels reach the screen on Android.
- On iOS, images download twice.
- Describe the app as a filtered browser, not a YouTube client.

## Alternatives considered

- **Script-only filtering in the page:** slower and not fail-closed.
- **Block YouTube ads:** breaks YouTube's terms and risks store removal.
