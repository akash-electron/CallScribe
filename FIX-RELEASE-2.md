# Fix: Windows packaging smoke test hangs (release run 48502223727)

Tests now pass on Windows, but the packaged exe smoke check fails:
`desktop/packaging/smoke.py:30` runs `dist\pyinstaller\Windows\CallScribe\CallScribe.exe --bundle-check` and it times out after 90 s (subprocess.TimeoutExpired). The macOS bundle check passes.

Likely causes to check: the Windows exe is built windowed (console=False) so it may wait on a GUI, the tray, a WebView2 window, a message box, the single-instance lock, or network/model/Ollama probes during --bundle-check; or stdout/stderr pipes block because a windowed exe has no console. Make `--bundle-check` a pure, fast, non-GUI path on every OS: import the bundled modules, verify web assets and data files, print a short OK line, exit 0, never open windows, tray, servers, network, model downloads or single-instance locks. In smoke.py, capture output to temp files rather than pipes, and on timeout print what the process wrote. Keep a 90 s limit.

Also add a CI job step that runs the same bundle smoke on windows-latest in ci.yml (build with PyInstaller + run --bundle-check) so this is caught before tagging; it may be its own job.

Do not commit, push or tag. Done when local pytest passes, actionlint passes, and the macOS bundle check still passes.
