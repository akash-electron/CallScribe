# SPEC: CallScribe Desktop

Free, private call recorder and summarizer for macOS and Windows. Python 3.11+.

- Tray or menu-bar app (pystray) with: Start recording, Stop recording, Auto-detect calls on/off, Open notes folder, Quit. CLI: `callscribe run` (tray) and `callscribe process FILE`.
- Capture two channels and keep them separate: "You" is the default mic, "Them" is system audio. Windows: WASAPI loopback (pyaudiowpatch or soundcard). macOS: read system audio from the "BlackHole 2ch" input device (user routes output through a Multi-Output Device). Save 16 kHz WAV per channel plus a mixed file.
- Auto-detect: poll every 3 s. Windows: registry HKCU\Software\Microsoft\Windows\CurrentVersion\CapabilityAccessManager\ConsentStore\microphone (packaged and NonPackaged) where LastUsedTimeStop is 0 for WhatsApp, chrome or msedge (Meet), zoom, teams. macOS: CoreAudio kAudioDevicePropertyDeviceIsRunningSomewhere on the default input via ctypes, plus one of WhatsApp, zoom.us, Google Chrome, Microsoft Teams, FaceTime running. End of call: app no longer using the mic (Windows), or 60 s of silence on the Them channel (macOS), or manual stop.
- On start show a notification: "Recording. Remember to tell the other person."
- Transcription: faster-whisper, model configurable (default large-v3-turbo, fallback small), language auto (Hindi, English, Hinglish). Transcribe each channel separately with timestamps and merge into lines like "[mm:ss] You: ..." and "[mm:ss] Them: ...". Never drop or shorten any words. A single-channel file (e.g. from a phone) is labelled "Speaker".
- Summary, free and local: Ollama HTTP API (default model qwen2.5:7b, configurable). Chunk long transcripts and merge. Sections: Short summary; What I was asked to do; Action items with owner and deadline; Decisions; Important names, numbers, dates, amounts; Open questions and follow-ups. If Ollama is unreachable, still save the transcript and mark the summary pending. Optional: if ANTHROPIC_API_KEY is set and config says provider = claude, use the official anthropic Python SDK with model claude-opus-5-5. Default stays Ollama.
- Output: ~/CallNotes/YYYY-MM-DD_HH-MM_APPNAME.md (summary first, then full transcript), audio kept alongside. Desktop notification when ready.
- Phone input: (a) watch ~/CallNotes/inbox and an optional configured folder (e.g. Google Drive) for m4a, mp3, wav, ogg, amr, aac and process new files; (b) small HTTP server on port 8765: POST /upload (multipart audio plus optional token header from config), GET /notes/ID returns the markdown when ready, GET /health.
- config.toml in ~/CallNotes. README with step-by-step setup for macOS (BlackHole, Multi-Output Device, ffmpeg, Ollama and `ollama pull qwen2.5:7b`) and Windows. pytest tests for transcript merging, chunking and the upload endpoint.

## Build environment notes (this Mac)
- Python: /opt/homebrew/bin/python3.11. Use a venv at ./.venv inside this folder. Install as a package (pyproject.toml) with a `callscribe` console script.
- ffmpeg is installed. Ollama is NOT installed: code and tests must not require it (mock it in tests).
- Tests must not download Whisper models or need audio devices (mock them).
- API contract the Android app uses (keep exactly): POST /upload (multipart field "file", optional header "X-CallScribe-Token") returns JSON {"id": "..."}; GET /notes/{id} returns 202 while processing, 200 with markdown when ready, 404 unknown; GET /health returns 200.
