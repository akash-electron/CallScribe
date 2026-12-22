# v0.1.4: desktop auto-update (Mac + Windows)

Add an update checker to the desktop app.
- Once a day, plus 10 s after launch: GET https://api.github.com/repos/akash-electron/CallScribe-releases/releases/latest over HTTPS.
  - Use a timeout, no auth, and the User-Agent "CallScribe-Updater".
  - Compare its tag (vX.Y.Z) with callscribe.__version__ using proper semver comparison; ignore drafts and prereleases.
- If newer, show it in the window (a banner in the dark style, "Update available · v0.1.5 · What's new · Update") and in the tray menu.
- On "Update":
  - Download the right asset for the platform: CallScribe-macOS-arm64.dmg, or CallScribe-macOS-x86_64.dmg by platform.machine(), or CallScribe-Windows-Setup.exe.
  - Download to a temp dir with progress. Verify the SHA-256 against SHA256SUMS.txt from the same release, and refuse on mismatch.
  - Windows: launch the Setup.exe (/SILENT is not needed; let the user see the installer), then quit the app.
  - Mac: open the mounted dmg in Finder and tell the user to drag CallScribe to Applications after the app quits. Never replace files silently. (Changed 23 Dec 2026, owner request: after the user presses Update, the app replaces itself and reopens; the DMG steps remain only as the fallback.)
- Never offer or start an update while recording or processing; defer it until idle.
- Settings → About: "Check for updates automatically" (default on), "Check now", and the last-checked time.
- Offline or a rate limit must fail silently, with a log line only.
- Tests (pytest):
  - version compare;
  - asset selection per platform/arch;
  - SHA mismatch is refused;
  - deferral while recording;
  - mocked HTTP (no real network in tests).
- Update the README: "Auto-update works from v0.1.4 onward; older versions must install v0.1.4 manually once."

Constraints:
- Only desktop/ and README.md. Another run edits android/: do not touch it.
- Do not touch the owner's running app, ~/CallNotes or port 8765.
- Stay focused, because there is a turn limit.
- Run the full pytest suite.
- Do not commit or push.
