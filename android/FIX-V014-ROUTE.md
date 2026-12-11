# v0.1.4 (Android run 6): detect the audio route during WhatsApp recordings and adapt

Track the call audio route at recording start and whenever it changes. Use AudioDeviceCallback, getCommunicationDevice() on API 31+, and isSpeakerphoneOn on older versions. The routes are:
- earpiece;
- speaker;
- Bluetooth (SCO/LE);
- wired headset or USB headset.

## Do
- Store the route timeline per call, and show "Recorded via: earpiece / speaker / earbuds" in the call detail. Mixed routes are listed in order.
- Speaker segments: the other side is loud, so enhance should use gentler gain. Pass a route hint to the enhance job: lower max gain on speaker segments, e.g. 8x instead of 30x.
- Earbuds:
  - the ongoing-recording notification shows "Earbuds connected – the other person isn't being recorded" with a one-tap action "Use speaker". The action sets the communication device to the built-in speaker (API 31+), or setSpeakerphoneOn(true) on older versions. It only acts when the user taps it.
  - If the existing optional auto-speaker setting (off by default) is on, switch automatically.
  - Never open UI during the call.
- Home/recording card: the live route chip while recording.
- The earbuds warning note from the enhance run should use this route data. Reuse it; don't duplicate it.
- Unit tests: route mapping, timeline, the notification action logic, auto-speaker only when opted in, and the gain hint. Run testDebugUnitTest, lint, assembleRelease (JAVA_HOME=/Applications/Android Studio.app/Contents/jbr/Contents/Home). Robolectric tests use @ConscryptMode(OFF).

Constraints: there is a turn limit, so be focused. android/ only. No physical phone. Do not commit or push.
