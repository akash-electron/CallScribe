# Feature: downloadable builds (GitHub Releases), free tools only

Goal: users download ready-to-run files from the GitHub Releases page of akash-electron/CallScribe-releases. No paid services.

1. Desktop packaging with PyInstaller (GPL with bootloader exception, free):
   - `desktop/packaging/callscribe.spec` (or briefcase if simpler) building a self-contained app that runs `callscribe app` without Python installed. Include the web/ assets. Do NOT bundle Whisper models (downloaded on first run, show progress in the window).
   - macOS: `CallScribe.app` with Info.plist (bundle id com.callscribe.desktop, NSMicrophoneUsageDescription, NSScreenCaptureUsageDescription for caller names), zipped as `CallScribe-macOS-arm64.zip` and a `.dmg` made with `hdiutil` (free). Ad-hoc sign (`codesign -s -`). No notarization (needs a paid Apple account): README must explain right-click > Open the first time, or `xattr -dr com.apple.quarantine`.
   - Windows: `CallScribe-Windows.zip` (onedir) plus optional Inno Setup installer `CallScribe-Setup.exe` (free). Unsigned: README explains SmartScreen "More info > Run anyway".
2. Android release APK: a release build type signed with a keystore that is NEVER committed. Signing config reads keystore path and passwords from environment variables / GitHub Actions secrets (CALLSCRIBE_KEYSTORE_BASE64, CALLSCRIBE_KEYSTORE_PASSWORD, CALLSCRIBE_KEY_ALIAS, CALLSCRIBE_KEY_PASSWORD). Output `CallScribe-Android.apk`. Add a script `android/scripts/make_keystore.sh` that creates one locally outside the repo and prints how to add it as secrets. Same keystore must be used forever (updates need it).
3. GitHub Actions workflow `.github/workflows/release.yml`, triggered by pushing a tag `v*`: jobs on macos-14 (arm64), windows-latest and ubuntu-latest (Android) build, run tests, and attach all files plus SHA256SUMS.txt to a GitHub Release. Also `.github/workflows/ci.yml` running tests on push/PR. Pin action versions.
4. Root README: a "Download" section linking the latest release, per-OS install steps, and the consent/legal notice.

Do not create tags or releases yourself. Done when workflows are valid YAML, the local PyInstaller macOS build succeeds and the app window opens (`--check` style smoke test), and existing tests still pass.

## Additions
- Android release: minifyEnabled + shrinkResources with correct ProGuard/R8 keep rules for Shizuku (rikka.shizuku.**, the AIDL UserService), WorkManager, Compose, libphonenumber, security-crypto. Local keystore location: ~/CallScribe-keys/ (outside the repo); signing also reads from `keystore.properties` outside git or env vars.
- macOS: build arm64 on macos-14 and x86_64 on macos-13 (two dmgs), or universal2 if PyInstaller supports it cleanly.
- Settings: Ollama detection with an install guide and a "pull model" button; Whisper model download progress on first run.
