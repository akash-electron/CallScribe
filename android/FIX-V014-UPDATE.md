# v0.1.4 (Android run 2 of 2): auto-update

Desktop already has this (desktop/callscribe/updates.py). Mirror its safety rules on Android.

## Rules
- Check the GitHub latest release API for akash-electron/CallScribe-releases, at most once a day and on manual "Check for updates". Use WorkManager, network required, any network type.
- Compare versions: tags look like v0.1.4, and test builds have versionName "test-N"; never offer an update to a test build automatically, only through the manual check. Unit-test the comparison.
- Download CallScribe-Android.apk and SHA256SUMS.txt from that SAME release.
  - HTTPS only, from github.com / objects.githubusercontent.com redirects; size cap 200 MB.
  - Verify the SHA-256.
  - Verify with PackageManager.getPackageArchiveInfo(GET_SIGNING_CERTIFICATES) that the APK signer equals the installed app's signer, and the package name matches. Reject otherwise.
- Never interrupt recording: defer while RecordingService is active or a call is ongoing.
- Install via PackageInstaller session (REQUEST_INSTALL_PACKAGES). The user confirms in the system dialog. Show a notification "Update ready · tap to install"; no silent install.
- Settings: an "Auto-check for updates" switch, default ON, and "Check now" showing the current and latest version and the release notes' first lines.
- Strings en/hi. Unit tests for version compare, checksum parse, signer mismatch rejection, and deferral during recording.
- Run testDebugUnitTest, lint, assembleRelease (JAVA_HOME=/Applications/Android Studio.app/Contents/jbr/Contents/Home). Screenshot the Settings update section on emulator-5554 to android/ux-review/v014-update.png.

Constraints: there is a turn limit, so stay focused. android/ only. No physical phone. Do not commit or push.
