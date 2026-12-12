# Pay during a call — validation

Date: 12 December 2026.

## Behavior

- **Pause for payments** calls `disableSelf()` and detaches call detection. It does not stop the active VoIP foreground recorder, including Accessibility unbind/destruction. Opening a payment window also leaves the recorder running.
- `RecordingService` owns an independent audio-mode observer: `addOnModeChangedListener` on API 31+, a 1-second mode poll on older versions, a 3-second debounce outside communication mode, and a 30-second normal-mode silence cap if a callback is missed. Communication mode returning cancels the debounce. Observers close when capture ends.
- The ongoing **Recording WhatsApp call** notification includes the pause action. Afterward its text is exactly **Recording continues · WhatsApp detection paused for payments**; expanded text retains the consent/route warning and the Recents tip. It offers payment-app reopening while capture continues. The resume notification is deferred until recording finishes; Accessibility is never enabled automatically.
- Home and notifications offer **Open <payment app> again** for a recognized pause-event package, otherwise **Choose payment app**. Only installed known payment apps and explicit user picks appear. Another app can be picked using Android's launcher picker. The launch intent includes `FLAG_ACTIVITY_NEW_TASK | FLAG_ACTIVITY_CLEAR_TASK`; there is no force-stop or hidden API. Accessibility's narrow package/event configuration is preserved; payment-window text is never read.
- English/Hindi resources cover the actions, ongoing-recording explanation, picker, failures and Recents tip. Home retains the existing Developer options/USB-debugging warning.
- The explicitly requested banking limitation is added to the Android section of the existing root `KNOWN-ISSUES.md`. All implementation changes are under `android/`. The pre-existing `.gitignore` edit is preserved.

## Automated checks

```sh
JAVA_HOME="/Applications/Android Studio.app/Contents/jbr/Contents/Home" \
  ./gradlew testDebugUnitTest lint assembleRelease :app:assembleDebug :app:assembleDebugAndroidTest --console=plain
```

- 410 unit-test executions: 409 passed, 1 optional WAV-tool test skipped, 0 failures/errors.
- Lint: 0 errors, 170 warnings; release and instrumentation APKs build successfully.
- `PaymentDuringCallTest` on API 28/34 drives real detection/start intents, a recording-notification pause, `disableSelf`, unbind and destruction. The same recorder keeps supplying samples; a brief mode dip is ignored and normal mode finishes/seals a nonempty AAC file after the debounce. It checks the resumed notification and cleared call session.
- `VoipCallMonitorTest` covers API 28 polling, API 34 callback registration/removal, exact debounce boundaries, cancellation and the independent silence cap with callback delivery suppressed.
- Pure `VoipCallEndTest` covers repeated mode updates, debounce resets and silence/mode resets. Payment tests cover immutable notification actions, reminders deferred during capture, installed/picked apps, pause-event selection and fresh-task launch flags.
- Robolectric substitutes synthetic microphone input, Android mode-callback delivery and the Android Keystore boundary. The recording service, PCM fallback, encoder, muxer and finalization/storage paths run in the test; JVM checks do not validate real-device microphone sharing or Keystore cryptography.

The original regression was first reproduced by `PaymentSafetyTest.paymentPauseAndAccessibilityUnbindNeverSendStopToAnActiveVoipRecording`: the old pause path emitted `STOP_CALL_RECORDING`. That test now passes. Reproduction and build evidence is in `build-v014-pay-during-call-repro.log` and `build-v014-pay-during-call-validation.log`.

## Emulator checks

The unsigned release is preserved at `app/build/outputs/apk/release/app-release-unsigned.apk`. An emulator-only copy at `build/pay-during-call-release-emulator.apk` is signed using the existing Android debug key; no release key is created or changed.

```sh
python3 scripts/smoke_release.py build/pay-during-call-release-emulator.apk \
  --serial emulator-5554 --output-dir build/pay-during-call-release-smoke
```

Smoke covers cold release startup, English/Hindi setup, skipped permissions, Calls, Settings pages and the profile drawer. Evidence: `build/pay-during-call-release-smoke.log` and `build/pay-during-call-release-smoke/`.

`PaymentReopenDeviceTest` passes on emulator-5554 (`OK (1 test)`, 17.961 seconds). It checks Home → payment picker, the saved custom-app list, Android's app picker, English/light and Hindi/dark with 2× text/reduced motion. It restores its settings and never launches a payment app. Evidence: `build/pay-during-call-device.log` and `build/pay-picker-{light,dark}.png`.

No physical phone, actual payment, commit or push is used. Strict banking/OEM behavior and whether Android continues sharing microphone input after Accessibility is disabled require real-device validation; the app keeps its existing capture session running as requested.
