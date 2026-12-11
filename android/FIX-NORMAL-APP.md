# v0.1.4: make CallScribe a "normal app" by default (owner request)

The owner wants CallScribe to behave like a normal app, so banking/UPI apps keep working.
That means: no Accessibility service, no Developer options, no Shizuku required.
Android facts (developer.android.com "Sharing audio input"): during a voice/VoIP call "the call always receives audio".
Only accessibility services or pre-installed apps with CAPTURE_AUDIO_OUTPUT may capture alongside it.
So a normal app cannot record WhatsApp calls. Be honest about this in the UI.

## Part A (this run): Normal mode is the default
1. Setup's required items become only: Microphone, Notifications (and Phone state for phone-call detection, optional).
   - Accessibility, "Better call audio" (self-ADB), Shizuku and the speaker fallback move to Settings → "WhatsApp call recording (advanced)". All are OFF by default.
   - That screen explains plainly:
     - "Android only lets Accessibility apps record during WhatsApp calls. Some banking apps refuse to run while an unknown Accessibility app is on. Turn this on only if you need WhatsApp call recording."
     - "Developer options are needed only for Better call audio; you can keep them off."
2. When Accessibility is off, nothing must nag the user to enable it:
   - remove the "Detection: Off" warning on Home in normal mode;
   - show the mode instead: "Normal mode · Phone calls & imports".
3. Add a Home quick action "Turn off WhatsApp recording" when Accessibility is on. It opens the system Accessibility settings for CallScribe, so the user can switch it off fast before using a banking app.
4. Update the onboarding/OnboardingStatus tests, the strings (en/hi), README Android section and KNOWN-ISSUES.md.
5. Verify: testDebugUnitTest, lint, assembleDebug, assembleRelease (JAVA_HOME=/Applications/Android Studio.app/Contents/jbr/Contents/Home).
   - Check on emulator-5554 that a fresh install completes setup with only Mic + Notifications.
   - Screenshots: android/ux-review/v014-*.png.

Constraints: there is a turn limit, so stay focused, do not re-explore widely. android/, README.md, KNOWN-ISSUES.md only. No physical phone. Do not commit or push.

## Part B (next run): Smart Accessibility, enabled only during calls
- A normal low-priority foreground service ("CallScribe ready") watches AudioManager mode (addOnModeChangedListener, plus a polling fallback) and TelephonyCallback. It is started while the app is in the foreground, and re-armed by a notification tap after reboot.
- When a call starts in a selected app, CallScribe adds its own accessibility service to Settings.Secure enabled_accessibility_services (and sets accessibility_enabled=1). This needs WRITE_SECURE_SETTINGS.
  - Keep every other service already in the list untouched.
  - Record. The accessibility service gives the concurrent-capture exemption; start the mic as soon as the service binds, and measure that delay.
  - On call end (mode back to NORMAL), remove only our entry.
- WRITE_SECURE_SETTINGS is granted once: `adb shell pm grant com.callscribe.app android.permission.WRITE_SECURE_SETTINGS`.
  - Offer both ways: "grant from a computer" (show the exact command) and "grant with Better call audio" (self-ADB, run once).
  - After that, Developer options can be turned off; the grant survives reboots.
- If the permission is missing, fall back to the Part A advanced always-on toggle, with a clear warning.
- Banking check for a test: while idle, enabled_accessibility_services must not contain CallScribe.
- Quick Settings tile "CallScribe detection" to pause or resume.

## Part C (next run): Android auto-update
- Check GitHub releases/latest daily and on app open. If newer:
  - download CallScribe-Android.apk;
  - verify its SHA-256 against SHA256SUMS.txt;
  - verify the signing certificate equals the installed app's;
  - install through PackageInstaller (REQUEST_INSTALL_PACKAGES); the user confirms.
- Never during a call.
- Settings: auto-check (on), Wi-Fi only (on), Check now.
- Smart Accessibility is what the Part A "WhatsApp call recording (advanced)" switch uses when WRITE_SECURE_SETTINGS is granted. Without the grant it falls back to the manual one-tap toggle.
- In the UI, be honest that the first second or so of a call may be missed while the service binds. Show the measured delay in the Detection log.
- Payment-safe during calls (owner question: "what if someone makes a payment or opens an app during the call?"):
  - While Smart Accessibility is on during a call, watch TYPE_WINDOW_STATE_CHANGED.
  - If a payment/banking app comes to the front, immediately remove our service from enabled_accessibility_services. Recording pauses: mark a gap in the recording/transcript as "paused: payment app".
  - Default list (editable in Settings → Payment-safe apps): PhonePe com.phonepe.app, Google Pay com.google.android.apps.nbu.paisa.user, Paytm net.one97.paytm, BHIM in.org.npci.upiapp, YONO SBI com.sbi.lotusintouch, HDFC com.snapwork.hdfc, ICICI iMobile com.csam.icici.bank.imobile, Axis com.axis.mobile, Kotak com.msf.kbank.mobile, Amazon Pay in.amazon.mShop.android.shopping (payments), CRED com.dreamplug.androidapp. Users can add any app.
  - Use UsageStatsManager (Usage access, an ordinary special access that banks don't flag; optional) to notice when the payment app leaves the front during the same call. Then re-enable and resume. Without Usage access, show a notification action "Resume recording".
  - Recording notification action "Pause (payment)" disables it in one tap.
  - Be honest in the UI: a banking app may still show a one-time warning if it checks before CallScribe switches off. Recommend opening payment apps outside calls or tapping Pause first.
  - IMPORTANT, correction: the accessibility service config packageNames stays restricted to the selected call apps only, so it can never read content from banking or other apps. Document this in KNOWN-ISSUES/README.
    - So payment-app detection must use UsageStatsManager (PACKAGE_USAGE_STATS, user-granted, optional; poll queryEvents ~every 500 ms only while a call is active), not accessibility events.
    - Without Usage access, rely on the "Pause recording" notification action.
  - Test on the emulator what the recording contains while accessibility is off mid-call (expect silence). Mark the gap as "paused, payment app open" in the transcript/note, and report the honest result.

## OWNER DECISION (11 Dec 2026): "both, auto switch"
- WhatsApp recording uses the shell helper when it is armed: built-in self-ADB, app_process with the shell uid, VOICE_DOWNLINK + VOICE_UPLINK, both sides clear, no Accessibility needed.
- Otherwise it falls back automatically to Smart Accessibility: ON only during calls, payment-app auto-pause, with the mic.
- When the helper can re-arm (Wi-Fi seen), it switches back automatically.
- Arming:
  - The one-time self-grant of WRITE_SECURE_SETTINGS lets the app toggle Wireless debugging and Developer options itself.
  - After the helper starts, turn Wireless debugging AND Developer options OFF automatically, so banking apps see nothing.
- Home shows the current mode clearly: "HD call audio · helper running" / "Backup mode · Accessibility during calls" / "Off".
- These are pending the vivo spike results (helper survives Developer options OFF? downlink captured on WhatsApp? hotspot / no-internet Wi-Fi re-arm?).

## OWNER REQUIREMENT: calls must be recorded AUTOMATICALLY (overrides any "manual-only" wording above)
- "Normal mode" must NOT mean manual-only. Every call in the selected apps auto-records with no tap, using one of:
  - the HD shell helper, when armed;
  - otherwise the Smart Accessibility backup (auto-enabled only during the call);
  - for SIM calls, also the vivo built-in recorder import (automatic).
- Setup must guide the user to enable at least one auto path.
- Home shows "Auto-record: ON · HD helper" / "Auto-record: ON · Backup" / "Auto-record: ON · Phone recorder import", or a red "Auto-record OFF: <reason> · Fix" card when no auto path is active.
- Add a unit test: with no auto path, Home status = OFF with a reason; with any path, status = ON with the right label.
