# Fix: second CI run (48490483161) still fails in 2 jobs

1. android "Install Android SDK" (ci.yml and release.yml): sdkmanager rejects the package id 'platforms;android-37' (it stops at "Computing updates..." and exits 1). The installed local platform folder is `platforms/android-37.0`, so the correct sdkmanager id is 'platforms;android-37.0'. Use that (or derive it from `sdkmanager --list`), in both workflows.
2. windows-latest "Isolated app startup" step: after the headless check, `tempfile.TemporaryDirectory(prefix="callscribe-check-")` cleanup fails with WinError 32 because `callscribe.log` in that directory is still open (the logging file handler is never closed). Close and remove CallScribe's log handlers (logging.shutdown or explicit handler.close) when the headless check / app shuts down, so Windows can delete the file. Add a test that the handlers are closed after shutdown.

Do not commit, push or tag. Done when local pytest passes and actionlint passes.
