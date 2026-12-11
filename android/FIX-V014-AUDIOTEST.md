# v0.1.4 (Android run 3): WhatsApp audio source test (the owner listens and picks)

Goal: on the owner's vivo, find by EAR which capture setup records BOTH voices best during a WhatsApp call, in the Accessibility (backup) mode. Write all code fresh; no third-party code.

Public, well-known Android techniques to try (all non-root):
- AudioRecord sources: VOICE_RECOGNITION(6), VOICE_COMMUNICATION(7), MIC(1), CAMCORDER(5), UNPROCESSED(9, if supported).
- Vendor audio HAL hints via AudioManager.setParameters while recording (needs MODIFY_AUDIO_SETTINGS only):
  - "INCALL_RECORDING_MODE=ON", turned OFF afterwards;
  - "VOICE_RECORDING_MODE=ON", turned OFF afterwards.
  - Always restore them in finally, and on service death.
- Optional digital gain (x1, x2, x4 with a soft limiter) applied in software after capture.
- Optional speakerphone (existing fallback). It is NOT part of the automatic matrix; there is a separate manual toggle on the test screen, default off, because it changes what the user hears.

## Build
1. Advanced → WhatsApp recording → "Audio test (during a call)":
   - The owner arms it before a WhatsApp call. When a WhatsApp call is detected (existing detection), it records a matrix of 6-second segments, one setup at a time.
   - Order: each source × {hints off, hints on}. Repeat until the call ends or the matrix is done.
   - The call audio path must never change, except when the manual speaker toggle is on.
   - Never open UI during the call.
2. Each segment is saved as its own m4a (AAC 48 kHz mono, or the source's channel count), named e.g. `01_VOICE_RECOGNITION_hints-off.m4a`.
   - Location: MediaStore Downloads under "Download/CallScribe-tests/<timestamp>/", so the owner can play it in any file manager.
   - Also write a `results.txt` with RMS/peak per segment, and whether each start succeeded or failed.
3. After the call: a results list in the app, a play button per segment, and "Use this setup" to save source + hints + gain as the WhatsApp mode defaults. Strings en/hi.
4. Accessibility mode recordings use the chosen setup. The default stays the current behaviour until the owner picks one.
5. Unit tests: the matrix order, the hint restore-on-failure, gain limiter clipping, the file naming. Run testDebugUnitTest, lint, assembleRelease (JAVA_HOME=/Applications/Android Studio.app/Contents/jbr/Contents/Home). Emulator smoke on emulator-5554 (fake call trigger is fine).

Constraints: there is a turn limit, so be focused. android/ only. No physical phone. Do not commit or push.

## Also, small fix first
GitHub now redirects release assets to `release-assets.githubusercontent.com`. Add that host to the Android updater allowlist in updates/UpdatePolicy.kt, keeping HTTPS-only. Add a unit test.
