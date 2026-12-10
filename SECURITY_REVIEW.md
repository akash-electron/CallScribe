# CallScribe security review (2026-12-10)

Reviewed by reading the code of `desktop/` and `android/`. Severity: High / Medium / Low.

**Status (v0.1.0):** all High and Medium items below were fixed and re-checked (desktop: HTTPS-only LAN listener, mandatory random token with constant-time compare, per-launch UI secret, 0700/0600 storage, streamed and content-checked uploads, retention; Android: backups off, cleartext off with pinned desktop certificate, encrypted storage, accessibility limited to call apps, no sensitive logging). The tables describe the state before the fixes.

## Desktop

| # | Sev | Where | Issue | Fix |
|---|-----|-------|-------|-----|
| D1 | High | `callscribe/config.py:37,39`, `server.py:248-250` | Server binds `0.0.0.0:8765` and `upload_token` defaults to empty, so `_authorized()` returns True for everyone. Anyone on the same Wi-Fi (office, cafe, hotel) can POST audio to `/upload`, fill the disk and trigger Whisper/Ollama work. | On first run generate a random 32-byte token (`secrets.token_urlsafe`), save it in config, and **always** require it on `/upload` and `/notes/{id}`. Never allow an empty token. |
| D2 | Medium | `server.py:250` | Token compared with `==` (timing side channel). | `hmac.compare_digest`. |
| D3 | High | whole phone-to-desktop link | Plain HTTP on the LAN: call audio, transcripts and the token travel unencrypted and can be sniffed on shared Wi-Fi. Android also has `usesCleartextTraffic="true"`. | Serve HTTPS with a self-signed cert generated on first run (key in `~/CallNotes/tls/`, 0600). Put the cert's SHA-256 fingerprint in the pairing QR; Android pins it. Keep plain HTTP only on 127.0.0.1 for the window UI. |
| D4 | Medium | `server.py:505-510` | Upload limit is 512 MB and the body is read fully into RAM. No rate limit. | Stream to disk, cap at 200 MB (configurable), per-IP rate limit (e.g. 10 uploads/min), reject wrong token before reading the body. |
| D5 | Medium | `server.py:520-522` | File type checked only by extension. | Probe with ffprobe (or magic bytes) before queueing; reject non-audio. |
| D6 | Medium | `/api/*` (local UI API) | Protected by loopback + Host + Origin checks (good, blocks DNS rebinding and cross-site reads), but there is no secret. Any local process can call `/api/settings` (change the token, notes folder, provider) or delete calls. | Generate a per-launch UI secret, pass it to the pywebview window only, require it as a header on every `/api/*` call. |
| D7 | Medium | `~/CallNotes` | Notes, transcripts and audio are written with default permissions (0755/0644): other users on the Mac can read them. | Create `~/CallNotes` 0700 and files 0600; fix existing ones on start. Optional encryption at rest. |
| D8 | Medium | retention | Audio is kept forever. | Retention setting: delete audio after N days (default off), keep notes. |
| D9 | Low | `/health` | Reveals the service on the LAN. | Fine to keep; return no version info. |
| D10 | OK | `web/app.js:51-110`, `server.py:238` | Rendered text is HTML-escaped (`escapeHTML`, `inlineMarkdown`) and a strict CSP is set. No `eval`. | Keep; add a test with a `<script>` transcript line. |
| D11 | OK | `notes.py:119-133` | Note IDs and audio names are checked against path traversal. | Keep; add tests. |
| D12 | Low | summary provider | `claude` provider sends the transcript to a cloud API. | Default stays Ollama; show a clear "sends transcript to Anthropic" warning when chosen. |
| D13 | Medium | auto-detect | Errors swallowed silently (`detection.py` run loop); recording aborts entirely without BlackHole (`audio.py` start). Not a security issue but a consent/trust issue. | Being fixed in FIX-NO-BLACKHOLE.md. |

## Android

| # | Sev | Where | Issue | Fix |
|---|-----|-------|-------|-----|
| A1 | High | `AndroidManifest.xml:18` | `allowBackup="true"`: recordings and settings (incl. token) can be pulled by adb backup / cloud backup. | `allowBackup="false"`, plus `dataExtractionRules`/`fullBackupContent` excluding everything. |
| A2 | High | `AndroidManifest.xml:20`, `core/ApiUrlBuilder.kt:6` | Cleartext HTTP allowed and default URL scheme is `http://`. | Disable cleartext; use HTTPS with the pinned desktop cert fingerprint from the QR (network security config or OkHttp CertificatePinner / custom TrustManager for the self-signed cert). |
| A3 | Medium | `RecordingStore.kt:11`, `RecordingService.kt:269` | Recordings stored unencrypted in `filesDir` (private, but readable on rooted/forensic access); test recordings in `cacheDir` may linger. | Encrypt recordings and notes with Jetpack Security (EncryptedFile, Keystore). Delete test files after playback. Store token in EncryptedSharedPreferences. |
| A4 | Medium | `res/xml/accessibility_service_config.xml` | No `packageNames` filter: the accessibility service receives window events from every app (privacy). | Restrict to the selected call apps (WhatsApp, WhatsApp Business, Telegram, Meet, Signal, dialer) and update it when the selection changes. |
| A5 | Low | `AndroidManifest.xml:60-63` | `PhoneStateReceiver` exported; fine for the system broadcast but any app can spoof an intent. | Keep exported (needed) but verify the action and only act on real `PHONE_STATE` with state extras; ignore otherwise. |
| A6 | OK | `ShizukuProvider` exported with `INTERACT_ACROSS_USERS_FULL` | Required by Shizuku, protected by a signature permission. | Keep. |
| A7 | Low | logging | Make sure no phone numbers, names or transcripts are logged. | Strip in release; add a lint/grep test. |
| A8 | Medium | consent | Consent notification is on; keep it mandatory by default. | Keep; add per-call "tell the other person" reminder. |

## Dependencies
- Run `pip-audit` on the desktop venv and a Gradle dependency check on Android; update anything vulnerable.
