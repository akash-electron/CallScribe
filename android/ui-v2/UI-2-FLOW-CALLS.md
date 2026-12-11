# UI v2 (Android run 2 of 3): first-run flow and Calls sections

Uses the theme from run 1.

## First-run flow (one clean pager with a progress indicator, slide transitions)
1. Language: English / हिन्दी. It must select and apply immediately (keep the run-9 fix).
2. Welcome: what CallScribe does, in 3 short points.
3. Permissions, each a card with a one-line "why" and a live ✓ when granted. Never blocks; "Later" is allowed.
   - Microphone.
   - Notifications.
   - Phone (detect SIM calls).
   - Music & audio (import the phone's own call recordings).
   - Contacts (show names, optional).
   - Call log (optional).
4. "Keep CallScribe running":
   - Battery optimisation exemption (ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS).
   - An OEM autostart/background guide with a deep link where it exists. vivo/iQOO: i Manager → App manager → Autostart; also Background power consumption → Allow. Xiaomi, Oppo, Samsung equivalents. Use known intents, try them safely, and fall back to app details.
5. WhatsApp recording (optional): explain plainly, then a step-by-step Accessibility guide with illustrations, including "Allow restricted settings" for sideloaded installs. Show a live status.
6. Done: the Home screen.
Setup can be reopened from Settings.

## Home and Calls
- Home: the auto-record status card (existing logic), recent calls, quick stats.
- Calls has two clear sections/tabs: "Phone calls" (SIM) and "WhatsApp" (VoIP: WhatsApp, Business, other VoIP). Each has search, date grouping, and name + number.
- Call detail: the player (Enhanced/Original for VoIP), "Recorded via", notes, share, delete (with confirmation).

## Notifications
Proper channels: "Recording in progress" (ongoing, low importance, Stop action), "Call saved" (tap to open), "Updates". All respect the user's notification settings.

## Checks
Unit tests for permission-step state and the section filter. Run testDebugUnitTest, lint, assembleRelease (JAVA_HOME=/Applications/Android Studio.app/Contents/jbr/Contents/Home). Screenshots → android/ux-review/v2-flow-*.png. Update smoke_release.py for the new flow texts.
Constraints: turn limit, so be focused. android/ only (not spike-passthrough). No physical phone. Do not commit or push.

## Addition: show the audio device (the owner asked)
- For every recording, store and show the exact audio route used during the call, with the device name:
  - "Earpiece", "Speaker", "Wired earphones", "Bluetooth: <device product name>" (e.g. "Bluetooth: boAt Airdopes 141"), "USB headset: <name>".
  - Use AudioManager.getDevices(GET_DEVICES_OUTPUTS) / getCommunicationDevice() (API 31+), the AudioDeviceInfo productName, and a callback for route changes during the call.
  - If the route changed mid-call, list them in order (e.g. "Earpiece → Bluetooth: boAt Airdopes 141").
- Show it in call detail ("Audio device") and as a small icon + name in the Calls list row.
- Needs BLUETOOTH_CONNECT on API 31+ for names. Request it in the permission cards as optional ("Show earbuds name"); without it, show "Bluetooth earbuds".
- Unit test the label formatting and the route-change list.
