# Voice communication copy spike

Standalone shell tool for Android 14+. No app install, Gradle or external libraries.

```sh
./android/spike-vc/build.sh
adb -s emulator-5554 push android/spike-vc/build/vcspike.jar /data/local/tmp/vcspike.jar
adb -s emulator-5554 shell CLASSPATH=/data/local/tmp/vcspike.jar app_process / VcSpike 10 a
adb -s emulator-5554 shell CLASSPATH=/data/local/tmp/vcspike.jar app_process / VcSpike 10 b
adb -s emulator-5554 pull /data/local/tmp/vcspike-a.wav android/spike-vc/build/
adb -s emulator-5554 pull /data/local/tmp/vcspike-b.wav android/spike-vc/build/
```

- `a`: match `USAGE_VOICE_COMMUNICATION` only.
- `b`: match all usage constants exposed by the running Android framework, including
  `USAGE_VOICE_COMMUNICATION_SIGNALLING`, media, deprecated and system usages.

Both use `MIX_ROLE_PLAYERS`, `voiceCommunicationCaptureAllowed(true)`,
`ROUTE_FLAG_LOOP_BACK_RENDER` and `AudioPolicy.createAudioRecordSink`, accessed through
reflection. A shell context and ActivityThread application provide `com.android.shell`
attribution with uid 2000. The tool never changes the audio mode, volume, preferred
device or audio focus. There is no alternate capture route or fallback.

The WAV is little-endian signed PCM16, 48 kHz, mono. Each run overwrites
`/data/local/tmp/vcspike-<variant>.wav`. Stdout reports RMS in signed 16-bit sample units,
normalized full scale and dBFS for every 48,000 samples. Silence is reported as zero
RMS and `-Infinity` dBFS. Normal completion and handled failures finalize the WAV
header, release the recorder and unregister the policy. The WAV header is also
checkpointed after every PCM chunk: Android signal termination does not reliably
run Java shutdown hooks, and may omit the last in-flight chunk from the WAV header.
Android removes the policy when the owning process dies.
Invalid arguments exit 2; setup/read failures exit 1 with diagnostics on stderr.

`build.sh` uses SDK build-tools **36.0.0** and `platforms/android-36/android.jar`, or the
newest installed platform if 36 is absent. Set `ANDROID_SDK_ROOT` (or `ANDROID_HOME`)
and `JAVA_HOME` as needed. On this Mac, Android Studio's bundled JDK is detected.
The output is `android/spike-vc/build/vcspike.jar`, containing DEX for `app_process`.

Run the reproducible music-copy check (Python 3 standard library only):

```sh
python3 android/spike-vc/verify/music.py
```

It targets **only `emulator-5554`**, verifies that it is an emulator, builds a separate
440 Hz `AudioTrack` helper, checks that music is excluded by `a` and captured by `b`,
validates the WAV format/duration/frequency, and checks that the tone remains routed
to the built-in speaker throughout. Logs and WAVs are kept in `build/evidence/`.
The helper can also play synthetic voice (`Tone <seconds> 2`) or signalling
(`Tone <seconds> 3`) using the same two-JAR classpath as the verifier.

See [REPORT.md](REPORT.md) for measured results and the remaining WhatsApp/OEM question.
