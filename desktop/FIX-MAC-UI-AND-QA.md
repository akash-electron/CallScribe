# Mac app: professional UI in the approved style + full QA pass (owner request)

Owner approved a dark, branded look for the phone app (android/ux-review/mockup.png + mockup.html: background #0B0B0C, surfaces #151517 with 1 px #232326 borders, text #F4F4F5, secondary #9A9AA2, one teal accent #2DD4BF, success #34D399, warning #FBBF24, round white "E" logo, compact grouped rows, pill buttons, small-caps section labels). Bring the desktop app's window UI (desktop/callscribe/web: index.html, styles.css, app.js, setup.js, i18n.js) to the same design language, desktop-sized:
- Header with the logo + CallScribe, status pill (Ready / Recording · WhatsApp 02:14 / Processing).
- Setup wizard as a checklist with live status per step (Microphone, System audio [audio tap permission or BlackHole], Speech model, Summary provider, Test call), "N of M done", white primary button.
- Main: big status card with live You/Them level meters and Stop, then a notes list (app icon, title/contact, time, duration, status chip) and a note view (summary cards, action items with checkboxes, transcript with You/Them bubbles + timestamps, audio player, "Reprocess summary").
- Settings grouped: Recording, Apps, Contacts & rules, Transcription, Summary (Ollama / Cloud API with keychain key + Test connection), Phone pairing, Privacy, About/diagnostics.
- Light theme follows the system, dark default; English + Hindi strings; keyboard accessible; AA contrast.

Then a FULL QA pass on this Mac, reporting PASS/FAIL per item with evidence (screenshots under desktop/qa/, not committed):
1. pytest all green; ruff/pyflakes clean if configured.
2. Build the packaged .app and DMG (desktop/packaging/build.py), mount the DMG, run bundle check and headless check with a fresh empty HOME.
3. Launch the packaged app with a fresh empty HOME in a real window (use a non-8765 port; never touch the owner's running instance on 8765), walk the whole wizard (screenshots of every step in English and Hindi), settings save/reload, note list/detail rendering with a fixture note.
4. Audio: the Swift audiotap helper --check; a 10 s test recording using a generated tone played to the default output while recording (verify Them track level above -40 dBFS if the tap permission is available, otherwise report the permission prompt), mic track opens and recovers after a simulated device change.
5. Transcription on a short fixture WAV (small model, VAD on, language auto and hi), silence fixture produces no text.
6. Summary: Ollama provider against a mock server and the OpenAI-compatible provider against a local mock server (success, 401, timeout); key stored only in keychain (use a throwaway key and delete it afterwards), never in config/logs/diagnostics.
7. Phone upload endpoint: TLS + token pairing against a mock client, rejected without token.
8. Write desktop/qa/QA-REPORT.md with the table and any bugs found; fix the bugs you find and re-run.

Constraints: only desktop/ (and desktop/qa/ for artefacts). Another run edits android/: do not touch it. Do not touch the owner's running CallScribe app, ~/CallNotes, or port 8765. Do not commit or push.
