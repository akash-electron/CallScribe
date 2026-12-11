# Known issues

Last updated: 11 December 2026 (v0.1.4)

## Android

### 1. WhatsApp calls are not recorded automatically (open, under investigation)

- **Seen on:** vivo / iQOO (FuntouchOS), Android 16, with WhatsApp's 2026 call screen.
- **What happens:** you make or receive a WhatsApp call, and no recording appears in CallScribe.
- **v0.1.2 cause (fixed in v0.1.3):** WhatsApp renamed its hang-up button from "End call" to "Leave call". CallScribe did not recognise the call screen, so it never started recording.
- **v0.1.3 fix:**
  - the new call screen is recognised;
  - CallScribe also starts recording when the phone switches into call mode (`MODE_IN_COMMUNICATION`), even if the call is minimised or answered from the notification.
- **Still failing on v0.1.3:** a test call on the same vivo phone was still not recorded. The cause is not known yet. Possible causes:
  - the phone's battery manager stops the background detection;
  - Android 14+ refuses to start the microphone foreground service from the background;
  - recording starts but the microphone is silenced.

  We are reading the device log to find out.
- **Workaround for now:** start the recording by hand on Home before or during the call.
- **If it happens to you:** open Settings → Diagnostics → Detection log, export it, and attach it to a GitHub issue. The log contains no audio and no phone numbers.

### 2. Banking / UPI apps complain or refuse to open

- **Cause:** many banking, UPI and payment apps block or warn when either of these is on:
  - **Developer options / USB debugging / Wireless debugging.** This is the most common trigger.
  - An **Accessibility service** from an app outside the Play Store. Some apps check this.
- **What CallScribe needs:**
  - **Normal mode needs neither Accessibility nor Developer options.** It is the default and is shown on Home as **Normal mode · Phone calls & imports**. Setup requires only microphone and notifications; phone state is optional for phone-call detection.
  - **WhatsApp recording is an advanced opt-in.** During a voice/VoIP call, Android gives audio to the call app. Only Accessibility apps or pre-installed system apps with `CAPTURE_AUDIO_OUTPUT` can capture alongside it. See Android's ["Sharing audio input"](https://developer.android.com/media/platform/sharing-audio-input) guide. CallScribe cannot record WhatsApp calls in normal mode.
  - **Developer options are NOT required for normal mode.** They are needed only for the optional "Better call audio (built-in)" mode. Shizuku and speaker fallback are optional and off by default.
- **What to do:**
  1. Keep **Developer options OFF** unless you intentionally use Better call audio.
  2. Keep CallScribe's Accessibility service OFF for normal mode. If you use advanced WhatsApp recording, Home has **Turn off WhatsApp recording** to open system Accessibility settings quickly before using a banking app.
  3. If a specific app still refuses with Accessibility on, please open an issue with the app's name.
- **Tip:** use Home's **Turn off WhatsApp recording** action to open CallScribe's Accessibility settings before using a sensitive app.

### 3. The other side's voice is quiet without "Better call audio"

- **Cause:** without root, Developer options or Shizuku, Android does not let apps capture the call's downlink audio. The other side is recorded only through the speaker, via the mic.
- **Workarounds:**
  - In Normal mode, WhatsApp calls cannot be recorded by an ordinary app. Enable the advanced Accessibility option only when you accept its banking-app trade-off.
  - Turn on the **optional speaker fallback (off by default)** in Settings → Recording. People nearby can hear the call while it is on.
  - Or enable "Better call audio (built-in)". This needs Wi-Fi and Wireless debugging, and see issue 2 about banking apps.

### 4. Built-in "Better call audio" needs Wi-Fi

- Android's Wireless debugging works only on Wi-Fi.
- On mobile data CallScribe falls back to mic mode (plus the optional speaker fallback, if you turned it on).
- Android turns Wireless debugging **off after every reboot**. Turn it on again in Developer options; CallScribe then reconnects by itself. The status is shown in Settings.

### 5. WhatsApp app updates can change the call screen

- WhatsApp sometimes renames buttons on its call screen, as with "Leave call" in 2026, which can break call-screen detection.
- Since v0.1.3, call-mode detection is the fallback: when WhatsApp enters a call, recording starts regardless of what the screen shows.
- If detection stops after a WhatsApp update, please export the Detection log and open an issue.

### 6. "Blocked to protect your device" when installing the APK (Play Protect, India)

- **Cause:** Google Play Protect blocks some sideloaded apps that ask for sensitive permissions (Accessibility, call logs).
- **What to do:**
  1. Tap **More details → Install anyway**.
  2. If there is no such option, open Play Store → profile → Play Protect → ⚙ → turn off "Scan apps with Play Protect" for the install, then turn it back on.

### 7. Sideloaded app: "Restricted setting" when enabling Accessibility (Android 13+)

To enable it:
1. Open App info → CallScribe.
2. Tap ⋮ → **Allow restricted settings**.
3. Enable CallScribe in Accessibility.

### 8. vivo / iQOO / Xiaomi / Oppo kill background apps

Allow these for CallScribe:
- **Autostart.**
- **Battery: Unrestricted / No restrictions** (Settings → Battery → Background power consumption).
- **Lock** CallScribe in the recent-apps screen.

Otherwise call detection may stop after some time.

## Mac

### 1. Microphone permission must be allowed once

- On first launch, allow **Microphone** and **System audio recording** when macOS asks.
- If you denied it, re-allow it in System Settings → Privacy & Security → Microphone / Screen & System Audio Recording.

### 2. Older macOS (before 14.4) needs BlackHole for the other side's voice

- The built-in system-audio tap needs macOS 14.4+.
- On older versions, install [BlackHole 2ch](https://github.com/ExistentialAudio/BlackHole) (free). CallScribe's setup will guide you.

## Windows

- The installer is not signed with a paid certificate. When SmartScreen warns, click **More info → Run anyway**.
- Real-call testing on Windows hardware is still pending.

---

Found a problem not listed here? Open an issue: <https://github.com/akash-electron/CallScribe/issues>
