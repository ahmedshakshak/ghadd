# Accessibility and UX pass (apk debug build, emulator-5554, Android 16)
Shots: /private/tmp/claude-501/s/017191989520/scratchpad/a11y/ (contact sheets from `exec-out screencap -p`).

## Checked
Screens: onboarding, Home, Settings, Block lists, Apps the shield ignores, Recent activity, Apps the filter skips, Keep the shield running, About, Licenses. Diagnostics shares the same scaffold as About.
- Font scale 1.0, 1.3 and 2.0: Home, Settings, Block lists, Recent activity (`f10-*`, `f20-*`). Text wraps and every screen scrolls. Onboarding keeps its buttons fixed and scrolls the body (`small-onb`).
- Dark theme (`dark-sheet`): Home, Settings, Recent activity. Contrast fine. No hard-coded colors outside the theme.
- Arabic and RTL (`ar-*`): Home, Settings, Recent activity, About. Layout mirrors. The app has no directional icons (all controls are text).
- Small screen 720x1280 at density 320 and font 1.3 (`small-*`): Home, Recent activity, onboarding. No clipping.
- Copy: terms stay filter, shield, pause (Arabic: مرشّح, درع, إيقاف مؤقت). No blaming text found.

## Fixed
1. Headings: top-bar titles, section titles, the Protection card title, info-card titles and onboarding step titles now carry `heading()`.
2. Decorative parts hidden from TalkBack: bullet dots, the onboarding progress bar (the "Step x of y" text says the same).
3. Touch targets: switch, radio and settings-link rows are at least 48 dp tall. Settings links now have the Button role.
4. Recent activity: "Always allow", "Remove" and "Clear" say which site or list they act on. Each row puts the domain on its own line, so a long name no longer breaks mid-word at font 2.0.
5. Bidi: app names, domains, versions, licenses and list attributions are wrapped in a bidi isolate inside sentences. URLs always read left to right. The Arabic model lines no longer lose their closing period to the wrong side.
6. Home status lines (name + value) are read as one item.

## Tests
`AccessibilityTest` (Robolectric): headings on Home, Settings, onboarding and activity; switch role and on/off state; 48 dp rows; Button role on settings links; hidden progress bar; content descriptions that name the site. `BidiIsolationTest`: isolates in Arabic.

## Left as is
- Delay options read "10 s" (Arabic "ث"). TalkBack says "10 s". Fine for now.
- Diagnostics entry (long-press on version) stays hidden from TalkBack (decision 0035).
- The in-app "Back" is a text button, not an icon, so it has a label already.
