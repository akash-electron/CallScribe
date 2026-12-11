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

## Addition: update and news notifications (the owner asked)
- "App update available": when the existing daily update check finds a new release, post a notification ("CallScribe vX.Y.Z is ready: what's new…"). Tapping it opens the in-app update screen. Never during a call. One notification per version.
- "News from Electron": the owner's announcements about his new apps/projects.
  - Source: a static JSON file in this repo, `news/news.json`, fetched read-only from https://raw.githubusercontent.com/akash-electron/CallScribe/main/news/news.json on the same daily check.
  - No server, no tracking, no user data sent.
  - Schema: `[{id, date, title_en, title_hi, body_en, body_hi, url}]`.
  - Show each new id once as a notification and in a "News" list in About. The url opens in the browser and is HTTPS only.
  - Create news/news.json with one welcome item.
  - Its own channel "News from Electron" that the user can turn off, plus a switch in Settings.
- Unit tests: new-id detection, language pick, HTTPS-only url, and bad JSON ignored.
- Also fetch news on app open (throttled to once per 6 h). Document how to post an announcement (edit news/news.json, push) in news/README.md. No Firebase/FCM: free/OSS only.

## Addition: move downloads to the public releases repo (the owner decided the source repo goes private)
- In updates/UpdatePolicy.kt:
  - LATEST_URL = https://api.github.com/repos/akash-electron/CallScribe-releases/releases/latest
  - REPOSITORY = https://github.com/akash-electron/CallScribe-releases
  - Keep the allowed download hosts (github.com, objects.githubusercontent.com, release-assets.githubusercontent.com) and the signer check unchanged.
  - Update the tests.
- News URL: https://raw.githubusercontent.com/akash-electron/CallScribe-releases/main/news/news.json. That repo already exists with this schema; do NOT create news/ in this repo.
- Any in-app link to the source repo → the releases repo.
