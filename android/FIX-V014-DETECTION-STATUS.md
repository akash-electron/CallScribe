# v0.1.4 (Android run 10): the Detection status flickers "Off / Active" on the owner's phone

Diagnosis, made on the device:
- The Accessibility service stays bound the whole time (dumpsys accessibility: "Bound services: CallScribe call detection"; enabled_accessibility_services is set).
- DetectionHealth.active() requires a heartbeat within 15 s. The heartbeat only updates on accessibility events, so when the screen is idle for more than 15 s the status flips to "Off". Any window event flips it back to "Active". This is a UI-only flicker, not the service dying.

## Do
- Single source of truth: "Active" = the service is connected and enabled in settings, and the mic permission is granted. Do not tie it to the recency of events.
- Liveness: the service updates its heartbeat on a timer every 30 s via a Handler while connected, independent of events. Show a warning state ("Detection may be paused by the system") only if the heartbeat is more than 2 minutes stale while connected. Debounce state changes by 3 s so the UI never flickers.
- Apply the same rule wherever detection status is shown: Home auto-record card, Detection log screen, WhatsApp recording screen.
- Unit tests: no flicker with an idle screen, the stale-warning threshold, and debounce.
- Run testDebugUnitTest, lint, assembleRelease (JAVA_HOME=/Applications/Android Studio.app/Contents/jbr/Contents/Home). Robolectric tests use @ConscryptMode(OFF).

Constraints: there is a turn limit, so be focused. android/ only, but NOT android/spike-passthrough/. No physical phone. Do not commit or push.
