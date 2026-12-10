# Fix: auto speaker mode during WhatsApp calls

Problem: RecordingService sets AudioManager.isSpeakerphoneOn, but the app does not own the WhatsApp call, the MODIFY_AUDIO_SETTINGS permission is missing, and Android usually ignores this for another app's VoIP call. Replace it with three layers, used only when the "Auto-enable speaker mode" setting is on:

1. Primary: CallAccessibilityService, when it detects the WhatsApp (com.whatsapp / com.whatsapp.w4b) ongoing-call screen, finds WhatsApp's own speaker toggle in the active window and performs ACTION_CLICK on it (or its nearest clickable parent). Match by contentDescription/text, case-insensitive, for English and Hindi labels (e.g. "Speaker", "Speaker on", "Speaker off", "Turn on speaker", "स्पीकर"). Do not click if it already reports speaker on (checked/selected state or "on" label). Retry a few times over ~5 s because the call UI loads late; click at most once per call. Accessibility config must allow retrieving window content (canRetrieveWindowContent=true, flagRetrieveInteractiveWindows/flagReportViewIds as needed).
2. Fallback: add MODIFY_AUDIO_SETTINGS to the manifest. On Android 12+ (API 31) try AudioManager.setCommunicationDevice with the built-in speaker; below that, isSpeakerphoneOn = true. Restore on stop (clearCommunicationDevice / false).
3. Last resort: if layer 1 did not confirm a click, update the recording notification text to: "Recording. Remember to tell the other person. Tap Speaker in WhatsApp to capture both sides."

Put the label matching / "already on" logic in a pure Kotlin function and add JUnit unit tests for it (English, Hindi, already-on, unrelated buttons like "Mute" or "Video" must not match).

Done when ./gradlew assembleDebug testDebugUnitTest passes. Update README to describe the behaviour.
