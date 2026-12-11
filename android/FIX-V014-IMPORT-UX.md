# v0.1.4 (Android run 8): built-in recorder import UX fixes from the owner's real test

What happened on the owner's vivo:
- vivo recorded a SIM call to Recordings/Record/Call/.
- CallScribe did not import it, because READ_MEDIA_AUDIO was never granted. The owner went through setup without tapping "Enable automatic import". It sits ABOVE the required items, and the "Continue" button lets the owner skip it.
- Also, a call made just before enabling would be ignored, because the cutoff equals the enable time.

## Do
1. Auto-record status (Home card): if the phone's built-in recorder is detected (vivo folder exists or call_record_state_global=1) but READ_MEDIA_AUDIO (or READ_EXTERNAL_STORAGE ≤32) is not granted, show the red/amber "Phone calls not imported – Allow audio access" with a one-tap Fix that requests the permission. Unit test.
2. Setup: when the built-in recorder is detected, make "Phone calls (built-in recorder)" a highlighted recommended step that is visually part of the list, before Continue. On the final step, if it was skipped, show a gentle one-line reminder. Do not block.
3. Cutoff: when import is enabled, also import recordings from the LAST 24 HOURS automatically, not all history. Keep "Import older recordings (N)" for the rest. Unit test with fake MediaStore rows.
4. On app open and on permission grant, trigger an immediate import scan, so a call shows up without waiting for the 15-minute worker.
5. Run testDebugUnitTest, lint, assembleRelease (JAVA_HOME=/Applications/Android Studio.app/Contents/jbr/Contents/Home). Robolectric tests use @ConscryptMode(OFF). Check the emulator flow on emulator-5554 and update android/scripts/smoke_release.py if the setup texts change.

Constraints: there is a turn limit, so be focused. android/ only, but NOT android/spike-passthrough/. No physical phone. Do not commit or push.
