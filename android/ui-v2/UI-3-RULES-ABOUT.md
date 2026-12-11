# UI v2 (Android run 3 of 3): contact recording rules, About

## Recording rules (Settings → Recording rules)
- Mode: "Record all calls" (default) / "Record only selected contacts".
- "Never record" list: pick contacts via the system contact picker (ACTION_PICK). Read only the chosen contacts, so no READ_CONTACTS is needed for picking; if READ_CONTACTS is already granted, offer an in-app searchable list too. Numbers can also be typed manually.
- "Always record" list: used in "only selected" mode.
- Applies to SIM import (skip importing excluded numbers/names) and to WhatsApp recording (match by the contact name shown on the call screen; stop and discard if the caller is excluded once identified).
- Rules are stored locally. Unit tests for number normalisation (+91, spaces, leading 0), name matching, and both modes.

## About screen
- App logo, version, "Made with ❤️ · Built by Electron".
- Links, opened in the browser:
  - Downloads page https://github.com/akash-electron/CallScribe-releases ("Star on GitHub");
  - GitHub profile https://github.com/akash-electron ("Follow");
  - Instagram https://instagram.com/dev_electron.
- Licences (open-source notices), privacy note ("Everything stays on your phone"), Check for updates (existing updater).
- No login/email: the app opens normally with no account.

## Checks
Run testDebugUnitTest, lint, assembleRelease (JAVA_HOME=/Applications/Android Studio.app/Contents/jbr/Contents/Home). Screenshots → android/ux-review/v2-rules-*.png, v2-about.png.
Constraints: turn limit, so be focused. android/ only (not spike-passthrough). No physical phone. Do not commit or push.
