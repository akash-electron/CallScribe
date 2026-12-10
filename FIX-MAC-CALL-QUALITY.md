# Real WhatsApp call on Mac gave a near-silent recording and a hallucinated English transcript

Real test (owner, 2026-12-10 16:13, WhatsApp Desktop, ~99.5 s, auto-detect worked):
- Output and input device were Bluetooth earbuds (realme Buds T310). BlackHole not installed, so mic-only (expected, noted in the note).
- The "you" track level: mean -68.4 dB, max -40.6 dB: essentially silence. The owner spoke Hindi/Hinglish the whole call.
- Whisper (large-v3-turbo, language unset) produced English hallucinations ("The phone is in the phone", "Let's go to the screen") instead of Hindi.

Fix:
1. Mic capture with Bluetooth headsets: when the default input is a Bluetooth device that is in a call (HFP), macOS often gives other apps silence or a different sample rate. Detect Bluetooth inputs (CoreAudio transport type via sounddevice/PortAudio device name heuristics + system_profiler if needed). Prefer opening the device at its native rate and resampling; if the first ~5 s of a recording are below about -60 dBFS, log a clear WARNING, show a notification "Mic is silent: Bluetooth headset mics are often blocked during calls; use the Mac microphone or wired earphones", and add a visible line to the note.
2. Choice of mic: Settings + setup wizard: let the user pick the microphone (default: the built-in Mac microphone when a Bluetooth headset is the system default during calls), with a live level meter.
3. Transcription robustness: enable `vad_filter=True`, `condition_on_previous_text=False`, a no-speech/logprob threshold, and skip segments with no speech so silence does not produce text. Language: if the detected language probability is low, or the audio is quiet, fall back to the configured `language` and offer a "Hindi / Hinglish" default in the wizard (store `language = "hi"` when chosen). Never translate (task must stay "transcribe").
4. Loudness: normalize quiet but non-silent tracks (peak normalize, limited gain) before Whisper.
5. Tests for each: silent-track warning, VAD/no-hallucination path (mock model), language fallback, Bluetooth-default mic choice.

Do not commit, push or tag. Do not stop or touch the user's running CallScribe instance or port 8765. Done when desktop pytest passes.

---
# ADDENDUM from the owner (higher priority than the above): earbuds must just work, and cloud summaries

Owner: "users talk on earbuds too; I want the best approach, easy, fast and lightweight." So Bluetooth earbuds/headsets are a primary case, not a warning-only case.

## A. Capture that works with earbuds, without BlackHole (macOS)
- Them (other side): add a small Swift helper `callscribe-audiotap` (built from source in this repo with swiftc, no third-party deps, bundled into CallScribe.app/Contents/Resources, built in CI on the macOS jobs) that uses the Core Audio **process tap** API (AudioHardwareCreateProcessTap + aggregate device, macOS 14.4+) to capture the audio output of the call app process (WhatsApp, Meet in a browser, Zoom, Teams, FaceTime...) regardless of the output device (speakers, wired, Bluetooth). It writes 16 kHz mono s16le PCM to stdout and exits cleanly on SIGTERM/stdin close. It needs the "System Audio Recording" permission (NSAudioCaptureUsageDescription in Info.plist); the wizard explains it. Python reads the pipe as the "Them" track. BlackHole stays only as a fallback for macOS older than 14.4; the wizard must not ask for BlackHole on 14.4+.
- You (mic), Bluetooth case: macOS switches earbuds from A2DP to HFP when the call starts, which changes the input device format; a stream opened before or during that switch delivers silence. Open the mic after the call is detected, listen for device/format changes and for >3 s of digital silence, and transparently reopen the stream at the device's current native rate (resample to 16 kHz). Keep the existing silence warning only if reopening does not fix it. Test with a mocked device-change sequence.
- Windows: confirm WASAPI loopback of the default render endpoint follows the device when a Bluetooth headset becomes the default during a call (re-open on default device change), and that the mic does the same.
- Android: in the Android brief notes, make sure the Shizuku VOICE_CALL / uplink+downlink path and the accessibility fallback work when a Bluetooth headset is connected (SCO active); add a unit-testable decision for the audio source when BT SCO is on. (Code only, no device here.)

## B. Summary provider: OpenAI-compatible API (owner's "xingapi"), Ollama stays the free local option
- Add a provider `openai_compatible` with settings: base_url (default empty; owner will use `https://api.xingchiapi.com/v1`), model (owner default `gpt-6.1-sol`), and API key.
- The API key must be stored only in the OS credential store via `keyring` (macOS Keychain / Windows Credential Manager), never in config.toml, logs, diagnostics, notes or the repo. Settings UI: a password field + "Test connection" (lists models or does a tiny completion), "Remove key".
- Privacy: this sends the transcript to the chosen server, so it is opt-in with a clear one-line notice in Settings and in the wizard's summary step ("Cloud summary: fast, needs internet and an API key; Ollama: free and private on this computer"). Wizard offers: Ollama (local) / Cloud API (OpenAI-compatible) / Transcript only.
- Implement with plain HTTPS (httpx/requests already in deps if present, else urllib) to POST {base_url}/chat/completions, timeouts, retries with backoff, streaming not required. Same summary prompt/format as the Ollama path (summary, key points, action items, in the transcript's language, Hindi/Hinglish friendly). Long transcripts: chunk + merge.
- "Reprocess summary" button on existing notes so old notes (like today's) can be summarised later.
- Tests with a mocked HTTP server: success, 401 bad key, timeout, key never written to disk/logs (grep the temp HOME after the test).

Do not commit, push or tag. Do not store or print any real API key. Done when desktop pytest passes, the Swift helper compiles locally with `swiftc` and the packaged app bundle check still passes.

## C. Extra (same run)
- macOS fallback chain for "Them": Core Audio process tap (14.4+) → ScreenCaptureKit app-audio capture (13+, excludesCurrentProcessAudio, filter to the call app) → BlackHole (last resort). Mic on macOS 15+: if the Bluetooth mic still gives silence after reopening, try ScreenCaptureKit `captureMicrophone`.
- Windows: prefer WASAPI **process loopback** (Windows 10 2004+, AUDIOCLIENT_ACTIVATION_TYPE_PROCESS_LOOPBACK, include process tree) for the call app; fall back to endpoint loopback. Mic: default communications capture device, follow changes.
- Android onboarding: when a Bluetooth headset is connected, recommend Shizuku mode; accessibility-mode mic source follows the BT SCO mic.
- Transcription speed: optional cloud transcription through the same OpenAI-compatible provider's `/audio/transcriptions` if the server supports it (detect via Test connection), opt-in with the privacy notice; local Whisper default for low RAM = `small` int8 with VAD. Language options: Auto / Hindi / English / Hinglish.
- Android: if the app stores any API key, use Android Keystore-backed encrypted storage (not needed if summaries happen on desktop only).

---
## Completion record — 2026-12-11

Desktop work for the original brief and both addendums is implemented. The later
instruction explicitly excludes `android/` and `.github/workflows/android-smoke.yml`;
neither has been edited. No running CallScribe instance, existing app bundle,
user notes/config or port 8765 was used for validation. No commit/push/tag.

- **Capture:** Swift source now compiles with plain `swiftc -O`, also with macOS
  13 deployment targets for ARM64 and Intel. Process taps include app audio
  subprocesses on 14.4+; ScreenCaptureKit filters app audio on 13+ and excludes
  current-process audio; BlackHole is the last fallback. A READY/error protocol
  detects helper startup failure and a monitor handles runtime helper exit.
  The helper writes mono 16 kHz s16le, bounds its queue and stops on SIGTERM or
  stdin EOF. Packaging includes it at `Contents/Resources/callscribe-audiotap`
  (PyInstaller's executable symlink) and supplies the audio privacy descriptions.
- **Microphone:** automatic built-in selection for a Bluetooth Mac default,
  explicit headset choice, native-rate capture/resampling, live CoreAudio
  rate/default/transport reads instead of relying on cached PortAudio formats,
  reopen on format/device changes or persistent silence, then macOS 15 SCKit
  microphone recovery. Setup/Settings have explicit temporary meter tests;
  unresolved silence is logged/notified and retained in the note. Capture gaps
  retain call-clock alignment; stopping during recovery cleans up the helper.
- **Windows:** OS API process-tree WASAPI activation with render-endpoint fallback,
  communications-role microphone and endpoint-change recovery. Process-loopback
  activation is attempted where available; Microsoft's documented minimum is
  build 20348, so older Windows 10 builds use endpoint loopback. Native Windows
  audio remains a hardware/runtime validation item; mocked switching/fallback
  tests pass on this Mac.
- **Transcription:** VAD, no previous-text conditioning, no-speech/log-probability
  filters, silent-PCM short circuit, bounded quiet-track normalization, uncertain
  language retry, Auto/Hindi/English/Hinglish choices and transcribe-only behavior.
  Small local models use int8. Optional cloud transcription has its own model
  field and privacy opt-in; Test connection probes with generated silence only.
- **Cloud summaries:** HTTPS OpenAI-compatible client, timeouts/backoff, six-section
  shared prompt and chunk/merge; wizard offers local/cloud/transcript-only choices.
  Existing notes' Re-summarise path uses the chosen provider. Keys use explicitly
  selected native `keyring` backends only. Saving/testing/removing keys never
  persists them in TOML, diagnostics, notes or logs; removing a key disables
  existing clients immediately. Redirects are refused, provider-echoed keys are
  redacted, and packaged HTTPS uses bundled CA certificates.

Verification on the final desktop code:

- `.venv/bin/python -m pytest -q`: **245 passed** in 45.46 s.
- `swiftc -O desktop/native/callscribe-audiotap.swift -o <scratch>/callscribe-audiotap`:
  pass; `--check`: pass without devices/permissions. macOS 13 ARM64 compile is
  clean. Intel cross-compile succeeds with a local SDK compatibility archive warning.
- Fresh isolated `packaging/build.py --build-root <scratch>/verified-package`:
  ad-hoc codesign/verification, direct **bundle-check + headless-check**, DMG
  verification, and mounted read-only **bundle-check + headless-check** all pass.
- Isolated DOM validation: modern-Mac permission guidance, no BlackHole routing
  prompt, all three summary choices, cloud-field clearing, mic level/status and
  accessible labels pass. `actionlint` 1.7.11 and `git diff --check` pass.
- Mock HTTP tests cover success/chunk-merge, 401, slow-server and transport timeout,
  transcription capability, key removal, response redaction and recursive temp-HOME
  scans for the fake key. No real key or cloud service was used.

Artifacts are outside existing distributions:
`/private/var/folders/r6/59zpr27x6zl9v5g750hc314m0000gn/T/opencode/callscribe-call-quality.uV55El/verified-package/dist/`.
Real Bluetooth call capture, native Windows audio, OS permission prompts and a
real provider's transcription compatibility have not been exercised in this run.

Android handoff from the excluded addendum scope: recommend Shizuku with Bluetooth
connected; choose SCO-aware accessibility mic sources and unit-test that decision;
verify shell VOICE_CALL/uplink+downlink capture under SCO on physical hardware.
Desktop-only cloud processing introduces no Android API key. Any later Android
cloud key must use Keystore-backed encrypted storage.
