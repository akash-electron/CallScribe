# Shell UID pass-through spike

Standalone experiment for diverting one app UID's playback, immediately replaying
it, and recording the microphone. All source, fixtures and build output are in
this directory. It does not integrate with the CallScribe Android app.

Build with a JDK, the newest installed Android SDK platform, build-tools
**36.0.0**, and an Android NDK:

```sh
bash android/spike-passthrough/build.sh
```

The result is `build/passthrough.jar`. The JAR includes a small, locally built
native signal/failsafe library for **arm64-v8a** and **x86_64** (16 KB page compatible).
No separate `.so` push, Gradle dependency, root, or paid service is needed.
`ANDROID_SDK_ROOT` / `ANDROID_HOME`, `JAVA_HOME`, and `ANDROID_NDK_HOME` can override
the local SDK/JDK/NDK paths. The build prints its selected platform and NDK.

CLI, with an explicit test-device serial:

```sh
adb -s emulator-5554 push android/spike-passthrough/build/passthrough.jar /data/local/tmp/passthrough.jar
adb -s emulator-5554 shell cmd package list packages -U com.whatsapp
adb -s emulator-5554 shell CLASSPATH=/data/local/tmp/passthrough.jar app_process / PassThrough 10 <whatsappUid>
```

Replace `<whatsappUid>` with the numeric UID. Omitting it resolves the installed
`com.whatsapp` package in the current shell context. A target app UID different
from shell UID 2000 is mandatory. Duration must be **1–600 seconds**. Arguments
are validated before registering any audio policy; concurrent invocations are
rejected using a process-held file lock.

The requested initial policy uses `MIX_ROLE_PLAYERS`, `RULE_MATCH_UID`,
`ROUTE_FLAG_LOOP_BACK` (**0x2**, divert), and
`voiceCommunicationCaptureAllowed(true)`. If the initial capture has no nonzero
PCM after 200 ms, it makes one bounded retry with **UID AND
USAGE_VOICE_COMMUNICATION**, retaining UID isolation and the original 500 ms
no-write deadline. A silent caller can cause this retry too. There is no
usage-only fallback.

The streaming replay track requests voice-communication usage, speech content,
low-latency performance and an initially minimal framework-supported buffer.
It writes 5 ms chunks with nonblocking I/O before writing PCM to disk, and grows
the effective buffer in 5 ms steps if underruns require it. The actual performance
mode, buffer sizes, underruns, routed device, and audio mode are logged. Hardware
may decline the low-latency request. The tool inherits the call's existing
communication route: it never selects a device or changes audio mode, volume,
Bluetooth SCO, or audio focus. For the intended earpiece/earbud behavior, the call
must already own `MODE_IN_COMMUNICATION`.

Outputs in `/data/local/tmp/`:

| File | PCM format |
| --- | --- |
| `pt-other.wav` | Captured app playback, 48 kHz / 16-bit / mono |
| `pt-mic.wav` | `VOICE_RECOGNITION` (6), 48 kHz / 16-bit / mono |
| `pt-mix.wav` | 48 kHz / 16-bit / stereo, mic left / other right |
| `pt-mix-mono.wav` | Equal-gain average of the two channels, without clipping |

Mic and other streams record concurrently. The stereo and mono exports align
their start positions on `AudioRecord` monotonic timestamps when available,
otherwise on start-call times, with explicit zero padding. Logs report the
alignment source and offsets. Recording stops at the wall-clock deadline rather
than extending a diversion to fill an exact WAV duration; starts/stops and routing
can therefore make a capture slightly shorter than the requested duration.

Stdout reports both RMS values every second and estimates added pass-through
latency from read-return → successful-write timing plus the presentation time
predicted by `AudioTrack.getTimestamp`. An unavailable/stale presentation
timestamp is reported as unavailable. This is a software estimate of the added
handoff/output delay; it does not measure input pipeline, acoustic, Bluetooth
radio, or remote-network latency.

Safety behavior:

- The replay and mic streams are started/validated, the shutdown hook installed,
  and SIGTERM/SIGINT/SIGHUP handling enabled **before** registering a diverting
  policy. A startup failure cannot leave an active diversion.
- Any exception first requests asynchronous policy removal and then confirms it
  synchronously, before logging, releasing streams, joining threads, or exporting
  files. Cancellation during registration triggers another removal after the
  registration reply. A failed unregister immediately exits for Binder-death
  cleanup.
- An independent Java watchdog restores at **500 ms without a successful track
  write**, and at the requested wall-clock limit, including when a capture/file
  operation is stalled. Silence with successful frame writes feeds the watchdog;
  silent PCM is valid audio.
- A native signal handler uses a self-pipe to wake a normal Java thread that
  unregisters through Binder. It does no Binder/JNI work inside a POSIX handler.
  A native failsafe exits if Java/Binder cannot restore: 750 ms without writes,
  deadline +250 ms, or 1 second after a signal while still armed. Process death
  makes Android remove the process-owned policy. A signal does not depend solely
  on Java shutdown hooks, which `app_process` may bypass.
- WAV headers are checkpointed each chunk. Normal termination and handled signals
  finalize both mixes after restoration. A forced native exit/SIGKILL can leave
  only the two checkpointed source tracks and empty valid mix files. Final export
  is bounded by a separate 30-second native cleanup deadline.

The fixed filenames overwrite the preceding run's audio. Exit codes: **0** normal
duration, **1** runtime/safety failure, **2** invalid arguments, **128 + signal**
for a handled signal, **124** for a forced native failsafe exit.

Reproduce verification using **emulator-5554 only**:

```sh
python3 android/spike-passthrough/verify/emulator.py
```

The runner refuses a non-emulator, builds/installs its own disposable foreground
tone APK with a separate UID, supplies communication mode for the synthetic
call, and stops only that test package afterwards. An independent copy policy
observes shell replay at the output, alongside an 880 Hz shell-UID distractor.
The tool itself always diverts. AudioPolicy routing dumps, tone routes, PCM and
fault logs are saved under ignored `build/evidence/`. No physical phone is used.

`PT_TEST_FAULT` provides deterministic integration checks for `exception`,
`track-start`, `stall`, and `hard-limit`; the tool rejects these controls on a
non-emulator. See [REPORT.md](REPORT.md) for measured results and limitations.
