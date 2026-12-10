# Feature + security: which apps and which contacts to record, and security fixes

Keep everything that already works (Shizuku mode, speaker OFF by default, test screen, upload).

## Part 1: which apps to record (multi-select)
Settings: checkboxes for WhatsApp, WhatsApp Business, normal phone calls, Telegram (org.telegram.messenger), Google Meet (com.google.android.apps.tachyon and com.google.android.apps.meetings), Signal (org.thoughtcrime.securesms). Auto-record only fires for ticked apps; manual record always works. Call-screen detection per app lives in pure Kotlin with unit tests.

## Part 2: which contacts / numbers to record
- Modes: Record everyone; Everyone except a blocklist; Only an allowlist; Ask me each time (notification at call start with Record / Skip; default action after N seconds, default 10 s, configurable).
- Separate toggle for unknown numbers / unknown callers.
- Rule entries: pick from phone contacts (READ_CONTACTS, asked only when the user opens the picker), or type a number or a name. Normalise numbers to E.164 with default country +91 (use libphonenumber, Apache-2.0).
- Phone calls: match by number (READ_PHONE_STATE plus READ_CALL_LOG for the incoming number). WhatsApp/Telegram/Signal/Meet: match by the contact name shown on the call screen (accessibility), also by number if the screen shows one.
- If the caller cannot be identified, use the mode's default and label the recording "Unknown caller".
- A skipped call must never start the microphone.
- Unit tests: number normalisation (+91, 0-prefixed, spaces, dashes, international), rule matching for every mode, unknown-caller handling, ask-mode default.

## Part 3: security fixes (from ../SECURITY_REVIEW.md, Android section, do all)
- A1: android:allowBackup="false" plus dataExtractionRules / fullBackupContent excluding everything.
- A2: disable cleartext traffic. Talk to the desktop over HTTPS with a self-signed cert: the pairing QR (scan with CameraX + ML Kit barcode or ZXing, all free) gives host, port, token and the cert SHA-256 fingerprint; pin that fingerprint (custom TrustManager / OkHttp CertificatePinner-style check). Manual entry is still possible (address, token, fingerprint). The desktop will send JSON in the QR: {"v":1,"host":"192.168.x.x","port":8765,"token":"...","sha256":"AB:CD:..."}.
- A3: encrypt recordings and note text at rest with Jetpack Security (EncryptedFile / Keystore); token and rules in EncryptedSharedPreferences; delete audio-test files right after playback. Upload decrypts to a temp file and deletes it afterwards. Share button decrypts to a cache file exposed via FileProvider and cleans it later.
- A4: restrict the accessibility service to the selected packages (packageNames in config plus setServiceInfo at runtime when the selection changes).
- A5: PhoneStateReceiver: ignore anything that is not a real PHONE_STATE broadcast with a state extra.
- A7: no phone numbers, contact names or transcript text in logcat; add a unit test or Gradle check that greps sources for Log calls with those variables.
- A8: consent notification stays on by default.
- Retention: setting to auto-delete audio after N days (off by default), keep notes.
- Run the Gradle dependency check (e.g. ./gradlew dependencies plus OWASP dependency-check if it runs offline-free; otherwise update all androidx/kotlin/okhttp deps to latest stable) and fix known-vulnerable versions.

Done when ./gradlew assembleDebug testDebugUnitTest passes.

## Completion review — 2026-12-10

- App multi-select, per-app pure Kotlin detection, all four caller modes, unknown-caller control, contact picker and E.164 number matching are implemented. Manual recording bypasses automatic rules.
- Shared `CallRecordingGate` replaces the missing phone-only gate and owns call identity/consent through ringing, answer, timeout, duplicate broadcasts, call waiting and call end. Skipped calls do not request capture; stale actions cannot revive calls. The recording service validates the current call and rules before opening audio, including after Shizuku binding.
- A1/A2/A3/A4/A5/A7/A8 and audio-only retention are implemented. Backup exclusions, selected accessibility packages and HTTPS-only certificate pinning are retained. Finished captures and fallback segments are encrypted; upload/share use temporary plaintext cache files with cleanup. Worker updates preserve encrypted paths and retention state. Test clips are deleted after playback and on failure/exit.
- Gradle runtime and unit-test dependency reports resolve successfully. Stable dependency metadata was checked; coroutines, Tink and the JVM JSON dependency were updated. Free OSV scan: **151 resolved Maven package versions, 0 known advisory findings**. Offline OWASP tooling/database was unavailable.
- Verification: `./gradlew assembleDebug testDebugUnitTest lintDebug`; **87 tests, 0 failures/errors/skips**, lint **0 errors** (37 warnings). APK: `app/build/outputs/apk/debug/app-debug.apk`.
- Physical calls, Android permission/QR flows and device Keystore behavior require a device smoke test. The current desktop checkout still needs its own HTTPS/certificate pairing update before Android uploads can be tested end to end; Android rejects its legacy HTTP connection/QR.
