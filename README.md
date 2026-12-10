# CallScribe

Free, private call recorder and AI summaries for Mac, Windows and Android. Transcription runs locally with Whisper (faster-whisper) and summaries run locally with Ollama, so nothing leaves your devices by default.

- [Desktop app (macOS, Windows)](desktop/README.md): records your mic and system audio, transcribes, summarises, and receives recordings from the phone.
- [Android app](android/README.md): records WhatsApp and phone calls, sends them to the desktop for transcription and summary.

## Download

Get ready-to-run files from [the latest GitHub Release](https://github.com/akash-electron/CallScribe/releases/latest).
Downloads appear after a maintainer configures Android signing and publishes a `v*` tag.
Desktop downloads include Python, the web interface, FFmpeg and ffprobe; you do not need Python installed.
Whisper models download on the first transcription, with progress in the window.
Summaries need the free [Ollama app](https://ollama.com/download): install and start it,
then use **Settings → Pull model** to download the saved summary model.

| Device | Download | Install |
| --- | --- | --- |
| Apple Silicon Mac | `CallScribe-macOS-arm64.dmg` (or `.zip`) | Open the DMG and drag CallScribe to Applications; with ZIP, extract the app first. |
| Intel Mac | `CallScribe-macOS-x86_64.dmg` (or `.zip`) | Same steps; choose the Intel download. |
| Windows x64 | `CallScribe-Windows.zip` | Extract the entire folder, then open `CallScribe/CallScribe.exe`. Keep the adjacent `_internal` folder. |
| Android 8+ | `CallScribe-Android.apk` | Download on your phone, allow **Install unknown apps** for your browser/file manager, then open the APK. |

**macOS first launch:** builds are ad-hoc signed using free Apple tools and are not notarized.
Right-click **CallScribe → Open**, then confirm **Open**. If macOS still blocks it,
use **System Settings → Privacy & Security → Open Anyway** after attempting launch.
For an app you downloaded from this repository and verified, you can also remove quarantine:

```bash
xattr -dr com.apple.quarantine /Applications/CallScribe.app
```

Grant Microphone permission when recording. Optional caller-name matching asks for Screen Recording
permission only through its Settings button. For both sides of Mac calls, follow the
[BlackHole setup](desktop/README.md#macos-setup); without loopback capture the app records mic only.

**Windows first launch:** unsigned builds may show SmartScreen. Verify the download,
then choose **More info → Run anyway**. Current Windows includes Edge WebView2;
install the [WebView2 Runtime](https://developer.microsoft.com/microsoft-edge/webview2/) if the window reports it missing.
Enable microphone access in Windows Settings.

**Android updates:** install over the existing app to keep its encrypted notes/settings.
Updates require the same signing key. An unsigned local build is for build validation and
cannot be installed until it is signed. Enable accessibility/capture permissions explicitly;
recording support varies by phone. Pair with the desktop over the same Wi-Fi using its QR code.

Each release includes `SHA256SUMS.txt`. On macOS run `shasum -a 256 -c SHA256SUMS.txt`
after downloading the assets to one folder; on Linux use `sha256sum -c SHA256SUMS.txt`.
On Windows use `Get-FileHash .\CallScribe-Windows.zip -Algorithm SHA256` and compare its value.

> **Legal notice:** call-recording laws differ by country and state. Many places require you to tell the other person, or get their consent, before you record. Follow your local laws. CallScribe shows a "Remember to tell the other person" reminder on every recording.

Record only with the required consent. Audio/transcripts stay on your devices by default;
choosing the optional Claude provider sends transcript text to Anthropic.

## Build locally

See [desktop packaging](desktop/README.md#distributable-builds) and
[Android signing](android/README.md#release-builds-and-signing). All build tools are free.
CI tests pushes/PRs and checks workflow syntax. The release workflow tests all platforms,
builds both Mac architectures and Windows, requires a real Android signing key, and uploads
all six downloads plus checksums only after every build succeeds. Its actions are pinned to
commit SHAs. It uses standard `macos-15` (ARM) and `macos-15-intel` runners because the older
`macos-13`/`macos-14` labels are retired; the resulting names still identify the CPU architecture.

Status: work in progress, personal-use project (not on the Play Store).
