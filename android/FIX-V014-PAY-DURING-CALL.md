# Android: pay during a WhatsApp call without losing the recording

The owner points out that a user may open a payment app (GPay/PhonePe/Paytm/Snapmint) during a WhatsApp call. Both must work: the payment goes through AND the call keeps recording to the end.

## Do
1. "Pause for payments" during an active recording must NOT stop the recording.
   - The AccessibilityService only detects call start/end. The recording itself lives in the foreground recording service, so disableSelf() must leave that service running.
2. Call-end detection without Accessibility.
   - While a VoIP recording is active, the foreground service also tracks the call by audio mode: AudioManager.addOnModeChangedListener on API 31+, and polling getMode() every 1 s below that.
   - When the mode leaves MODE_IN_COMMUNICATION and stays out for 3 s (debounce, to survive brief route changes), finish and save the recording normally.
   - A hard safety cap: also stop after 30 s of silence with MODE_NORMAL.
3. Show the "Pause for payments" action in the ongoing "Recording WhatsApp call" notification too, so the user can tap it mid-call without opening CallScribe.
   - Afterwards the notification text says "Recording continues · WhatsApp detection paused for payments".
   - Once the call ends and the user is done paying, show the "Turn WhatsApp recording back on" notification.
4. Never stop or pause the microphone recording because a payment app came to the foreground.
5. Tests:
   - A Robolectric test: disableSelf during an active VoIP recording keeps the service recording, and a mode change to NORMAL with the 3 s debounce saves the file.
   - Unit tests for the debounce and the safety cap.
   Run testDebugUnitTest, lint, assembleRelease (JAVA_HOME=/Applications/Android Studio.app/Contents/jbr/Contents/Home), and smoke_release.py.

Constraints: turn limit (100), so be focused. android/ only (not spike-passthrough, not web/). No physical phone. Do not commit or push.

## Addition: payment apps that say "turn it off and restart the app"
Some payment apps check for Accessibility only when they start, and ask the user to turn it off and restart the app.
- After "Pause for payments", the notification and Home card offer "Open <payment app> again". The app is chosen from a small list: the last foreground payment app if known via the paused event, otherwise a picker of installed payment apps (a known package list plus the user's picks).
  - It launches the app with FLAG_ACTIVITY_NEW_TASK | FLAG_ACTIVITY_CLEAR_TASK, so its task restarts fresh.
  - Then a tip: "If it still complains, swipe it away from Recents and open it again."
- We cannot and do not force-stop other apps; no hidden tricks.
- If the payment app also complains about Developer options/USB debugging, the existing Home card explains how to turn them off (CallScribe doesn't need them).
- Strings in English and Hindi; a unit test for the launch intent flags.
- Add an Android entry to KNOWN-ISSUES.md: "Strict banking apps may refuse to run while any Accessibility service is on, or until the phone restarts. CallScribe can't reboot or hide from them. Keep WhatsApp recording off when you don't need it; SIM-call recording never needs it."
