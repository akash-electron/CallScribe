# Add a Windows Setup .exe installer to releases

Today Windows ships only `CallScribe-Windows.zip` (PyInstaller onedir). Users expect a single `.exe` to download.

Do:
1. Add an Inno Setup script (free, `desktop/packaging/windows/CallScribe.iss`) that installs the onedir bundle per-user (no admin: PrivilegesRequired=lowest, install to {localappdata}\Programs\CallScribe), Start Menu shortcut, optional desktop shortcut, uninstaller, app version from the git tag (pass /DAppVersion=...), English UI, and "Launch CallScribe" at the end. Output name: `CallScribe-Windows-Setup.exe`.
2. In `desktop/packaging/build.py` (Windows target) and the release.yml Windows job: after PyInstaller + bundle smoke, install Inno Setup on the runner (choco install innosetup -y, or use preinstalled ISCC if present; pin a version), compile the installer, then smoke-test it: silent install (/VERYSILENT /SUPPRESSMSGBOXES /CURRENTUSER /DIR=<temp>), run the installed CallScribe.exe --bundle-check, then silent uninstall. Keep the zip too.
3. Upload `CallScribe-Windows-Setup.exe` as a release asset and include it in SHA256SUMS (release.yml publish list at ~line 126).
4. Add the same installer build + smoke to the ci.yml Windows packaging job so it is caught before tagging.
5. README install section (English + Hindi): Windows → download `CallScribe-Windows-Setup.exe`, SmartScreen "More info → Run anyway" (unsigned), zip as portable alternative.

Do not commit, push or tag. Done when local pytest passes and actionlint passes.
