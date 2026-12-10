# Feature: proper window app for CallScribe Desktop

Today the app is only a menu-bar menu plus Markdown files. Add a real desktop window, free and open-source only, macOS and Windows.

Approach: pywebview (BSD) window showing a local web UI (plain HTML/CSS/JS, no CDN, no build step, files inside the package) served by the existing HTTP server on 127.0.0.1. Add JSON endpoints the UI needs; keep the existing /upload, /notes/{id}, /health contract unchanged.

Screens:
1. Calls list (left sidebar): every note in ~/CallNotes, newest first, with date, time, app name (WhatsApp, Meet, Zoom, Phone, Test...), duration, status badge (processing, summary pending, ready). Search box across titles, summaries and transcripts.
2. Call detail (main pane): summary sections rendered nicely (Short summary, What I was asked to do, Action items as a checklist with owner and deadline, Decisions, Names/numbers/dates, Open questions), then the full transcript with "You" / "Them" / "Speaker" lines in different colours and timestamps. Audio player for the saved audio. Buttons: Re-summarise (re-run summary, e.g. after Ollama is installed), Open in Finder/Explorer, Copy summary, Delete (asks for confirmation, moves to a .trash folder inside ~/CallNotes instead of hard delete).
3. Top bar: big Start/Stop recording button with a live timer and a red recording dot, Auto-detect toggle, status chips: Ollama (running / not installed), BlackHole/loopback device (found / missing), Whisper model.
4. Settings screen editing config.toml: Whisper model, Ollama model, summary provider (ollama / claude), notes folder, watched folder, server port and token, auto-detect on/off. Validate and save.
5. Drag and drop an audio file onto the window to process it (same as `callscribe process`).

Look: clean, modern, dark and light theme following the OS, readable fonts, no clutter.

Wiring: new CLI command `callscribe app` opens the window (and starts the server and recorder in the same process). The tray menu gets "Open CallScribe" as its first item. Window close hides to tray rather than quitting.

Tests (pytest, no network, no audio devices, no Ollama): JSON list/detail endpoints, search, settings save/validate, delete-to-trash. Keep all existing tests passing. Update README. Add pywebview to an optional extra `ui` and to the install instructions.

Done when `pytest` passes and `callscribe app` starts without errors (it may be run headless in tests by checking the server part only).

## Additions (also required)
- Home: live level meters for You (mic) and Them (system audio) while recording; current status text: Idle / Recording <App> call / Transcribing / Summarizing.
- Calls list rows show a one-line summary.
- Call detail: clicking a transcript line seeks the audio player to that timestamp.
- Settings: live Ollama status check with a "how to install" hint; BlackHole detected or not with setup help; phone pairing section showing this Mac's LAN IP, port 8765 and the token as text and as a QR code (generated locally, e.g. the `qrcode` package, no network) for the Android app.

## Also: double-click Mac app
The user wants to test by opening an app, not from Terminal. Add `scripts/make_mac_app.sh` that creates `CallScribe.app` (a minimal .app bundle: Info.plist with bundle id com.callscribe.desktop, LSUIElement false, NSMicrophoneUsageDescription "CallScribe records your side of calls", an icon generated locally, and a launcher that runs this project's .venv `callscribe app`). Run it so that `dist/CallScribe.app` exists and opens the window when double-clicked. Document it in README.
