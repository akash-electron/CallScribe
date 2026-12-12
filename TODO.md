# What's left (TODO)

Last updated: 11 December 2026. Everything below is still open. Finished work is in the git history and in [KNOWN-ISSUES.md](KNOWN-ISSUES.md).

## Done for v0.1.4 (pushed, not yet released)

- Normal mode: setup asks only for Microphone and Notifications. WhatsApp recording is under Advanced.
- SIM calls: automatic import of the phone's own call recorder files (vivo, Xiaomi, Samsung, OnePlus/Oppo folders).
- Home "Auto-record ON/OFF" card.
- Android auto-update: daily check, SHA-256 and signer verification, install confirmation, never during a call.
- WhatsApp capture default: `VOICE_RECOGNITION` plus the vendor audio hints, with a silence watchdog.
- WhatsApp audio test: a source matrix, with labelled clips the owner picks from.
- Smart enhance for WhatsApp/VoIP recordings. Kotlin DSP; the original is kept.
- Audio route detection (earpiece / speaker / earbuds) and a "Use speaker" action with earbuds.
- Release workflow can build a signed test APK without publishing.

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
  - [ ] Payment-safe: no Developer options/Wireless debugging in normal use, a dev-options warning card, "Pause for payments" (notification + QS tile), and a turn-back-on reminder (android/FIX-V014-PAYMENT-SAFE.md).
  - [ ] Settings as uniform rows that each open their own screen (Appearance, Language, Phone calls, WhatsApp, Recording rules, Notifications, Updates, Privacy, Summary, About).
  - [ ] Right-side drawer: owner profile + Follow/Star/Instagram at the top, CallScribe, About me, version, section list, footer (android/ui-v2/UI-7-SETTINGS-DRAWER.md).
  - [ ] Version: owner mentioned "0.2"; confirm v0.2.0 vs v0.1.4 before tagging.
  - [ ] Pay during a WhatsApp call: recording continues after "Pause for payments"; call end is detected by audio mode (android/FIX-V014-PAY-DURING-CALL.md).
  - [ ] Record only from answer, not during ringing (android/FIX-V014-ANSWER-START.md).
  - [ ] Release, then move downloads to CallScribe-releases, then make the code repo private (owner's "haan" needed for each).
- NEXT (owner): on-phone automatic summary + smart title for every call, offline.
  - Optional cloud mode (owner's note: docs/research/groq-audio-to-notes-api.md): Groq free tier (whisper-large-v3-turbo + a chat model) for faster/better transcripts and notes. It's opt-in only, with the user's own API key stored on the device (never in the repo). Show a clear "audio leaves your phone" consent. Handle the 25 MB limit by chunking, and 429 retries.
  - vivo's Recorder AI title (BlueLM) is a private vivo service with no public API, so it can't be used.
  - Plan (free/OSS): whisper.cpp on-device transcription (Hindi/English, base/small model, optional download), then a small open-weight LLM (Gemma 3 1B / Qwen2.5 1.5B via llama.cpp) for the title, summary and action items. Run it after the call when charging or idle, with a fallback to the desktop app.
- Web version of the intro animation for the website (web/intro/, brief web/INTRO-WEB.md; first run in progress); later a landing/download page around it. Hosting to be decided by the owner.
- App hardening (owner's request, later): if Developer options / USB debugging / a debugger / root / hooking (Frida, Xposed) / emulator / a tampered signature is detected, refuse to open, except on the owner's own device (allowlist by a signed owner token, not by a hardcoded ID).
  Notes before building:
  - Many normal users keep Developer options ON, so a hard block on that alone would lock them out. Prefer: block debugger, root/hooks and tampered APKs; show a warning for Developer options.
  - The v0.1.5 earbuds pass-through helper needs Wireless debugging, so this conflicts with it; decide which wins.
  - Idea to ask the owner about (not requested yet): an optional app lock (fingerprint / PIN) when opening CallScribe, so recordings stay private.
  - The repo is open source, so anyone can rebuild without the checks. The checks protect the official signed APK only (signature check + Play Integrity is not free/OSS, so use local checks).
- WhatsApp recording starts while the call is still ringing; record only from answer (brief: android/FIX-V014-ANSWER-START.md, after UI v2).
- UI v2 (theme, intro, flow, Phone/WhatsApp sections, contact rules, About, audio device name): briefs in android/ui-v2/, in progress.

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
