# Professional UI across the whole Android app (owner request), after the onboarding redesign

1. Design system first (ui/theme/): brand colours from the owner's logo (assets/logo-source.jpg: black and white) plus ONE accent (keep the app's teal), full Material 3 colour roles for light and dark, a typography scale (system default / Roboto Flex, or Inter if bundled as a font resource), an 8 dp spacing grid as tokens, corner radii and elevation tokens. Material Symbols icons used consistently.
2. Apply it everywhere:
   - App bar with the logo and app name.
   - Home: a status card ("Ready to record" / "Recording WhatsApp call 02:14" with a live timer and a clear Stop/Record button), then recent calls: app icon, contact name or number, time, duration, status chip (Recorded / Sent to desktop / Summarised / Failed).
   - Call detail: summary sections as cards, action items with checkboxes, transcript as You/Them bubbles with timestamps, an audio player (play/pause, seek, speed).
   - Settings grouped: Recording, Apps, Contacts & rules, Summary & sync (desktop pairing), Privacy, About (version, licences, diagnostics).
   - Polished empty states (illustration icon + one line + one action) and error states with a retry.
   - Subtle motion: animated status-chip and card changes; no flashy effects.
3. Every string in strings.xml with Hindi in values-hi; no hard-coded text.
4. Accessibility: 48 dp touch targets, AA contrast in both themes, content descriptions on icons, works with font scale 1.3.
5. Keep behaviour and tests; add Compose UI previews for each screen in light and dark.

Constraints: android/app/src/main/java/**, res/values*/ (strings, themes, colors), res/font if adding a font, android/app/src/test/**. Do not touch launcher icons (res/mipmap*, icon drawables) or desktop/ or workflows. Do not install on the physical phone. Do not commit or push. Done when testDebugUnitTest, lint and assembleDebug pass.

---
# APPROVED VISUAL DIRECTION (overrides the colour/look parts above)
Reference: android/ux-review/mockup.png (and mockup.html for exact values). Match it closely.
- Dark brand theme by default: background #0B0B0C, surfaces #151517 with 1 px #232326 borders, text #F4F4F5, secondary #9A9AA2, accent teal #2DD4BF (sparingly), success #34D399, warning #FBBF24, error red for recording dot. Provide a light variant with the same structure, but dark is the default.
- App bar: round "E" logo (from the launcher foreground drawable) + "CallScribe" bold, overflow/settings icon on the right. No back arrow on the first screen.
- Setup checklist: title "Let's get you ready" + one-line subtitle; "3 of 5 done" + thin progress bar; section labels in small caps (REQUIRED / OPTIONAL); items as compact rows inside one rounded grouped card (icon in a 36 dp rounded square, title + one-line reason, right side: "✓ Done" in green text or a filled teal pill button "Turn on"/"Allow"; optional items use an outlined grey pill). Hints/instructions go into a bottom sheet opened by the button, not inline. Bottom: full-width white button "Continue · N left" (disabled grey until done), "Set up later" text below. Keep the existing live re-check logic, the snackbar and all status rules.
- Home: big recording card (subtle teal-tinted gradient, red dot + "Recording · WhatsApp", contact name, large tabular timer, live level bars, white "Stop" + dark "Don't save" buttons); idle state shows "Ready to record" with the detected apps. Recent calls as grouped rows: app icon tile, name/number, "WhatsApp · Today 4:12 PM", right side duration + status chip (Summary ready green, Sent to Mac teal, Waiting for Wi-Fi amber, Failed red). Bottom navigation: Home, Calls, Settings.
- Call detail and Settings in the same grouped-row style.
Do not change launcher icons. Same constraints as above (android/ only, no phone install, no commit/push).

---
## Completion · 11 Dec 2026

- [x] Rebuilt the approved dark design and verified the scrollable, full-width bottom-sheet action at 320 dp, including the long call-detection sheet with Hindi and 1.3× text. The entire action stays above the gesture area and opens Android Settings.
- [x] Setup subtitle uses `OnboardingStatus.requiredCount`: “5 quick steps” on Android 13+ and four steps on older supported versions.
- [x] Recording header uses the calling app or the localized short “Manual” label; the contact/number or “Manual recording” appears in the title once.
- [x] Empty Recent calls/Calls states omit the Start recording action during an active recording.
- [x] The level meter animates actual current PCM levels with visible low-level response; deterministic emulator audio and a regression test verify quiet signals are not clamped to silence.
- [x] Verified light/dark theme changes, system-bar contrast, English/Hindi, 1.3× text, Don't save, Calls, playback, summary/action items/transcript, and grouped Settings on `emulator-5554`. Fixed theme-toggle system-bar updates and Hindi resources in sheets found during QA.
- [x] `testDebugUnitTest` (111 tests), `lint`, `assembleDebug`, and `assembleRelease` pass. Lint has zero errors and 72 warnings; release remains unsigned under the existing local signing configuration.

Screenshots, measured audio evidence, commands, and the QA matrix are in [ux-review/FINAL-QA.md](ux-review/FINAL-QA.md). Changes for this completion are confined to `android/`; launcher icons, desktop files, and workflows were not edited. No physical device, commit, or push was used.
