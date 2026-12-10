# Bug: a real WhatsApp Desktop call on macOS was not recorded at all

What happened: user made a WhatsApp Desktop call on the Mac with the window app running and auto-detect on. Nothing was saved in ~/CallNotes and nothing was shown.

Root cause (found by reading the code):
1. CallRecorder.start() opens the "Them" device "BlackHole 2ch". BlackHole is not installed, so that open raises, and start() aborts the WHOLE recording, including the mic.
2. AutoDetector.run() catches every exception and silently retries, so the user never sees an error.

Fix:
- If the system-audio device (BlackHole on macOS, loopback on Windows) is missing or fails to open, still record the "You" mic channel, mark the recording "mic only: other side not captured (BlackHole missing)", show a desktop notification and the same warning in the window's status bar, and continue the normal transcribe/summary pipeline with only the You channel.
- Never swallow errors silently: log every exception from auto-detect start/stop to ~/CallNotes/callscribe.log (rotate, keep small) and surface it in the window status and as a notification (rate-limited, not every 3 s).
- Add a "last event" line to the Home status (e.g. "WhatsApp call detected 14:02, recording mic only").
- Make the macOS mic-in-use check robust: also check every input device, not just the default input, for kAudioDevicePropertyDeviceIsRunningSomewhere, because WhatsApp may use a different input.
- pytest: recorder falls back to mic-only when the system device raises; detector logs and reports start errors.

Note: a user instance of `callscribe app` may be running and holding port 8765. Use a different port via a temp config for your own checks; do not kill the user's app.

Done when pytest passes.

## Also finish (left over from FIX-WINDOW-UI.md, the previous run was cut off by API timeouts)
Do the "double-click Mac app" section of FIX-WINDOW-UI.md: scripts/make_mac_app.sh creating dist/CallScribe.app, run it, document it. Check `git`-less: look at what already exists before changing anything.
