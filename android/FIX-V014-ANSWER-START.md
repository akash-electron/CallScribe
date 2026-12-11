# Android (after UI v2): WhatsApp recording starts before the call is answered

The owner reports: a WhatsApp call with earbuds recorded both voices fine, but the recording started while the call was still ringing, before it was picked up.

## Do
- Start (or keep) the recording only from the moment the call is CONNECTED.
- For WhatsApp/VoIP, detect "connected" from:
  - the in-call UI state seen by the Accessibility service: the timer text (mm:ss) appears or the "Ringing"/"Calling" label disappears;
  - the audio mode switching to MODE_IN_COMMUNICATION, together with the call screen.
  - Keep a short pre-roll buffer in memory (about 2 s) and trim to the connect point, so the first words are not lost.
- Outgoing calls: trim the ringback/"Calling…" part.
- Incoming calls: do not record during ringing.
- Missed or declined calls: save nothing.
- Unit tests with recorded accessibility event sequences (outgoing answered, outgoing unanswered, incoming answered, incoming declined).
- Run testDebugUnitTest, lint, assembleRelease (JAVA_HOME=/Applications/Android Studio.app/Contents/jbr/Contents/Home). Robolectric tests use @ConscryptMode(OFF).

Constraints: there is a turn limit, so be focused. android/ only, but NOT android/spike-passthrough/. No physical phone. Do not commit or push.
