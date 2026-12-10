# Feature + security: which apps and which contacts to record, and security fixes

Keep everything that already works (window UI, tray, mic-only fallback from FIX-NO-BLACKHOLE.md).

## Part 1: which apps to record (multi-select)
Settings and Home: checkboxes for WhatsApp Desktop, Google Meet (browser: Chrome, Edge, Safari, Arc, Firefox), Zoom, Microsoft Teams, FaceTime, Slack, Telegram, Discord, plus "Other app (manual record only)". Auto-detect only fires for ticked apps. Detection maps process names per OS (macOS and Windows registry names). Unit tests for the mapping.

## Part 2: which contacts to record
- Modes: Record everyone; Everyone except a blocklist; Only an allowlist; Ask me each time (notification / window prompt with Record / Skip; default after N s, default 10, configurable). Separate toggle for unknown callers.
- Rules: name or phone number entries; normalise numbers to E.164 with default +91 (`phonenumbers` package, Apache-2.0).
- Caller name: macOS read the WhatsApp/Zoom/Teams/FaceTime call window title via CGWindowListCopyWindowInfo (pyobjc-framework-Quartz); this needs Screen Recording permission, so explain and ask only when the user turns on contact rules. Windows: window title via win32gui / ctypes EnumWindows. If no name can be read, use the mode default and label "Unknown caller".
- A skipped call must never open the microphone.
- Optional rules sync with the phone: GET/PUT /api/rules for the window and an authenticated `/sync/rules` endpoint for the paired phone (same token, HTTPS).
- Tests: rule matching per mode, number normalisation, unknown caller, skip never records.

## Part 3: security fixes (from ../SECURITY_REVIEW.md, Desktop section: do all High and Medium)
- D1: generate a random token on first run (secrets.token_urlsafe(32)), store it, always require it on /upload, /notes/{id} and /sync/*. Empty token is never allowed. Show it and a "regenerate" button in Settings.
- D2: hmac.compare_digest.
- D3: HTTPS for the LAN listener with a self-signed cert generated on first run (`cryptography` package; key 0600 in ~/CallNotes/tls/). Pairing QR JSON: {"v":1,"host":"<LAN IP>","port":8765,"token":"...","sha256":"AB:CD:..."} (the Android app pins it). The window UI keeps using plain HTTP only on a separate 127.0.0.1-only listener (or the same server bound to loopback), never exposed on the LAN.
- D4: stream uploads to disk, 200 MB cap (configurable), check token before reading the body, simple per-IP rate limit.
- D5: validate uploads by content (ffprobe) before queueing.
- D6: per-launch random UI secret passed to the pywebview window (e.g. via the URL fragment read by app.js then sent as a header) and required on every /api/* request.
- D7: ~/CallNotes 0700, files 0600, fix existing on start. Optional encryption at rest is out of scope for now; mention it in README.
- D8: retention setting: delete audio after N days (off by default), keep notes.
- D12: when provider = claude, show a clear warning that the transcript is sent to Anthropic.
- Run `pip-audit` (install it in the venv) and update vulnerable packages.
- Tests: token required and constant-time, no-token config gets a generated token, path traversal on note IDs, XSS (a transcript line "<script>alert(1)</script>" renders escaped), upload size limit, UI secret required on /api.

Note: the user's own `callscribe app` may be running on port 8765. For your checks use a temp config with another port; do not kill the user's app.

Done when pytest passes.
