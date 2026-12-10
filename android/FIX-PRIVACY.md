# Follow-up: speaker privacy

The user worries that turning speaker on by surprise could let others hear private calls. Change:

1. "Auto-enable speaker mode" setting must default to OFF and the app must never turn speaker on (by any layer) unless the user enabled it in Settings. Make sure the stored default is false, and that the accessibility service and RecordingService both respect it.
2. "Test audio source" screen: after the user listens to the tests, let them mark which source captured the other side. If any source captured both sides without speaker, show "Speaker not needed on this phone", save that source, and keep auto-speaker off. Only if no source captured the other side, suggest enabling auto-speaker (a button that turns the setting on, with a short privacy note: "Others nearby can hear the call").
3. No root work: do NOT add a Root mode, Magisk module or su calls. The user will not root their phone. Focus on making the non-root method as strong as possible: the source list and the test screen must cover VOICE_RECOGNITION, VOICE_COMMUNICATION, MIC, CAMCORDER and UNPROCESSED (UNPROCESSED only if AudioManager reports support), keep the accessibility service active and connected during recording, and let the test screen compare them side by side (record, play back, mark "other side audible").
4. Unit tests for the pure logic (speaker decision: setting off -> never speaker; test result picks "not needed"). README: explain "no speaker needed" phones, speaker as opt-in only.

Done when ./gradlew assembleDebug testDebugUnitTest passes.
