# Android (small): the brand name is exactly "E l e c T r o N"

The owner's brand name is written exactly `E l e c T r o N`: capital E, spaces between every letter, capital T, capital N. Not "Electron", not "ElectroN".

- Replace every user-visible brand mention in the app (all values*/ string files and any hardcoded Text, e.g. SettingsDrawer.kt) with "E l e c T r o N":
  - "Made with ❤️ · Built by E l e c T r o N"
  - "News from E l e c T r o N"
  - "Connect with E l e c T r o N"
  - the drawer header name
  - Hindi strings too, e.g. "E l e c T r o N की खबरें"
- Do NOT change handles and URLs: @dev_electron, github.com/akash-electron, instagram.com/dev_electron, package names.
- The spaced name must not wrap mid-word in the drawer header or About. Use a single line with ellipsis-free sizing; check at large font in both languages.
- Update tests that assert these strings. Run testDebugUnitTest, lint, assembleRelease (JAVA_HOME=/Applications/Android Studio.app/Contents/jbr/Contents/Home).
- Take screenshots of the drawer and About in light/dark → android/ux-review/v2f-brand-*.png.

Constraints: turn limit (100), be quick. android/ only. No physical phone. Do not commit or push.
