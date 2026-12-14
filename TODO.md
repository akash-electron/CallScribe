# What's left (TODO)

Last updated: 14 December 2026.

## Done for v0.1.4 and the web intro (pushed, not yet released)

- Normal mode: setup asks only for Microphone and Notifications. WhatsApp recording is under Advanced.
- SIM calls: automatic import of the phone's own call recorder files (vivo, Xiaomi, Samsung, OnePlus/Oppo folders).
- Home "Auto-record ON/OFF" card.
- Android auto-update: daily check, SHA-256 and signer verification, install confirmation, never during a call.
- WhatsApp capture default: `VOICE_RECOGNITION` plus the vendor audio hints, with a silence watchdog.
- WhatsApp audio test: a source matrix, with labelled clips the owner picks from.
- Smart enhance for WhatsApp/VoIP recordings. Kotlin DSP; the original is kept.
- Audio route detection (earpiece / speaker / earbuds) and a "Use speaker" action with earbuds.
- Release workflow can build a signed test APK without publishing.
- [x] Accurate import status, 24-hour backfill and a fix for the App language picker (afd751e).
- [x] Normal use needs no Developer options or Wireless debugging. A warning card flags Developer options (752a587).
- [x] "Pause for payments" from the notification or Quick Settings tile, with an optional reminder to turn recording back on (752a587).
- [x] Uniform Settings rows each open their own screen (752a587).
- [x] Right-side drawer with owner profile, links, sections and improved back navigation (752a587, 1bb0376).
- [x] WhatsApp recording continues after "Pause for payments" mid-call. Audio mode signals call end (363e4b9).
- [x] WhatsApp recordings start at answer after trimming 2 s of pre-roll. Missed or declined calls save nothing (340a2da).
- [x] UI v2 covers the theme, intro, setup flow, Phone and WhatsApp sections, recording rules, About and audio device name (4195a91, e77d78e).
- [x] The full intro plays on slow launches and when reopening the app (197cb38, da254e4, 233e9be, 84bdde2).
- [x] Web intro animation in `web/intro/` (b63f07e).

## 1. Before releasing v0.1.4

- [x] "Unknown caller" fix for incoming calls.
- [ ] Build the signed test APK and install it on the owner's phone. The phone is disconnected right now.
- [ ] The owner tests on the phone:
  - [ ] SIM call: appears in Calls automatically; the owner listens.
  - [ ] WhatsApp call on the earpiece: auto-recorded, enhanced; the owner listens.
  - [ ] WhatsApp call on the speaker: both voices clear.
  - [ ] Incoming call shows the name or number, not "Unknown".
- [ ] The owner says OK. Then: secret scan, CI green, tag `v0.1.4`, release notes ("auto-update works from v0.1.4 on"), and verify the downloads and signature.
- [ ] Update README.md with the v0.1.4 features.

## 2. v0.1.5: WhatsApp other side with earbuds (pass-through)

- [ ] Test `android/spike-passthrough/` on the owner's vivo with earbuds:
  - can the owner still hear properly, with no echo, and is the delay acceptable? The emulator showed about 270 ms;
  - is the other side clear in the recording? The owner listens.
- [ ] If it works: an optional "Earbuds / HD mode" in Advanced. It needs Developer options and Wireless debugging. Off by default, with a clear banking-app warning.
- [ ] If the delay is too high: keep "Use speaker" as the earbuds answer, and document it.

## 3. Banking-app friendliness

- [ ] Payment-safe mode: pause the Accessibility recording automatically when a banking/UPI app is in front (UsageStats). Brief: `android/FIX-NORMAL-APP.md`, Part B.
- [ ] Smart Accessibility: active only during calls, with packageNames limited to call apps.

## 4. Other Android items

- In progress (owner, 2026-12-12):
  - [ ] Version: owner mentioned "0.2"; confirm v0.2.0 vs v0.1.4 before tagging.
  - [ ] Release, then move downloads to CallScribe-releases, then make the code repo private (owner's "haan" needed for each).
- NEXT (owner): on-phone automatic summary + smart title for every call, offline.
  - Optional cloud mode (owner's note: docs/research/groq-audio-to-notes-api.md): Groq free tier (whisper-large-v3-turbo + a chat model) for faster/better transcripts and notes. It's opt-in only, with the user's own API key stored on the device (never in the repo). Show a clear "audio leaves your phone" consent. Handle the 25 MB limit by chunking, and 429 retries.
  - vivo's Recorder AI title (BlueLM) is a private vivo service with no public API, so it can't be used.
  - Plan (free/OSS): whisper.cpp on-device transcription (Hindi/English, base/small model, optional download), then a small open-weight LLM (Gemma 3 1B / Qwen2.5 1.5B via llama.cpp) for the title, summary and action items. Run it after the call when charging or idle, with a fallback to the desktop app.
- [ ] Build a landing/download page around `web/intro/`. The owner decides where to host it.
- [ ] Repo root cleanup. Decide whether to move 10 `FIX-*.md` briefs to `docs/briefs/` and whether to delete or gitignore 60 `*.log` files. Get the owner's "haan" before deleting anything.
- App hardening (owner's request, later): if Developer options / USB debugging / a debugger / root / hooking (Frida, Xposed) / emulator / a tampered signature is detected, refuse to open, except on the owner's own device (allowlist by a signed owner token, not by a hardcoded ID).
  Notes before building:
  - Many normal users keep Developer options ON, so a hard block on that alone would lock them out. Prefer: block debugger, root/hooks and tampered APKs; show a warning for Developer options.
  - The v0.1.5 earbuds pass-through helper needs Wireless debugging, so this conflicts with it; decide which wins.
  - Idea to ask the owner about (not requested yet): an optional app lock (fingerprint / PIN) when opening CallScribe, so recordings stay private.
  - The repo is open source, so anyone can rebuild without the checks. The checks protect the official signed APK only (signature check + Play Integrity is not free/OSS, so use local checks).

- [ ] "Share to CallScribe": import any audio file shared from another app.
- [ ] Quick Settings tile: start or stop recording by hand.
- [ ] Unanswered remaining spike checks on vivo:
  - does the helper survive Developer options OFF?
  - can it be re-armed over a hotspot or a Wi-Fi network without internet?

## 5. Desktop (Mac / Windows)

- [ ] Desktop auto-update is built (commit 0edac87) and ships with the next desktop release.
- [ ] Full Mac UI and QA pass. Brief: `desktop/FIX-MAC-UI-AND-QA.md`.

## 6. Owner's manual steps

- [ ] Upload `assets/social-preview.png` in GitHub → Settings → Social preview.
- [ ] Uninstall Cube ACR from the phone once CallScribe works (it was installed only for learning).
- [ ] Optional: delete the analysis files in `~/re-work/` (they are outside the repo).
