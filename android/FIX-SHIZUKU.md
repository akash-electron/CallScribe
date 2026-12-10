# Feature: Shizuku mode (no root, no speaker)

Goal: record both sides of WhatsApp and normal calls without root and without speaker, by recording from a process that runs with the ADB shell identity (uid 2000) through Shizuku (https://github.com/RikkaApps/Shizuku, Apache-2.0). The shell identity holds CAPTURE_AUDIO_OUTPUT on most Android versions; the open-source scrcpy server records audio this way (AudioSource.VOICE_CALL, VOICE_DOWNLINK/UPLINK, REMOTE_SUBMIX for "output") from app_process as shell, using a fake Context with package name "com.android.shell" so AudioRecord/AttributionSource checks pass. Study how scrcpy's server (Apache-2.0) builds AudioRecord as shell and follow the same approach.

Build:
1. Add the Shizuku API (dev.rikka.shizuku:api and :provider, latest stable) and the ShizukuProvider in the manifest. Settings gets "Shizuku mode (no root)" (default off) with live status: Shizuku not installed / not running / permission needed / ready. Buttons: request Shizuku permission, open Shizuku app, short steps ("Install Shizuku, start it via Wireless debugging, come back").
2. Run a Shizuku UserService (bindUserService, runs as shell) that exposes an AIDL interface: start(sourceList, outputFd or path, sampleRate), stop(), and reports which source worked and the peak level. Inside it, create AudioRecord with a shell-package context (scrcpy approach), try sources in order: VOICE_CALL (both sides of telephony), then for VoIP/WhatsApp REMOTE_SUBMIX / playback capture of all output including USAGE_VOICE_COMMUNICATION, plus the mic (VOICE_COMMUNICATION) for the user's own voice. Encode to AAC .m4a; if two streams are captured, store stereo (left = You/mic, right = Them) or mix. Write the file where the app can read it (pass a ParcelFileDescriptor from the app).
3. Recording logic: if Shizuku mode is on and ready, RecordingService uses the Shizuku recorder; if it fails at start or yields silence on the "Them" stream for the first ~5 s, fall back to the normal non-root source order and note it on the recording. Never turn speaker on because of Shizuku mode.
4. Test audio source screen: add the Shizuku sources (VOICE_CALL, output/REMOTE_SUBMIX) next to the normal ones so the user can compare during a real call, mark "other side audible" and save the choice.
5. Unit tests for pure logic (Shizuku status mapping, source fallback order, fallback-on-silence decision). README: Shizuku setup steps (Android 11+ wireless debugging; Android 8-10 needs one-time adb from a PC: `adb shell sh /sdcard/Android/data/moe.shizuku.privileged.api/start.sh`), and that Shizuku must be restarted after each phone reboot.

Keep everything from FIX-SPEAKER.md and FIX-PRIVACY.md working (speaker OFF by default, opt-in only). Done when ./gradlew assembleDebug testDebugUnitTest passes.

## Additions
- Another reference for the approach (cellular calls, uplink and downlink as separate streams): https://github.com/kitsumed/ShizuCallRecorder. It is GPL-3.0: read it only to understand the approach, write our own code, copy nothing.
- Expose each shell source separately in the Test audio source screen: VOICE_CALL; VOICE_DOWNLINK + VOICE_UPLINK as stereo; REMOTE_SUBMIX; AudioPlaybackCapture including USAGE_VOICE_COMMUNICATION (WhatsApp VoIP downlink) mixed with the mic.
- Remember the best source separately per call type: WhatsApp call vs normal phone call.
- A dedicated step-by-step Shizuku setup screen: install Shizuku, enable Developer options, Wireless debugging, pair, start in Shizuku, grant permission to CallScribe; note it must be restarted after every reboot.
- Fall back automatically to the accessibility method when Shizuku is not running or not granted.
