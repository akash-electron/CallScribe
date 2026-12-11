# v0.1.3: WhatsApp auto-record fix + built-in "self-ADB" mode (no Shizuku, no root, no third-party app)

Owner tested v0.1.2 on a vivo iQOO I2221 (Android 16, FuntouchOS): a WhatsApp call was NOT auto-recorded.
Owner also wants an option other than Shizuku: no third-party app, no root.

## Part 1: find the root cause of the auto-record failure, then fix it
Detection today is CallAccessibilityService (window/content events on com.whatsapp) -> CallScreenDetection -> CallConsentCoordinator -> RecordingService.
Check each suspect, write a failing unit or instrumented test for each real one, then fix it:
- The accessibility service is off or gets killed after an install/update. On Android 13+ sideloaded apps hit "Restricted settings", and vivo kills background services.
  - Setup must detect "enabled but not bound" (service not connected) and show it as not Done.
  - Add a clear guide for "Allow restricted settings": App info -> ⋮ -> Allow restricted settings.
- Call-screen detection is too narrow. WhatsApp's 2026 call UI (Compose, new view ids, PiP/minimised call, a call answered from the notification while WhatsApp is not in front, the ongoing-call bar) may not match.
  - Do not rely only on the call screen. Add robust signals:
    - AudioManager mode == MODE_IN_COMMUNICATION, via AudioManager.addOnModeChangedListener on API 31+, polling below that;
    - plus AudioManager.getActivePlaybackConfigurations / getActiveRecordingConfigurations, to tell that WhatsApp (by uid) is in a call;
    - plus WhatsApp's ongoing-call notification, through an optional NotificationListenerService.
  - Treat it as a call when (mode == IN_COMMUNICATION and the owning app is WhatsApp, known through the accessibility window or the notification), even if the call screen is not in front. End the call when the mode returns to NORMAL.
- The foreground service start is blocked from the background (Android 14+ FGS type microphone needs a while-in-use exemption). Starting from an accessibility service counts as an exemption, but starting from a receiver or notification listener does not.
  - Make sure the start path always goes through the accessibility service context, or through a pre-started "standby" foreground service.
  - Catch ForegroundServiceStartNotAllowedException and surface it.
- vivo battery/autostart kills it. Add a heartbeat and a "detection health" row on Home, showing Detection: Active / Off and the reason.
- Consent gate / "rules" defaults block auto start (CallConsentCoordinator.canStart, RecordingRules). Verify the defaults record WhatsApp calls automatically once setup is done.
- Add an on-device debug log screen (Settings -> Diagnostics -> Detection log: the last 200 events, no audio and no contact numbers). It can be exported, so the owner can send it.

## Part 2: built-in self-ADB "Better call audio" mode (recommended, replaces Shizuku as the default)
The app pairs with the phone's own Wireless debugging over localhost (Android 11+) and launches its own privileged process with the shell uid.
That process runs the same recorder as the current Shizuku UserService path (shizuku/ShellRecorderService, ShellAudioInput, ShellAudioContext): VOICE_CALL / VOICE_DOWNLINK plus the mic.
- Pairing UX, in the approved dark style:
  - Settings/Setup row "Better call audio (built-in)" -> guided steps -> opens Developer options -> Wireless debugging.
  - The user taps "Pair device with pairing code"; CallScribe shows a notification with a RemoteInput "Enter pairing code" field, so the user never leaves the settings screen.
  - CallScribe discovers the pairing and connect ports via NsdManager (mDNS _adb-tls-pairing._tcp / _adb-tls-connect._tcp), then pairs (SPAKE2 + TLS) and connects.
  - Store the adb key pair in Android Keystore-backed encrypted storage.
- After pairing, start the helper: `app_process -Djava.class.path=<apk> /system/bin com.callscribe.app.selfadb.ShellMain` with the shell uid. It talks to the app over a binder, or over a localhost socket with an auth token. Reuse the shell-recorder code; do not duplicate it.
- Reconnect after a reboot or a Wi-Fi change:
  - Wireless debugging needs Wi-Fi. If it is off, show status, and fall back to mic-only and speaker.
  - When it is available, auto-start the helper on boot/unlock.
  - Show the state clearly: Connected / Needs Wi-Fi / Needs re-pair.
- Library: prefer a small, Apache/MIT-licensed ADB client with pairing (for example libadb-android (check its licence) or a minimal in-repo implementation using conscrypt/BouncyCastle SPAKE2).
  - Record the licence in android/THIRD_PARTY.md. If it is GPL, do NOT use it; write a minimal client instead.
- Keep Shizuku as an "Advanced (optional)" mode. Self-ADB is the recommended mode. Mic-only plus auto-speaker remains the zero-setup fallback.
- The recorder picks the best available source: self-ADB/Shizuku VOICE_CALL -> accessibility concurrent mic (Android 10+, an accessibility app may capture concurrently with a VoIP call) + auto speaker -> plain mic.

## Verify
- testDebugUnitTest, lint, assembleDebug, assembleRelease.
- On emulator-5554 (API 37, supports Wireless debugging):
  - Self-ADB pairing and connect end-to-end. You may drive the emulator's settings with adb to reach the pairing-code screen, then type the code through the notification reply.
  - The helper starts with uid 2000.
  - A test recording through the helper produces audio.
- Detection on the emulator:
  - Simulate MODE_IN_COMMUNICATION with a tiny test-only VoIP app in androidTest or a separate debug module, using the package-name override hook in debug builds only.
  - Simulate a WhatsApp-like call screen, then verify auto start and stop.
- Screenshots: android/ux-review/v013-*.png.
- Update the README (Android section: modes, restricted settings, vivo steps) and the strings in en/hi.

Constraints: android/ and README only. Use no physical phone. Do not commit or push. Never add secrets.

## CONFIRMED ROOT CAUSE (captured on the owner's vivo, WhatsApp 2026, Android 16; read-only layout dump)
WhatsApp's call screen is `com.whatsapp/com.whatsapp.calling.ui.VoipActivityV2`. Its controls (content-desc / view id):
- end_call_button   desc="Leave call"   (text "End")   <- NOT in CallScreenDetection.endControls for WHATSAPP ("end call", "hang up") => detect() returns null, so recording never starts
- mute_button       desc="Microphone"
- audio_route_button desc="Turn speaker phone on" (text "Speaker"); SpeakerToggle must handle this wording and its "off" variant
- camera_button "Camera", more_button "More menu", screen_sharing_button "Start screen sharing", participant_btn "Add people to this call", minimize_btn "Minimize call"
- title desc="End-to-end encrypted voice call with <contact name>" (id title), subtitle = duration/status; root ids call_screen_root / call_controls_card
Audio mode timeline: setMode(MODE_IN_COMMUNICATION) from com.whatsapp at call connect, then MODE_NORMAL at hang-up (also seen for the 08:56 call).
Required fix:
- Add "leave call" (and the Hindi equivalent) to the WhatsApp/WA Business end controls.
- Also match by view id: end_call_button plus any of mute_button/audio_route_button/camera_button inside call_screen_root/VoipActivityV2.
- Extract the caller from the title desc "...voice call with X" / "video call with X".
- Add a regression unit test with exactly this node list (use a fake contact name).
- Keep the MODE_IN_COMMUNICATION signal as the primary detector (with the app identified as com.whatsapp from the mode owner / active recording configuration / accessibility window), so a minimised call or a call answered from the notification still records.
- Also seen: the CallScribe process was restarted during the call (pid changed). Make the accessibility service resilient: restore state on reconnect, and start the foreground service from the service context.
- Start timing decision: start recording as soon as WhatsApp's MODE_IN_COMMUNICATION begins (this includes outgoing ringing/connecting). Do not wait for "connected". Not missing a word matters more. Rely on VAD/silence trimming in transcription so the ringing part does not pollute the transcript or summary.

## Targeted follow-up completed · 11 Dec 2026
- Added WhatsApp/Business English/Hindi Leave call labels, paired end/microphone/audio-route/camera view-ID detection, and caller extraction from voice/video title descriptions.
- The captured node-list regression detects WhatsApp and extracts `Test Contact`. Explicit speaker-phone on/off regressions pass with the existing `SpeakerToggle` implementation.
- Robolectric verifies the real accessibility-service/coordinator path requests automatic recording at communication-mode start while the screen only says Connecting; minimising retains the session and MODE_NORMAL ends it.
- Fixed the lifecycle test with fake settings/self-ADB storage and explicitly absent Wi-Fi. Production encrypted storage is unchanged.
- Fixed the VoIP fixture's microphone permission checks required by lint.
- `JAVA_HOME='/Applications/Android Studio.app/Contents/jbr/Contents/Home' ./gradlew testDebugUnitTest lint assembleDebug assembleRelease` passes: **136 tests, 0 failures/errors/skips**. No physical phone used; no commit or push. Emulator pairing/audio checks were outside this targeted follow-up.
