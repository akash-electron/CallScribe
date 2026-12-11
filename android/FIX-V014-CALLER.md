# v0.1.4 (Android run 7): fix "Unknown caller" for incoming calls

The owner reports that incoming calls show "Unknown caller" in Calls.

## Do
1. WhatsApp / WhatsApp Business / other VoIP (Accessibility mode):
   - Read the caller name from the incoming call screen too, not only the outgoing "...voice call with X" title. Use the visible contact-name node, by text/view id, near the call status ("WhatsApp voice call", "Ringing", "Incoming voice call", Hindi variants).
   - Also use the call notification (the existing CallNotificationService): title / android.title / android.text extras of WhatsApp's ongoing or incoming call notification.
   - Keep the first good name seen during the call; ignore status words. Unit tests with realistic node trees for incoming, outgoing and minimised calls, in English and Hindi.
2. SIM calls:
   - Imported built-in recordings: the parsed filename name/number wins. Check that vivo names like "<name> YYYY-MM-DD HH-MM-SS.m4a" and "<+91number> ..." both parse.
   - App-made SIM recordings: if READ_CALL_LOG is granted (an optional setup item, "To show who the call was with"), match the call log entry by time; resolve the name via READ_CONTACTS if granted. Both permissions are optional and never required.
3. Fallback order: name → number → "Unknown caller". Show both name and number in Calls and the detail when known.
4. Backfill once: re-resolve existing recordings that are "Unknown" where data allows.
5. Strings en/hi. Run testDebugUnitTest, lint, assembleRelease (JAVA_HOME=/Applications/Android Studio.app/Contents/jbr/Contents/Home). Robolectric tests use @ConscryptMode(OFF).

Constraints: there is a turn limit, so be focused. android/ only, but NOT android/spike-passthrough/. No physical phone. Do not commit or push.
