# Spike: WhatsApp "pass-through" capture as the shell uid (earbuds + earpiece), standalone tool

Owner's vivo (Android 16) facts:
- An AudioPolicy mix with ROUTE_FLAG_LOOP_BACK (divert) on playback captured the WhatsApp other side clearly, but the user then heard nothing (audio diverted).
- LOOP_BACK_RENDER (copy) gave silence.
Goal: divert ONLY WhatsApp's call playback, record it, and immediately re-play it to the current call output device (earpiece, or Bluetooth/wired earbuds), so the user still hears the other person and we get a clean other-side track. Also record the mic. Measure the added latency.

Write fresh code in android/spike-passthrough/ (like android/spike-vc/, which you can use as a reference for building and reflection; it is our own code).
- CLI: `adb shell CLASSPATH=/data/local/tmp/passthrough.jar app_process / PassThrough <seconds> <whatsappUid>`
- AudioMixingRule:
  - RULE_MATCH_UID = the given WhatsApp uid. Read the uid with `cmd package list packages -U com.whatsapp`; the tool can also resolve it itself.
  - Add usage VOICE_COMMUNICATION too if UID-only does not match.
  - Our own re-played track must NOT be captured again: shell uid differs from WhatsApp's, so a UID rule prevents feedback. Verify this.
  - MIX_ROLE_PLAYERS, ROUTE_FLAG_LOOP_BACK, voiceCommunicationCaptureAllowed(true).
  - Register the AudioPolicy and createAudioRecordSink.
- Re-play: an AudioTrack with USAGE_VOICE_COMMUNICATION, CONTENT_TYPE_SPEECH, PERFORMANCE_MODE_LOW_LATENCY, the smallest stable buffer. Write the captured frames immediately. It routes like the call (earpiece/BT SCO/wired), because the phone is in MODE_IN_COMMUNICATION.
- Mic: a second AudioRecord with VOICE_RECOGNITION (6).
- Output:
  - /data/local/tmp/pt-other.wav (16-bit 48k mono);
  - /data/local/tmp/pt-mic.wav;
  - /data/local/tmp/pt-mix.wav: stereo, mic left, other right. Also a mono mix version.
  - Per-second RMS for both on stdout.
  - Estimated pass-through latency (record→write timestamps plus AudioTrack latency via getTimestamp).
- SAFETY (most important):
  - On ANY exception, or if the AudioTrack fails to start, unregister the policy IMMEDIATELY, so the call audio returns to normal.
  - A shutdown hook and SIGTERM handling unregister too.
  - A watchdog: if no frames are written to the track for 500 ms, unregister.
  - A hard time limit.
  - Never leave the call diverted.
- Build with build.sh (d8 from build-tools 36.0.0, the newest android.jar) → android/spike-passthrough/build/passthrough.jar.
- Verify on emulator-5554 only: play a tone from a test app/uid, check that it is diverted, re-played and recorded, and measure latency. No physical phone.

Constraints: there is a turn limit, so be focused. Only android/spike-passthrough/. Do not commit or push.
