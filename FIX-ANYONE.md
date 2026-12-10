# Feature: works for anyone who downloads it (not just the developer's Mac)

The GitHub release must work for a stranger on a fresh Mac, Windows PC or any Android phone. Keep everything that already works.

1. Desktop first-run setup wizard (Mac and Windows), shown on first launch and reachable later from Settings:
   - UI language: English and Hindi at minimum (simple string table, default from OS locale).
   - Microphone permission request with a plain explanation.
   - System audio: macOS: detect BlackHole 2ch; button opens the official BlackHole download page (https://existential.audio/blackhole/); in-app step-by-step guide for creating the Multi-Output Device; a "Test" button that plays a short tone and checks it is captured on the Them channel. Windows: WASAPI loopback needs no setup, just run the same test.
   - Whisper model choice by RAM (small under 12 GB, large-v3-turbo at 16 GB+, user can change) with a download progress bar and resume after interruption.
   - Ollama: detect it; button opens the official download page (https://ollama.com/download); once it is running, pull the chosen model through the Ollama HTTP API with progress shown in the app. A clear "Skip, transcript only" path.
   - Finish with a 10-second test recording that shows its transcript.
2. No hardcoded paths, usernames, IPs, ports or tokens anywhere in app code: defaults come from config or are generated on first run (pairing token, TLS cert). Notes folder default per OS (~/CallNotes on macOS and Linux, Documents\CallNotes on Windows), changeable in Settings. Keep existing ~/CallNotes data working.
3. Android onboarding must work for any user: pairing via QR from any desktop (or manual entry), the Shizuku guide, brand-specific battery/autostart guidance chosen from Build.MANUFACTURER, no assumptions about the user's phone or language (English + Hindi strings).
4. Friendly error messages everywhere instead of stack traces (desktop window and Android), plus a "Copy diagnostics" button on both that copies OS/app versions, device names, permission and component status, but no transcripts, names, numbers, tokens or file contents.
5. README.md at the root: a simple "Download and install" guide for non-technical users per platform, in English and Hindi, including the first-run wizard steps, the macOS right-click > Open step, the Windows SmartScreen step, and Android "install unknown apps".
Tests: wizard state machine, RAM-based model choice, per-OS notes folder default, diagnostics contain no personal data, Android string resources exist in both languages.
Do not commit, push or tag. Do not touch the user's running CallScribe app or port 8765. Done when desktop pytest and android testDebugUnitTest pass, the PyInstaller macOS build still produces the dmg, and the packaged app starts headless with a fresh empty HOME.
