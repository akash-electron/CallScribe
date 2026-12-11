# v0.1.4 (Android run 1 of 2): automatic recording paths, built-in recorder import, auto-record status

The owner requires calls to be recorded AUTOMATICALLY, with no taps. Facts measured on the owner's vivo iQOO I2221 (Android 16):
- vivo's own dialer auto-records every SIM call (settings global call_record_state_global=1).
  - Files go to /sdcard/Recordings/Record/Call/ (MediaStore RELATIVE_PATH "Recordings/Record/Call/").
  - Name format: "<contact name or number> YYYY-MM-DD HH-MM-SS.m4a". About 1450 old files exist.
  - It does NOT record WhatsApp calls.
- WhatsApp calls: a non-root app can capture only the mic, via Accessibility (backup mode) or the shell helper.
  - The other side is reachable only through the mic (earpiece leak) or the optional speaker fallback (off by default).
  - vivo sends WhatsApp call audio through a direct VoIP path, so playback-copy capture is silent. Do not attempt it.

## Do
1. Built-in call recorder import, automatic, as the recommended path for SIM calls.
   - Permission READ_MEDIA_AUDIO (33+), or READ_EXTERNAL_STORAGE (<=32), requested in setup as "Phone calls (built-in recorder)".
   - A MediaStore ContentObserver while the app process lives, plus a WorkManager periodic job (15 min) as a fallback.
     - Find new audio whose RELATIVE_PATH matches the known OEM call-recording folders:
       - vivo: Recordings/Record/Call/
       - Xiaomi: MIUI/sound_recorder/call_rec/
       - Samsung: Recordings/Call/ or Call/
       - OnePlus/Oppo/Realme: Music/Recordings/Call Recordings/ or Record/PhoneRecord/
       - Google Phone app: not accessible, skip.
     - Make the folders a list that is easy to extend, and unit-tested.
   - Import only files created after the feature was enabled. Offer "Import older recordings (N)" as an explicit action; never flood the history automatically.
   - Parse the name and date from the filename, with a unit test for the vivo pattern. Copy into app storage as a normal Recording with callType PHONE, then run the existing processing pipeline (desktop sync / cloud summary), exactly like an app-made recording.
   - Do not delete or modify the OEM files.
   - Setup: if the vivo folder exists or call_record_state_global=1, show "Phone calls: recorded by your phone ✓". Otherwise show instructions: Phone app → Settings → Call recording → Auto record all calls.
2. Auto-record status on Home, with a unit test:
   - "Auto-record: ON" with chips for each active path ("Phone calls · built-in recorder", "WhatsApp · Accessibility").
   - Or a red card "Auto-record OFF · <reason> · Fix".
3. WhatsApp auto-record (Accessibility backup) stays opt-in under Advanced.
   - When it is enabled, calls auto-record from the start of MODE_IN_COMMUNICATION (existing v0.1.3 logic).
   - Explain honestly on that screen: "Your voice is clear. The other person is recorded only as loud as your microphone hears the earpiece, unless you turn on the optional speaker fallback."
4. Strings in en/hi. Run testDebugUnitTest, lint, assembleDebug, assembleRelease (JAVA_HOME=/Applications/Android Studio.app/Contents/jbr/Contents/Home).
   - Verify import end to end on emulator-5554: push a fake file to /sdcard/Recordings/Record/Call/ named "Test Contact 2026-12-11 15-00-00.m4a" (a generated tone), and it appears in Calls.
   - Screenshots: android/ux-review/v014-import-*.png.

Constraints: there is a turn limit, so be focused. android/ only. No physical phone. Do not commit or push.
