# Spike: copy WhatsApp call audio as the shell uid WITHOUT changing what the user hears

Owner's vivo (Android 16) results so far:
- VOICE_CALL, VOICE_DOWNLINK and VOICE_UPLINK sources = silence during a WhatsApp call.
- scrcpy "playback" with ROUTE_FLAG_LOOP_BACK = the other side was captured, but the user could NOT hear the call (audio diverted). Unacceptable.
- scrcpy "playback" with ROUTE_FLAG_LOOP_BACK_RENDER (copy) = silence for the call. Music copies fine.
- Shell mic capture (VOICE_COMMUNICATION source) during the call works, and the call stays normal.

Hypothesis (the approach of an Apache-2.0 project, JemRec; do not copy its code): shell holds CAPTURE_VOICE_COMMUNICATION_OUTPUT (Android 14+). Build an AudioPolicy/AudioMix with:
- an AudioMixingRule matching USAGE_VOICE_COMMUNICATION (and VOICE_COMMUNICATION_SIGNALLING), with voiceCommunicationCaptureAllowed(true);
- MIX_ROLE_PLAYERS;
- ROUTE_FLAG_LOOP_BACK_RENDER, so playback continues on the device.
Then createAudioRecordSink. scrcpy leaves voiceCommunicationCaptureAllowed commented out; that is likely why the copy was silent.

Task: write a tiny standalone Java/Kotlin command-line tool in android/spike-vc/:
- It is run via `adb shell CLASSPATH=/data/local/tmp/vcspike.jar app_process / VcSpike <seconds> <variant>`.
- Variants:
  - (a) loopback-render + voiceCommunicationCaptureAllowed(true), usages VOICE_COMMUNICATION only;
  - (b) the same, with all usages;
  - (c) AudioPlaybackCaptureConfiguration-style via MediaProjection is not possible as shell, so skip it;
  - (d) REMOTE_SUBMIX is NOT allowed (it diverts audio), so do not implement it.
- It records 16-bit PCM 48 kHz mono to /data/local/tmp/vcspike-<variant>.wav and prints per-second RMS to stdout.
- Use reflection like scrcpy does: FakeContext / attribution as shell `com.android.shell`.
- Build with the Android SDK d8 (build-tools 36.0.0, android.jar from platforms/android-36 or the newest present). Provide build.sh that outputs android/spike-vc/build/vcspike.jar.
- Verify it at least starts and records music copy on emulator-5554 (play a tone with `cmd media` or any method). Do not use the physical phone.

Only android/spike-vc/. Do not commit. Keep it small.
