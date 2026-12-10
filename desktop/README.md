# CallScribe Desktop

CallScribe is a private, local call recorder and note generator for macOS and
Windows. Audio stays on the computer by default. Transcription uses
[faster-whisper](https://github.com/SYSTRAN/faster-whisper), and summaries use
Ollama by default.

## Install

Python 3.11+ is required. From this directory:

```bash
python3.11 -m venv .venv
source .venv/bin/activate                 # Windows: .venv\\Scripts\\activate
python -m pip install -e '.[dev,audio,transcription,tray,ui,contacts]'
callscribe init
callscribe app
```

The first launch opens a resumable English/Hindi setup wizard. It requests
microphone access only after your click, guides native app audio/WASAPI setup and tests
the Them channel with a tone, recommends a Whisper model from physical RAM,
offers resumable downloads, Ollama/cloud/transcript-only choices, then shows the transcript
of a temporary 10-second recording. Reopen it and copy a report without personal
data in Settings. See the [English/Hindi installation guide](../README.md#download).
Tests never download a model and never access a microphone.

The optional `ui` extra installs [pywebview](https://pywebview.flowrl.com/)
(BSD), a native macOS/Windows window around the bundled HTML/CSS/JavaScript,
and the open-source tray and local QR dependencies. There is no CDN, JavaScript
build step, or hosted UI. Windows uses the Microsoft Edge WebView2 runtime
(included on current Windows installations); install that runtime if pywebview
reports it missing. macOS uses the system WebKit runtime. Audio capture still
needs the `audio` extra and the setup below.

## macOS setup

1. On **macOS 14.4+**, allow **System Audio Recording** when CallScribe asks.
   CallScribe captures the selected call app's process audio, including its audio
   subprocesses, with speakers, wired earphones or Bluetooth earbuds. No routing
   driver is required. If process taps fail, **ScreenCaptureKit** captures only
   that app's audio (macOS 13+); this fallback needs Screen Recording permission.
   Screen frames are never registered as output or saved.
2. **BlackHole is the last fallback**, including on older macOS. Install
   [BlackHole 2ch](https://existential.audio/blackhole/), create a Multi-Output Device
   with your speakers/headphones in Audio MIDI Setup, enable drift correction,
   and select that output. Configure `system_device` only if needed.
3. In **Settings → Microphone**, choose Automatic or a specific mic, then use
   **Test microphone (8 seconds)** to see its live level. Automatic prefers the
   built-in Mac mic when the default input is Bluetooth; explicitly selecting
   earbuds uses their microphone. Native-rate input reopens on device/format
   changes and persistent silence. On macOS 15+, a silent Bluetooth mic also
   tries ScreenCaptureKit microphone capture before showing the warning.
4. Source installs need ffmpeg (for example, `brew install ffmpeg`); packaged apps
   include it and the dependency-free Swift audio helper.
5. For free local summaries, install Ollama, then run:

   ```bash
   ollama pull qwen2.5:7b
   ```

6. Grant microphone access to the terminal or packaged app in **System
   Settings → Privacy & Security → Microphone**.

If native audio and its fallbacks or Windows loopback cannot open, recording continues with **You**
only. A notification, the status bar and Home show the warning. Saved notes
retain it, and transcription processes only the microphone channel. A mic that
remains below about −60 dBFS after recovery also creates a visible warning in the
note. Quiet speech is normalized with at most 20 dB gain; silent PCM skips Whisper,
which uses VAD, no previous-text conditioning and no-speech/log-probability filters.
Choose Auto, Hindi, English or Hinglish; Hindi/Hinglish uses a Hindi speech hint,
never translation. Automatic
detection errors appear in Home and notifications (at most once per minute),
with diagnostics in `~/CallNotes/callscribe.log` (512 KB, two rotated backups).

### Distributable builds

Ready-to-run downloads and per-OS installation steps are in the [root Download section](../README.md#download).
For a local build, install the extras in this project's `.venv` and FFmpeg/ffprobe on the build host:

```bash
./.venv/bin/python -m pip install -e '.[dev,audio,transcription,tray,ui,contacts,packaging]'
./.venv/bin/python packaging/build.py --window-check
```

On Windows use `.venv\Scripts\python.exe` for the same commands. Omit
`--window-check` on a CI runner without a desktop session. The macOS helper
`bash scripts/make_mac_app.sh --window-check` runs the same builder.
Windows builds also need Inno Setup 6.2.2 (`ISCC.exe` on `PATH`, or set the
`ISCC` environment variable) to produce the setup installer.

PyInstaller creates a self-contained app in `dist/pyinstaller/macOS-arm64/CallScribe.app`
(or `macOS-x86_64`, or `Windows/CallScribe`). It includes Python, native libraries,
FFmpeg/ffprobe and `web/` assets. It never bundles a Whisper model or a user's cache,
configuration, TLS identity, recordings or notes. No Python installation or checkout
is needed at runtime. The old development bundle `dist/CallScribe.app` is not overwritten.

For an isolated build, add `--build-root /absolute/path/to/scratch`. The builder
compiles `native/callscribe-audiotap.swift` with `swiftc -O`, targeting macOS 13,
and bundles the executable in `Contents/Resources/callscribe-audiotap` with the
native credential backend. Both CI and macOS release jobs compile/check the helper.
Its `--check` exits without accessing devices or requesting permissions.

Release files go to `dist/releases/`: Mac architecture-specific `.zip` and `.dmg`,
or `CallScribe-Windows-Setup.exe` plus `CallScribe-Windows.zip` (onedir). The Windows
installer is per-user and does not require administrator access. Mac bundles include microphone and caller-title
privacy descriptions, use bundle id `com.callscribe.desktop`, and are ad-hoc signed
with `codesign -s -`; no paid account/notarization is involved. `hdiutil` creates and
verifies the DMG. The builder mounts it read-only and smoke-tests the app from that volume.
PyInstaller is GPL with its bootloader exception, allowing packaged applications.
FFmpeg is open source; the build host's FFmpeg configuration determines its LGPL/GPL license.

`--bundle-check` imports the packaged inference/data libraries and verifies native
UI/audio modules, web assets, data files and the included FFmpeg/ffprobe without
initializing GUI/audio backends or running those binaries. It exits without windows,
tray icons, servers, single-instance locks, network requests or model downloads.
`app --headless --check` verifies the services; `app --check` additionally
opens the native window, evaluates the loaded UI, then closes that test instance.
Checks without `--config` always use temporary data, loopback and OS-assigned ports,
with no folder watcher, auto-detection or recording. They can run alongside your usual app:

```bash
./.venv/bin/python packaging/smoke.py dist/pyinstaller/macOS-arm64/CallScribe.app --window
```

The smoke runner captures stdout/stderr in temporary files, including diagnostics
from the Windows windowed executable. Each check has a 90-second limit; timeouts
report both files before failing. CI builds and runs the same frozen Windows smoke
check on `windows-latest` for branch pushes and pull requests, before release tags.

Build natively on each OS/CPU: PyInstaller does not cross-compile. GitHub uses the
available standard `macos-15` ARM and `macos-15-intel` runners for two Mac downloads;
`macos-13`/`macos-14` are retired. Windows needs WebView2 on the destination computer.

## Windows setup

1. Install ffmpeg and ensure it is on `PATH`.
2. Grant microphone access to CallScribe and the calling application in
   **Settings → Privacy & security → Microphone**.
3. Install the optional audio dependencies shown above. CallScribe uses the
   default **communications** capture endpoint for **You**, following device
   changes. For **Them**, it prefers WASAPI **process-tree loopback** on Windows
   versions supporting that activation API (build 20348+), falling back to the
   default render endpoint on older/unsupported versions. Endpoint changes,
   including a Bluetooth headset becoming default, reopen capture. The setup
   tone checks render-endpoint loopback; real app capture still needs a call test.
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
- **Recording rules:** Home and Settings offer independent selections for
  WhatsApp Desktop, Google Meet (Chrome, Edge, Safari, Arc, Firefox), Zoom,
  Microsoft Teams, FaceTime, Slack, Telegram and Discord. **Other app** is
  manual-only. Automatic recording checks these selections before opening any
  capture device. Browser microphone activity is treated as Meet; it cannot
  reliably distinguish Meet from another browser call. On recent macOS,
  CoreAudio attributes microphone activity to the calling process; older macOS
  falls back to running apps plus activity on any input device.
- **Contact rules:** choose Record everyone, Everyone except a blocklist,
  Only an allowlist, or Ask me each time. Unknown callers have a separate toggle;
  allowing them still follows the selected mode (an allowlist skips an unmatched
  unknown caller). Names match exactly after Unicode, case and whitespace
  normalization. Numbers use `phonenumbers` (Apache-2.0) and E.164, with default
  country code +91. Ask mode shows a Record/Skip prompt in the window and sends
  a notification; it defaults to Skip after 10 seconds. Both the timeout and
  default are configurable. Skipped calls never open the microphone. Manual
  recording remains available regardless of automatic rules.
- **Caller identity:** macOS reads calling-app window titles via Quartz, only
  when contact rules need identity. In Settings, turning on a contact mode or
  disabling unknown callers reveals an explanation and **Allow caller window
  titles** button. Only that action requests Screen Recording permission. No
  screenshots are captured. Windows reads visible window titles using ctypes
  and EnumWindows. Missing permission or unreadable titles use **Unknown caller**
  and the configured mode. Window titles are best effort; generic browser titles
  are treated as unknown. An ended or changed call invalidates its consent prompt.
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
  `{"v":1,"host":"LAN_IP","port":8765,"token":"...","sha256":"AB:CD:..."}`.
  Scan it with the Android app, or enter the HTTPS address, token and certificate
  SHA-256 fingerprint manually. Regenerating the token immediately revokes old
  phone credentials; scan the new QR to reconnect.
- **First-use models:** Whisper downloads lazily from Hugging Face, with file/byte
  progress above the workspace; no model is downloaded just by opening the app.
  Settings detects Ollama, explains installation/startup, and offers **Pull model**
  for the saved model, with streamed progress and retryable errors. Downloads are
  explicit and do not start recording.

### Optional cloud summaries and transcription

Choose **Cloud API (OpenAI-compatible)** in Settings or the wizard to send
transcripts to a server you choose. The base URL starts empty; for example
`https://api.openai.com/v1`, plus the model name your provider gives you.
Enter the API key in the password field and choose **Test connection**, or save
Settings. Keys go only to **macOS Keychain / Windows Credential Manager** via
`keyring`; no config, environment-variable or file fallback is used. **Remove key**
disables future requests immediately, including from existing provider objects.
URLs require HTTPS (loopback HTTP is allowed for local gateways/tests), contain
no credentials/query, and redirects are rejected to protect credentials/audio.

The connection test lists models or requests a tiny completion and probes
`/audio/transcriptions` using one second of generated silence. It never reads
a recording for this check. Supported cloud transcription is a separate opt-in
in Settings; specify its model (default `whisper-1`). Actual audio then goes to
that server. Local Whisper remains the default, using `small` int8 below 16 GB RAM.
Cloud summaries use the same Hindi/Hinglish-friendly six-section prompt and
chunk/merge path as Ollama, with bounded timeouts and retry/backoff. The full
transcript stays saved when a summary fails. Existing notes' **Re-summarise**
button uses the selected provider without transcribing or changing retained audio.

The interface uses the approved charcoal/teal desktop style, with a white primary
button in dark mode and an automatic light variant when the OS uses light mode.
The header shows Ready, Recording with the app and timer, or Processing. Setup's
five-item checklist counts successful checks, persists them across restarts, and
invalidates them when the tested device/model/provider changes. Visiting or
skipping a step never marks a permission or model as working.

Settings groups Recording, Apps, Contacts & rules, Transcription, Summary, Phone
pairing, Privacy and About/diagnostics. Both English and Hindi cover the wizard,
settings, recording controls and note-view controls; saved conversation text is
kept in its original language. Modal controls support Tab/Shift+Tab and Escape.

Selecting **Claude** in Settings
uses the existing optional `claude` extra and `ANTHROPIC_API_KEY`; this sends
transcript text to Anthropic. Ollama remains the default local provider.

Notes and channel WAVs default to `~/CallNotes` on macOS/Linux and the Windows
Documents known folder's `CallNotes` directory (including redirected Documents).
An existing home-folder `CallNotes` configuration or Markdown notes are reused.
The inbox watcher also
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

The phone API listens on **HTTPS** at `0.0.0.0:8765` by default (set
`host = "127.0.0.1"` for desktop-only use). A persistent self-signed certificate
and 0600 private key are generated on first launch in `~/CallNotes/tls/`, beside
the config file. The Android companion verifies the certificate's SHA-256 pin
from the pairing QR. Keep this directory to preserve pairing; if you replace
the identity, pair the phone again. A random 32-byte token is generated and
saved even when upgrading a config with a blank token. Tokens always protect
uploads, note retrieval and rules sync, using constant-time comparison.

To check from this computer with curl, trust the generated certificate and use
the saved token in an environment variable:

```bash
curl --cacert ~/CallNotes/tls/certificate.pem https://127.0.0.1:8765/health
curl --cacert ~/CallNotes/tls/certificate.pem -H "X-CallScribe-Token: $CALLSCRIBE_TOKEN" -F file=@call.m4a https://127.0.0.1:8765/upload
curl --cacert ~/CallNotes/tls/certificate.pem -H "X-CallScribe-Token: $CALLSCRIBE_TOKEN" https://127.0.0.1:8765/notes/ID
```

`POST /upload` returns `{"id":"..."}` immediately. While processing,
`GET /notes/ID` returns 202; when ready it returns the Markdown with 200, and
unknown IDs return 404. `GET /notes/ID` also finds saved notes after restart.
Requests without the token receive 401 before their body is read. Multipart
uploads stream to owner-only files in 64 KiB chunks, default to a 200 MB audio
limit (plus at most 64 KiB multipart overhead), and allow 10 attempts per minute
per IP. Settings expose both limits (`upload_max_mb`, `upload_rate_per_minute`).
Oversize requests return 413 and rate-limited requests 429. `ffprobe`, included
with ffmpeg, validates actual audio content before anything is queued. Network
protocols and playlist formats are disabled during probing and conversion.

The window uses a **separate HTTP listener bound only to 127.0.0.1**, with an
available port by default (`[server] ui_port` can fix it). A new random UI secret
is passed only to the pywebview window through its URL fragment, removed from
the visible URL, and sent as `X-CallScribe-UI` on every `/api/*` request, including
audio and QR loads. Loopback, Host and Origin checks also remain enforced. The
HTTPS listener refuses all desktop pages and APIs, even from loopback with a
valid UI secret. Opening the printed HTTP URL in an unrelated browser does not
grant desktop control. Desktop endpoints include:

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
| GET | `/api/diagnostics/copy` | Allowlisted diagnostic text without personal data or custom device labels |
| GET, POST | `/api/setup` | Read/resume setup; explicit navigation, language/model choices and temporary test actions |
| GET | `/api/pairing`, `/api/pairing/qr` | Pairing details and locally generated SVG QR |
| GET, PUT, PATCH | `/api/rules` | App choices, contact rules and consent defaults |
| POST | `/api/consent` | Apply Record/Skip to a current consent prompt |
| POST | `/api/settings/token/regenerate` | Revoke the old phone token and save a new one |
| POST | `/api/permissions/screen-recording` | Request caller-title access after the user's explicit action |
| POST | `/api/models/ollama/pull` | Download the saved Ollama model in the background; UI launch secret required |

Optional phone rules sync uses `GET /sync/rules` and `PUT /sync/rules` on the
HTTPS listener, authenticated with the same phone token. Both return
`{"rules":{...}}`; PUT accepts that wrapper or the rules object directly. Apps
use the IDs `whatsapp`, `meet`, `zoom`, `teams`, `facetime`, `slack`, `telegram`,
`discord`, `other`. The rules object contains `apps`, `mode` (`everyone`,
`blocklist`, `allowlist`, `ask`), `record_unknown`, `entries` (name/number objects),
`default_country_code`, `ask_seconds`, and `ask_default` (`record` or `skip`).
Phone and desktop app catalogs differ, so the phone may map only supported IDs;
the desktop endpoint is available but does not silently change phone settings.

## Storage and privacy

On POSIX systems, the notes directory and its subdirectories use 0700; config,
notes, transcripts, audio, TLS files and logs use 0600. Startup repairs existing
managed files and does not follow symlinks. Windows `stat()` mode bits and
`chmod()` do not enforce NTFS access permissions, so security tests check those
exact modes only on POSIX while retaining their other checks on Windows.

On Windows, CallScribe relies on the NTFS permissions inherited from your private
user profile. It does not automatically replace ACLs with `icacls`, since custom
folders may have explicit administrator, backup or organization permissions.
Keep the notes folder in your private profile; for a shared or custom folder,
use **Properties → Security** to restrict access to your account before use.
Encryption at rest is not implemented; use FileVault/BitLocker for disk encryption.

Audio retention is **off by default** (`[privacy] audio_retention_days = 0`).
Set a positive number in Settings to permanently remove expired audio from
managed storage, including working files and Trash, at startup and hourly while
running. Active captures and processing inputs are protected. Markdown notes,
full transcripts and JSON metadata remain. External watched folders are never
cleaned by retention.

## Test

```bash
./.venv/bin/python -m pytest
./.venv/bin/callscribe app --headless --check
```

On macOS, the fixed native UI check also runs inside the packaged executable:

```bash
/path/to/CallScribe.app/Contents/MacOS/CallScribe app --check --qa-output /absolute/path/to/desktop/qa/packaged-ui
```

Use a fresh empty HOME when running release QA. `--qa-output` requires a windowed
`app --check` without `--config`: it always creates temporary notes, binds only
loopback on available ports, and rejects configuration for an existing instance.
It walks every wizard page in English/Hindi, exercises settings save/reload,
renders a synthetic note/WAV, persists action checkboxes, seeks the player,
checks native theme changes and modal keyboard navigation, then exits. A final
short microphone capture and simulated device change use that process's own
macOS permission identity; `microphone-qa.json` records this hardware result
separately, including a bounded timeout if access is unavailable. It uses
WebKit snapshots of its own window; it does not capture the desktop. Screenshots
and runtime evidence under `qa/` are ignored; `qa/QA-REPORT.md` records results.

The test suite uses fake transcription and summary clients. It does not need
Ollama, Whisper model files, ffmpeg, or audio hardware. Tests use temporary
notes and loopback HTTP only, with model/setup checks mocked. Install the `ui`
extra to include the QR test; otherwise that test is skipped. Native window
lifecycle is tested with a fake pywebview, while `--headless --check` starts
the real app server and exits without importing pywebview, watching folders or
starting auto-detection. Server binding avoids reverse DNS, and the subprocess
test blocks GUI/audio/model imports, outbound connections and DNS lookups. It
allows 60 seconds in CI (20 locally) for cold imports and TLS key generation and
does not require a display, Ollama or model downloads.
With no `--config`, checks use isolated temporary data and
available ports. An explicit config uses its own directory and ports; for example:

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

Security tests cover token/launch-secret requirements, HTTPS isolation and pin
persistence, upload limits and streaming, contact rules and stale consent,
permission repair, retention, path traversal and the real JavaScript transcript
renderer with script-shaped text. The renderer check uses Node when available.
Run the dependency audit with `./.venv/bin/python -m pip_audit`.
