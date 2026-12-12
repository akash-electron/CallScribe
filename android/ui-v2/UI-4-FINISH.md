# UI v2 (Android run 4): finish and verify runs 2 and 3

Run 2 (android/ui-v2/UI-2-FLOW-CALLS.md) stopped at the 100-turn limit. Run 3 (UI-3-RULES-ABOUT.md) was cut off by a session restart. Most code exists, and the build and 359 tests are green.

## Do
- Check every bullet of UI-2 and UI-3, including the "Addition" sections, against the code. Write android/ux-review/v2-checklist.md with done / missing per bullet.
- Implement whatever is missing.
- Ensure the smoke script (android/scripts/smoke_release.py) passes the new flow on emulator-5554.
- Take fresh screenshots of every main screen in light and dark → android/ux-review/v2-final-*.png:
  - intro end, language, permissions, keep-running, Accessibility guide, Home, Calls (Phone tab, WhatsApp tab), call detail with audio device, Recording rules, About, News, Settings.
- Run testDebugUnitTest, lint, assembleRelease (JAVA_HOME=/Applications/Android Studio.app/Contents/jbr/Contents/Home).

Constraints: turn limit (100), so be focused and prioritise the missing items over polish. android/ only (not spike-passthrough). No physical phone. Do not commit or push.
