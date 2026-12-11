# v0.1.4 (Android run 4): make the owner-verified WhatsApp setup the default

On the owner's vivo (Android 16), the WhatsApp audio test found:
- Only AudioSource VOICE_RECOGNITION captured sound during a WhatsApp call. VOICE_COMMUNICATION, MIC, CAMCORDER and UNPROCESSED were digital silence.
- VOICE_RECOGNITION with the HAL hints (INCALL_RECORDING_MODE=ON, VOICE_RECORDING_MODE=ON) was about 12 dB louder than without them.
- The owner listened and approved clip 02 (VOICE_RECOGNITION + hints on).

## Do
1. Make VOICE_RECOGNITION + hints ON + gain x1 the DEFAULT for Accessibility/backup WhatsApp recording when the owner has not saved a setup. Keep the saved "Use this setup" choice taking priority.
2. Silence watchdog: if the first 3 s of a WhatsApp recording are digital silence (peak == 0), switch automatically to the next source in the order VOICE_RECOGNITION → MIC → VOICE_COMMUNICATION. Continue in the SAME output file. Log it in the detection log.
3. Confirm that each WhatsApp call produces ONE file (mic capture, which includes the other side as the mic hears it). No split files. It appears in Calls automatically.
4. Unit tests for default selection, saved-setup priority, and the watchdog switch. Run testDebugUnitTest, lint, assembleRelease (JAVA_HOME=/Applications/Android Studio.app/Contents/jbr/Contents/Home). Keep Robolectric tests with @ConscryptMode(OFF).

Constraints: there is a turn limit, so be focused. android/ only. No physical phone. Do not commit or push.
