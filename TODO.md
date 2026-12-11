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

- [ ] "Unknown caller" fix for incoming calls: OpenCode run in progress. Brief: `android/FIX-V014-CALLER.md`.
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
