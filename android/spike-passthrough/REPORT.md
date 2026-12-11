# Emulator verification — 11 December 2026

**Result:** UID-scoped diversion, immediate shell replay, separate mic capture,
aligned stereo/mono export, timestamp latency estimates, and the exercised safety
paths pass on **emulator-5554**. No physical-phone command or test was performed.

Build: newest installed **android-37.0/android.jar**, **d8 36.0.0**, Android Studio
OpenJDK **25.0.3**, NDK **28.2.13676358**, Java 11 bytecode, minimum API 34.
`build/passthrough.jar` contains DEX plus arm64-v8a/x86_64 signal helpers built with
16 KB page alignment. Build scripts and verification use free local tools.

Emulator fingerprint:

```text
google/sdk_gphone16k_arm64/emu64a16k:17/CP31.260623.012/16064790:user/dev-keys
```

The test APK `dev.callscribe.passthrough.tone` ran as UID **10248**, playing a
12,000-peak **440 Hz** voice-communication tone in `MODE_IN_COMMUNICATION`.
PassThrough ran as shell UID **2000**. A separate shell process played a
5,000-peak **880 Hz** distractor and used its own UID-scoped copy policy to observe
shell output. The copy observer exists only in verification; the pass-through
policy uses **LOOP_BACK/divert, 0x2**.

| Check | Observed result |
| --- | --- |
| Target diversion | Test-app routed device changed from speaker (type 2) to remote submix (type 25), then returned to speaker after removal |
| Independent replay observation | Observer recorded 440 Hz replay at 11,999.4 peak while the target was diverted; 440 Hz absent from the shell observer's before/after windows |
| Feedback / UID isolation | Target recording contained 440 Hz at 11,999.4 peak and 880 Hz at effectively 0; replay and distractor remained routed to speaker |
| No matching UID | UID 19999 recorded exact digital silence despite the other app's active tone; bounded retry retained UID AND VOICE and also excluded other UIDs |
| Other WAV | PCM16 / 48 kHz / mono; 234,496 frames for the 5-second wall-clock run |
| Mic WAV | VOICE_RECOGNITION (6), PCM16 / 48 kHz / mono; 238,848 frames; emulator mic RMS approximately 4 counts |
| Stereo / mono | 238,848 output frames; every sample independently checked: mic left, other right; mono equals their integer average |
| Alignment | Both source origins obtained from monotonic AudioRecord timestamps; other offset 3,249 frames relative to mic |
| Runtime diagnostics | Both RMS values logged for all five seconds, with route, mode, underruns, write counts and latency |

Latency from the final 5-second run with the independent output observer:

| Metric | Measured estimate |
| --- | --- |
| Read-return → successful-write mean | **1.661 ms** |
| Read-return → successful-write maximum | **25.025 ms** |
| AudioTrack timestamp output-delay mean | **269.120 ms** |
| Combined added-latency mean | **270.784 ms** |
| Combined added-latency maximum | **288.586 ms** |
| Valid presentation timestamp samples | **1,311** of 1,321 successful writes |

The emulator declined the low-latency request: actual performance mode **0/NONE**,
initial requested/effective result **4,360 frames**, allocated capacity **9,600
frames**, one startup underrun. These figures describe this emulator's audio
pipeline and the verification topology, including the extra copy observer. They
are not a physical vivo/earbud or acoustic latency measurement.

Safety verification:

| Trigger | Result |
| --- | --- |
| Injected exception after diversion | Exit 1; policy removed before exception diagnostics; valid outputs finalized |
| Injected track-start failure after registration | Exit 1; policy removed; no call left diverted |
| Injected stalled capture/replay loop | Independent 500 ms no-write watchdog removed policy; exit 1; zero other frames; partial mic and mixes valid |
| Hard 2-second limit with main loop deliberately waiting | Independent watchdog ended diversion; exit 0 |
| SIGTERM after first second | Explicit `signal-15` removal, exit 143; readable partial source/stereo/mono WAVs |
| Seven invalid CLI argument sets | Exit 2 before any policy registration |
| Normal completion and each fault case | Active AudioMix count returned to original baseline **0** |

The Java shutdown hook and native fallback are also implemented. The native
fallback forcibly exits for Binder-death restoration when Java/Binder cannot
respond; the forced native-exit path was not fault-injected in this run. WAV
headers are checkpointed per chunk to retain the source files in such an exit.

Reproduce:

```sh
python3 android/spike-passthrough/verify/emulator.py
```

Raw logs, routing snapshots, observer audio, and all pulled source/mix WAVs are
under ignored `build/evidence/`. In particular, `normal.txt`, `target-tone.txt`,
`during-policy.txt`, `after-policy.txt`, and the per-fault logs contain the
supporting evidence.

Remaining physical validation: actual WhatsApp playback/capture eligibility on
the vivo's Android 16 framework; call audibility and routing through earpiece,
wired earbuds, Bluetooth SCO/LE; mic concurrency/silencing during a real call;
route changes; and physical presentation latency. The synthetic emulator result
does not establish those hardware/app behaviors. The tool leaves the existing
call mode and route under the calling app's control.

Changes are confined to `android/spike-passthrough/`. No commit or push was made.
