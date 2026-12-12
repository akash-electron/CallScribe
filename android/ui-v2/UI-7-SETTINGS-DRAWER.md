# UI v2 (Android run 7): consistent Settings + right-side drawer (owner's request)

Apply on top of the payment-safe run (FIX-V014-PAYMENT-SAFE.md) and keep its changes.

## 1. Settings = a clean list of rows; every row opens its own screen
Model it on how "Recording rules" already works. The Settings root becomes a grouped list of tappable rows (icon, title, one-line current value/summary, chevron). Each row opens a dedicated sub-screen with the standard slide transition and a back arrow. No big inline cards on the root.
Rows (group them sensibly):
- Appearance (System/Light/Dark)
- Language
- Phone calls (built-in recorder import, older-import button, status)
- WhatsApp call recording (Accessibility status, pause for payments, payment-apps help, advanced options)
- Recording rules
- Notifications (recording, saved, updates, news switches)
- Updates (current/latest version, check now, auto-check)
- Privacy
- Summary / transcription settings, if they exist
- Storage / backup, if it exists
- About
Move every existing setting into the right sub-screen; nothing is lost. All sub-screens share one layout component (header, section labels, rows, switches, radio groups), so the whole app looks the same. Also restyle any other screens that still use old inline cards (Language, Privacy, Summary, the Settings sub-pages) to this shared component.

## 2. Right-side navigation drawer
- Opens from a top-bar profile/menu button on the RIGHT, and with a swipe from the right edge. It slides in from the right with a scrim.
- Header:
  - the Electron logo avatar (the same E logo drawn in code, theme-aware), with "CallScribe" next to it;
  - below it a short line about the maker: "Built by Electron · @dev_electron";
  - then the version (the real versionName, e.g. "Version 0.1.4").
- Then the same items as the Settings rows (Appearance, Recording rules, Phone calls, WhatsApp recording, Notifications, Updates, Privacy, Language, About, News). Tapping one closes the drawer and opens that screen.
- Footer: GitHub star / follow and Instagram icons, and "Made with ❤️ · Built by Electron".
- Must work in Hindi and English, light and dark, and with large text. RTL is not needed.

## Checks
- Unit tests for the settings row → route mapping. Update smoke_release.py for the new Settings structure.
- Screenshots in light and dark → android/ux-review/v2c-{settings-root,appearance,phone-calls,whatsapp,updates,drawer}-{light,dark}.png, plus a frame sheet v2c-preview.png.
- Run testDebugUnitTest, lint, assembleRelease (JAVA_HOME=/Applications/Android Studio.app/Contents/jbr/Contents/Home).

Constraints: turn limit (100), so be focused. android/ only (not spike-passthrough, not web/). No physical phone. Do not commit or push.

## Drawer header detail (owner)
The very top element is the owner's profile:
- the Electron avatar (the E logo) with the name "Electron", larger;
- right beside or under it, a prominent "Follow" button (GitHub profile) with small ⭐ Star (repo) and Instagram @dev_electron icon buttons.
Then "CallScribe", then a short "About me" line, then the version. The rest stays as above.
