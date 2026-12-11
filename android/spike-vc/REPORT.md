# Emulator verification · 11 December 2026

Build: SDK platform **android-36**, **d8 36.0.0**, Android Studio OpenJDK 25.0.3,
Java 11 bytecode / minimum Android API 34. Standalone DEX JAR builds successfully.

All device operations targeted **emulator-5554**. The connected physical phone was
not used. Emulator: API **37**, fingerprint
`google/sdk_gphone16k_arm64/emu64a16k:17/CP31.260623.012/16064790:user/dev-keys`.

Both variants registered the policy and created/started the sink as uid **2000**,
package **com.android.shell**, `route=0x3` (`LOOP_BACK_RENDER`), `voiceCapture=true`.
The sink reported 48 kHz / PCM16 / mono, and recorded WAV headers and sample counts
were checked independently with Python's `wave` module.

| Synthetic 440 Hz player usage | Variant a | Variant b |
| --- | --- | --- |
| `MEDIA` (1), 3 seconds | RMS 0; excluded | RMS 8,327.043; copied |
| `VOICE_COMMUNICATION` (2), 3 seconds | RMS 8,332.490; copied | RMS 8,332.431; copied |
| `VOICE_COMMUNICATION_SIGNALLING` (3), 3 seconds | RMS 0; excluded | RMS 0; framework filters it |

The separate looping `AudioTrack` player reported `BUILTIN_SPEAKER` every second,
with an advancing playback head, before/during/after both captures for all three
usages. No volume, mode, device or audio-focus changes were made. This is routing
evidence from the emulator; physical call audibility has not been tested.

The reproducible music verifier passed against the final JAR, including a
438–442 positive zero-crossings/second check for the 440 Hz tone. Eight invalid
argument cases (including variants `c` and `d`, nonpositive duration and RIFF
overflow) exited 2 before creating a policy. A SIGTERM after the first second
left a readable partial WAV with 48,128 frames matching its PCM data and no
remaining policy mixes. WAV headers are checkpointed because Android's signal
termination did not run Java shutdown hooks during the initial interruption test.

Variant `b` requested all 23 usage constants exposed by this emulator:
`0–17, 1000–1004`, including voice and signalling. The framework applies its own
capture eligibility checks after usage matching. AOSP's
[`AudioPolicyMixCollection::mixMatch`](https://android.googlesource.com/platform/frameworks/av/+/refs/heads/android16-release/services/audiopolicy/common/managerdefinitions/src/AudioPolicyMix.cpp)
allows only unknown/media/game/voice-communication for loopback-render, checks
the voice-capture flag for voice, and rejects `AUDIO_FLAG_NO_SYSTEM_CAPTURE`.
This explains why adding signalling does not make its PCM available on this
emulator and why the requested policy cannot guarantee capture on every OEM/app.

The source implements only variants `a` and `b`. MediaProjection capture and a
direct REMOTE_SUBMIX recorder are absent. No JemRec code was used. Reflection and
shell attribution use Android framework APIs, with scrcpy's approach as reference.

The music check can be reproduced with `python3 android/spike-vc/verify/music.py`;
local raw logs and PCM are in `build/evidence/` (ignored by Git).

**Remaining question:** whether the vivo's WhatsApp stream becomes capturable
with this voice-capture flag while call playback stays normal. The emulator's
synthetic voice success does not establish WhatsApp or OEM behavior. No physical
phone test was performed, as required by the brief.
