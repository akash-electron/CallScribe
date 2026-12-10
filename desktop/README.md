# CallScribe Desktop

CallScribe is a private, local call recorder and note generator for macOS and
Windows. Audio stays on the computer. Transcription uses
[faster-whisper](https://github.com/SYSTRAN/faster-whisper), and summaries use
Ollama by default.

## Install

Python 3.11+ is required. From this directory:

```bash
python3.11 -m venv .venv
source .venv/bin/activate                 # Windows: .venv\\Scripts\\activate
python -m pip install -e '.[dev,audio,transcription,tray,ui]'
callscribe init
callscribe app
```

The first transcription downloads the configured Whisper model. Tests never
download a model and never access a microphone.

The optional `ui` extra installs [pywebview](https://pywebview.flowrl.com/)
(BSD), a native macOS/Windows window around the bundled HTML/CSS/JavaScript,
and the open-source tray and local QR dependencies. There is no CDN, JavaScript
build step, or hosted UI. Windows uses the Microsoft Edge WebView2 runtime
(included on current Windows installations); install that runtime if pywebview
reports it missing. macOS uses the system WebKit runtime. Audio capture still
needs the `audio` extra and the setup below.

## macOS setup

1. Install [BlackHole 2ch](https://existential.audio/blackhole/) and restart
   audio applications.
2. In **Audio MIDI Setup**, create a Multi-Output Device containing your normal
   speakers/headphones and **BlackHole 2ch**. Select it as system output.
3. Set `system_device = "BlackHole 2ch"` in `~/CallNotes/config.toml` if it is
   not detected automatically.
4. Install ffmpeg (for example, `brew install ffmpeg`).
5. Install Ollama, then run:

   ```bash
   ollama pull qwen2.5:7b
   ```

6. Grant microphone access to the terminal or packaged app in **System
   Settings → Privacy & Security → Microphone**.

## Windows setup

1. Install ffmpeg and ensure it is on `PATH`.
2. Grant microphone access to CallScribe and the calling application in
   **Settings → Privacy & security → Microphone**.
3. Install the optional audio dependencies shown above. CallScribe uses the
   default microphone for **You** and WASAPI speaker loopback through
   `soundcard` for **Them**.
4. Install Ollama and run `ollama pull qwen2.5:7b`.

## Run

```bash
callscribe app                 # open the desktop window, tray, server and watcher
callscribe run                 # same app, initially hidden in the tray/menu bar
callscribe process recording.m4a
callscribe serve               # phone upload API only
```

The tray's first item is **Open CallScribe**. Closing the window hides it to the
tray, so recording, phone uploads and processing continue. Use **Quit** in the
tray to exit. Run only one instance for each configured port. If an older
CallScribe process is already running, quit it from its tray menu before
starting the updated app.

The window includes:

- **Home and recording:** choose the call app, start/stop with a live timer,
  view separate **You** (mic) and **Them** (system audio) meters, and enable
  auto-detection. The status changes between Idle, Recording, Transcribing and
  Summarizing. A start shows **“Recording. Remember to tell the other person.”**
- **Calls:** every Markdown note in the configured notes folder, newest first,
  with app, date, time, duration, a one-line summary and processing/summary
  pending/ready status. Search titles, summaries and transcripts; `Cmd+F` /
  `Ctrl+F` focuses search.
- **Call detail:** the six summary sections, persistent action checkboxes
  (including the original owner/deadline text), the complete coloured
  You/Them/Speaker transcript and the saved audio. Click a transcript line to
  seek and play from its timestamp. Re-summarise retries the summary without
  transcribing again. You can copy the summary or reveal the note in
  Finder/Explorer.
- **Import:** drop audio anywhere in the window or use **Import audio**. This
  uses the same processing pipeline as `callscribe process` and the phone API.
- **Settings:** validate and save Whisper/Ollama models, summary provider,
  notes/watched folders, server port/token and auto-detect to `config.toml`.
  Model, folder, token and detection changes apply immediately; restart for a
  port change. Stop recording and wait for processing before saving settings.
  Changing the notes folder leaves existing notes in their original location;
  the config file retains its original location for the next launch.
- **Setup and pairing:** live Ollama and BlackHole/WASAPI checks with setup
  guidance. Android pairing shows this computer's LAN IP, active port (8765 by
  default), token and a locally generated QR containing
  `{"address":"LAN_IP:PORT","token":"..."}`. Enter the displayed address and
  token in the Android app's Desktop settings if its version has no QR reader.

The interface follows the OS light/dark theme. Selecting **Claude** in Settings
uses the existing optional `claude` extra and `ANTHROPIC_API_KEY`; this sends
transcript text to Anthropic. Ollama remains the default local provider.

Notes and channel WAVs are written to `~/CallNotes`. The inbox watcher also
processes supported files copied into `~/CallNotes/inbox` or folders listed in
`config.toml`.

New notes keep a small JSON sidecar for app name, duration, audio associations
and checked actions. Existing Markdown notes work without migration, with
duration/audio inferred where possible. Some older notes without audio
associations may need their audio opened directly from the notes folder.
**Delete** asks for confirmation and moves the note, sidecar and associated
audio into `CallNotes/.trash/`; it never hard-deletes them. Audio shared with
another older note is retained. Recover a trashed call by moving its files
back into the notes folder.

## Android upload API

The server listens on `0.0.0.0:8765` by default so a phone on the same LAN can
reach it (set `host = "127.0.0.1"` for desktop-only use). It intentionally follows
the Android contract exactly:

```bash
curl http://127.0.0.1:8765/health
curl -F file=@call.m4a http://127.0.0.1:8765/upload
curl http://127.0.0.1:8765/notes/ID
```

`POST /upload` returns `{"id":"..."}` immediately. While processing,
`GET /notes/ID` returns 202; when ready it returns the Markdown with 200, and
unknown IDs return 404. Set `[server] token = "..."` to require the
`X-CallScribe-Token` header.

The window loads at `http://127.0.0.1:8765/` (or your configured port). Desktop
UI and JSON controls are restricted to loopback clients and local origins even
when the phone server is LAN-accessible. The Android endpoints above keep
their existing response contract. Desktop endpoints include:

| Method | Path | Behavior |
| --- | --- | --- |
| GET | `/api/calls?q=...` | List/search notes and current processing jobs |
| GET | `/api/calls/{id}` | Summary sections, transcript segments and audio URL |
| GET | `/api/calls/{id}/audio` | Saved audio, with byte ranges for seeking |
| POST | `/api/calls/{id}/resummarize` | Retry a summary in the background |
| PATCH | `/api/calls/{id}/actions` | Save `{"index":0,"checked":true}` |
| DELETE | `/api/calls/{id}` | Move to Trash with `{"confirmed":true}` |
| POST | `/api/calls/{id}/reveal` | Reveal the note in Finder/Explorer |
| GET, PUT, PATCH | `/api/settings` | Read, validate and save settings |
| GET | `/api/status` | Recording, timer, channel levels and processing state |
| POST | `/api/recording/start`, `/api/recording/stop` | Control the shared recorder |
| POST | `/api/import` | Import multipart `file` from the desktop |
| GET | `/api/diagnostics` | Ollama and loopback setup checks |
| GET | `/api/pairing`, `/api/pairing/qr` | Pairing details and locally generated SVG QR |

## Test

```bash
./.venv/bin/python -m pytest
./.venv/bin/callscribe app --headless --check
```

The test suite uses fake transcription and summary clients. It does not need
Ollama, Whisper model files, ffmpeg, or audio hardware. Tests use temporary
notes and loopback HTTP only, with model/setup checks mocked. Install the `ui`
extra to include the QR test; otherwise that test is skipped. Native window
lifecycle is tested with a fake pywebview, while `--headless --check` starts
the real app server and exits without importing pywebview, watching folders or
starting auto-detection. It uses the configured port, so use a separate test
config if another instance already owns that port:

```toml
[app]
call_notes_dir = "/absolute/path/to/temporary/CallNotes"
[server]
host = "127.0.0.1"
port = 0 # choose an available port for a startup check
```

```bash
./.venv/bin/callscribe app --headless --check --config /path/to/test-config.toml
```
