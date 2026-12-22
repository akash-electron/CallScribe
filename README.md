<p align="center">
  <img src="assets/logo-256.png" width="128" height="128" alt="E l e c T r o N logo">
</p>

# CallScribe

Free, private call recorder and AI summaries for Mac, Windows and Android. Transcription runs locally with Whisper (faster-whisper) and summaries run locally with Ollama, so nothing leaves your devices by default.

- [Desktop app (macOS, Windows)](desktop/README.md): records your mic and system audio, transcribes, summarises, and receives recordings from the phone.
- [Android app](android/README.md): records phone audio and imports, and can send recordings to the desktop for transcription and summary. WhatsApp recording is an opt-in advanced mode.

## Download

Get ready-to-run files from [the latest GitHub Release](https://github.com/akash-electron/CallScribe-releases/releases/latest).
Downloads for v0.1.0–v0.1.3 are still in the [original repo's Releases](https://github.com/akash-electron/CallScribe/releases) until the owner copies them over.
Downloads appear after a maintainer configures Android signing and publishes a `v*` tag.
Desktop downloads include Python, the web interface, FFmpeg and ffprobe; you do not need Python installed.
Auto-update works from v0.1.4 onward; older versions must install v0.1.4 manually once.
Desktop checks for stable releases 10 seconds after launch and once a day (disable
this in **Settings → About → Check for updates automatically**, or use **Check now**).
When idle, the window and tray offer **Update** and the release notes. Downloads show
progress and are verified against the release's `SHA256SUMS.txt` before opening.
After you press **Update**, CallScribe quits, replaces itself and reopens on Mac and
Windows; notes and settings stay. If the Mac app cannot replace itself (for example
when it runs from the disk image), it opens the DMG so you can drag it to Applications.
The portable Windows ZIP opens the normal installer instead.
Updates wait until recording and processing finish. Offline/rate-limited checks stay quiet.
The first launch opens a setup wizard in **English or Hindi**, using your system
language by default. No Python, command line or developer account is needed.

| Device | Download | Install |
| --- | --- | --- |
| Apple Silicon Mac | `CallScribe-macOS-arm64.dmg` (or `.zip`) | Open the DMG and drag CallScribe to Applications; with ZIP, extract the app first. |
| Intel Mac | `CallScribe-macOS-x86_64.dmg` (or `.zip`) | Same steps; choose the Intel download. |
| Windows x64 | `CallScribe-Windows-Setup.exe` (recommended), or `CallScribe-Windows.zip` (portable) | Run the installer for a per-user install and Start Menu shortcut. For portable use, extract the entire ZIP and open `CallScribe/CallScribe.exe`; keep the adjacent `_internal` folder. |
| Android 8+ | `CallScribe-Android.apk` | Download on your phone, allow **Install unknown apps** for your browser/file manager, then open the APK. |

**macOS first launch:** builds are ad-hoc signed using free Apple tools and are not notarized.
Right-click **CallScribe → Open**, then confirm **Open**. If macOS still blocks it,
use **System Settings → Privacy & Security → Open Anyway** after attempting launch.
Then follow the setup wizard below. Optional caller-name matching asks for Screen
Recording permission only when you choose its permission button in Settings.

**Windows first launch:** the unsigned installer may show SmartScreen. Verify the download,
then choose **More info → Run anyway**. The ZIP is the portable alternative. Current Windows includes Edge WebView2;
install the [WebView2 Runtime](https://developer.microsoft.com/microsoft-edge/webview2/) if the window reports it missing.
Enable microphone access in Windows Settings.

**Android updates:** install over the existing app to keep its encrypted notes/settings.
Updates require the same signing key. An unsigned local build is for build validation and
cannot be installed until it is signed. Normal mode needs only microphone and
notifications; phone state is optional for phone-call detection. Accessibility,
Developer options, Shizuku and speaker fallback are off by default and live under
**Settings → WhatsApp call recording (advanced)**. Pair with the desktop over the
same Wi-Fi using its QR code.

### First launch on Mac or Windows

1. **Language:** choose English or हिन्दी for the interface, and Auto / Hindi /
   English / Hinglish for speech. Change them later in Settings.
2. **Microphone:** choose **Allow microphone**, then approve the system request.
   If blocked, allow CallScribe in the microphone section of system Privacy settings and retry.
3. **System audio (Them):** on macOS 14.4+, allow **System Audio Recording** for
   native call-app capture, including Bluetooth earbuds. No BlackHole setup is
   needed. ScreenCaptureKit is the app-audio fallback on macOS 13+ and needs
   Screen Recording permission; no screen images are saved. Only older Macs or
   a failed native fallback need BlackHole and a Multi-Output Device. On Windows,
   WASAPI process/endpoint loopback works without an extra driver. Choose
   **Test system audio**: a short quiet tone
   must be detected on Them. If the test fails, review the output device and retry.
4. **Speech model:** the wizard suggests **small** below 16 GB RAM (including all
   computers under 12 GB), and **large-v3-turbo** at 16 GB or more. You can change
   the model. Choose **Download / Resume** and watch the progress bar. If the
   connection or app is interrupted, reopen setup and choose the same button;
   already cached download data is reused. Downloads require internet and disk space.
5. **Summaries (optional):** choose **Ollama (local)**, **Cloud API (OpenAI-compatible)**,
   or **Transcript only**. Ollama is free and private on this computer; install
   [Ollama](https://ollama.com/download), choose a model and **Pull model**.
   Cloud sends transcripts to your chosen server and needs internet and an API key,
   saved only in OS Keychain/Credential Manager. Test/remove the key in Settings.
   **Skip, transcript only** keeps recording/transcription available and disables
   summary requests. Enable a summary provider later in Settings.
6. **Test recording:** speak for **10 seconds** and read the transcript shown in
   the wizard. Test audio is temporary and does not become a saved call. If no
   speech appears, check your microphone and retry, then choose **Finish**.

**Close** saves your position so you can resume. You can defer individual steps;
features that depend on those steps need setup before use. Reopen the wizard from
**Settings → Open setup wizard**. Notes default to **CallNotes** in your home folder
on Mac/Linux and **Documents → CallNotes** on Windows. Existing `~/CallNotes`
configurations and notes continue working. Choose another notes folder in Settings;
existing notes stay in their original location.

### First launch on Android

Choose English or हिन्दी, review permissions, then follow the battery/autostart
instructions selected for your phone brand. Menu names can vary by Android version.
Pair with **any** CallScribe desktop on the same Wi-Fi: open desktop **Settings →
Connect your Android phone**, then **Scan pairing QR** on the phone. Or copy the
desktop HTTPS address, access token and certificate fingerprint into the phone;
there is no fixed computer address or port to type. Pairing is optional for local recording.

**Android audio modes:**

- **Normal mode** is the default: **Phone calls & imports**. It does not require Accessibility,
  Developer options or Shizuku. Android does not allow a normal app to record WhatsApp
  call audio alongside the call app, so CallScribe cannot record WhatsApp calls in this mode.
- **WhatsApp call recording (advanced)** is opt-in. Android only lets Accessibility apps
  record during WhatsApp calls. Some banking apps refuse to run while an unknown
  Accessibility app is on. Turn this on only if you need WhatsApp call recording.
  Developer options are needed only for Better call audio; you can keep them off.
- **Better call audio (built-in)** is recommended on Android 11+. It needs Wi-Fi
  and the phone's own Wireless debugging, with no root or third-party app. Open
  the row in Settings or Setup, tap **Start pairing**, open **Developer options →
  Wireless debugging → Pair device with pairing code**, and enter the six digits
  in CallScribe's **Enter pairing code** notification reply while that Settings
  screen stays open. The app discovers the ports itself. Status shows **Connected**,
  **Needs Wi-Fi** or **Needs re-pair**. After reboot/unlock or a Wi-Fi change, it
  tries reconnecting when Wireless debugging is available.
- **Shizuku — Advanced (optional)** remains available for existing users and older
  Android versions. It needs a separate Shizuku app/server and must be restarted
  after a reboot.
- **Microphone with accessibility** is the zero-pairing fallback. Auto-speaker is
  a separate opt-in; nearby people can hear the call when it is on.

Use **Test audio sources** during a call with consent to check both sides.
Android and calling-app audio policies still apply, including in shell mode.
Reopen setup or change the app language in **Settings**.

**Missed automatic recording:** Home shows **Normal mode · Phone calls & imports** when
Accessibility is off. When the advanced Accessibility mode is on, Home shows its
health and a **Turn off WhatsApp recording** shortcut that opens Android's CallScribe
Accessibility settings. For Android 13+ sideload restrictions, open **App info → ⋮ →
Allow restricted settings**, then enable CallScribe in Accessibility again after an
install/update.
On **vivo/iQOO**, allow **Autostart**, **High background power consumption** /
background activity, and lock CallScribe in Recents. Enable optional call-notification
access for calls answered or minimised outside WhatsApp. Share only the exported
**Settings → Diagnostics → Detection log** when reporting missed detection: its last
200 events contain no audio, contact names/numbers or notification contents.

For help, choose **Settings → Copy diagnostics** on either device. The report
includes app/OS versions, generic device roles and permission/component status.
It excludes transcripts, caller names/numbers, file contents/paths, network
addresses, tokens, certificate fingerprints and custom device names.

### डाउनलोड और इंस्टॉल (हिन्दी)

[नवीनतम GitHub Release](https://github.com/akash-electron/CallScribe-releases/releases/latest)
से अपने डिवाइस की फ़ाइल डाउनलोड करें। ऐप में Python या कमांड लाइन की ज़रूरत नहीं है।

- **Mac:** Apple Silicon के लिए `CallScribe-macOS-arm64.dmg`, Intel के लिए
  `CallScribe-macOS-x86_64.dmg` चुनें। DMG खोलकर CallScribe को Applications में
  खींचें। पहली बार **राइट-क्लिक → Open → Open** करें। रोक लगने पर **System
  Settings → Privacy & Security → Open Anyway** चुनें। यह मुफ़्त बिल्ड notarized नहीं है।
- **Windows:** recommended `CallScribe-Windows-Setup.exe` चलाकर per-user install करें।
  unsigned installer के SmartScreen में सही रिपॉज़िटरी से डाउनलोड की पुष्टि के बाद
  **More info → Run anyway** चुनें। Portable विकल्प के लिए
  `CallScribe-Windows.zip` को पूरा निकालें और अंदर `CallScribe/CallScribe.exe` खोलें;
  साथ वाला `_internal` फ़ोल्डर रखें।
  विंडो न खुले तो [WebView2 Runtime](https://developer.microsoft.com/microsoft-edge/webview2/) इंस्टॉल करें।
- **Android 8+:** `CallScribe-Android.apk` डाउनलोड करें। ब्राउज़र या फ़ाइल मैनेजर
  के लिए **Install unknown apps / इस स्रोत से अनुमति दें** चालू करके APK खोलें।
  अपडेट पुरानी ऐप के ऊपर इंस्टॉल करें ताकि नोट्स और सेटिंग्स बने रहें।

**Mac / Windows का पहला सेटअप:**

1. **हिन्दी** चुनें। **माइक्रोफ़ोन की अनुमति दें** दबाकर सिस्टम में अनुमति दें।
2. **Mac 14.4+:** System Audio Recording की अनुमति दें; Bluetooth ईयरबड्स के
   लिए BlackHole सेटअप नहीं चाहिए। macOS 13+ पर ScreenCaptureKit वैकल्पिक ऑडियो
   तरीका है; इसकी Screen Recording अनुमति चाहिए, पर स्क्रीन तस्वीरें सेव नहीं होतीं।
   पुराने Mac या नेटिव तरीके असफल होने पर ही BlackHole / Multi-Output Device चाहिए।
   **Windows:** WASAPI loopback के लिए अलग ड्राइवर नहीं चाहिए।
   **सिस्टम ऑडियो टेस्ट करें** दबाएँ; छोटी ध्वनि Them चैनल पर मिलनी चाहिए।
3. RAM के अनुसार सुझाया Whisper मॉडल चुनकर **डाउनलोड / फिर शुरू करें** दबाएँ।
   16 GB से कम पर small और 16 GB या ज़्यादा पर large-v3-turbo सुझाया जाता है।
   प्रगति ऐप में दिखेगी। डाउनलोड रुकने पर वही मॉडल फिर चुनें; आंशिक डाउनलोड का उपयोग होगा।
4. मुफ़्त और निजी सारांश के लिए Ollama चुनें और **मॉडल डाउनलोड करें** दबाएँ।
   Cloud API वैकल्पिक है; ट्रांसक्रिप्ट चुने सर्वर पर जाता है और इंटरनेट/API कुंजी
   चाहिए। कुंजी सिर्फ़ OS Keychain / Credential Manager में सेव होती है।
   **छोड़ें, सिर्फ़ ट्रांसक्रिप्ट** चुनने पर सारांश की कोई रिक्वेस्ट नहीं भेजी जाएगी।
5. **10 सेकंड रिकॉर्ड करें** दबाकर कुछ बोलें और ट्रांसक्रिप्ट देखें। टेस्ट ऑडियो
   अस्थायी है। आवाज़ न मिले तो माइक्रोफ़ोन जाँचकर फिर टेस्ट करें, फिर **पूरा करें** चुनें।

बंद करने पर सेटअप की जगह सेव रहेगी। **सेटिंग्स → सेटअप विज़ार्ड खोलें** से फिर शुरू करें।
Mac/Linux पर नोट्स होम के `CallNotes` और Windows पर `Documents/CallNotes` में रहते हैं।
पुराना `~/CallNotes` काम करता रहेगा। सेटिंग्स से नया फ़ोल्डर चुन सकते हैं; पुराने नोट्स
अपनी जगह पर रहेंगे।

**Android का पहला सेटअप:** हिन्दी चुनें। सिर्फ़ माइक्रोफ़ोन और (Android 13+ पर)
नोटिफ़िकेशन ज़रूरी हैं; फ़ोन कॉल पहचान के लिए फ़ोन की स्थिति वैकल्पिक है। सामान्य
मोड Accessibility, Developer options, Shizuku या स्पीकर फ़ॉलबैक नहीं माँगता। सामान्य
ऐप WhatsApp कॉल रिकॉर्ड नहीं कर सकता। दोनों डिवाइस एक Wi-Fi पर रखें। डेस्कटॉप की सेटिंग्स
में पेयरिंग QR दिखाएँ और फ़ोन से स्कैन करें। या डेस्कटॉप का HTTPS पता, टोकन और
सर्टिफ़िकेट फ़िंगरप्रिंट कॉपी करें। किसी तय कंप्यूटर या पोर्ट की ज़रूरत नहीं।
WhatsApp कॉल रिकॉर्ड करनी हो तो **सेटिंग्स → WhatsApp कॉल रिकॉर्डिंग (उन्नत)** खोलें।
Android कॉल में सिर्फ़ Accessibility ऐप रिकॉर्ड कर सकती है। अनजान Accessibility चालू
होने पर कुछ बैंकिंग ऐप चलने से मना करते हैं; WhatsApp रिकॉर्डिंग चाहिए तभी चालू करें।
Developer options सिर्फ़ बेहतर कॉल ऑडियो के लिए चाहिए; बंद रख सकते हैं। Android 11+
पर बेहतर कॉल ऑडियो वैकल्पिक है। वाई-फ़ाई पर **पेयरिंग शुरू करें** दबाएँ, **Developer
options → Wireless debugging → Pair device with pairing code** खोलें और स्क्रीन खुली
रखकर CallScribe नोटिफिकेशन में छह अंकों से जवाब दें।
अलग ऐप या रूट नहीं चाहिए। कनेक्ट / वाई-फ़ाई चाहिए / दोबारा पेयर करें स्थिति दिखेगी।
रीबूट के बाद एक बार अनलॉक करने पर उपलब्ध Wireless debugging से दोबारा कनेक्ट करने
की कोशिश होती है। Shizuku और ऑटो-स्पीकर उन्नत स्क्रीन में अलग opt-in हैं; स्पीकर चालू
होने पर आस-पास के लोग सुन सकते हैं। सहमति वाली कॉल में ऑडियो स्रोत टेस्ट करें;
फ़ोन की ऑडियो पाबंदियाँ लागू रहती हैं।

Accessibility बंद होने पर होम पर **सामान्य मोड · फ़ोन कॉल और इम्पोर्ट** दिखेगा।
उन्नत WhatsApp recording चालू होने पर होम से **WhatsApp रिकॉर्डिंग बंद करें** चुनकर
CallScribe की Accessibility सेटिंग खोलें। Android 13+ पर बंद सेटिंग के लिए **App info →
⋮ → Allow restricted settings** चुनें।
vivo/iQOO में Autostart, High background power consumption और Recents में ऐप लॉक करें।
**सेटिंग्स → डायग्नोस्टिक्स → कॉल पहचान लॉग** के पिछले 200 इवेंट एक्सपोर्ट कर सकते हैं;
इसमें निजी कॉल जानकारी, ऑडियो या नोटिफिकेशन टेक्स्ट नहीं होता।

Each release includes `SHA256SUMS.txt`. On macOS run `shasum -a 256 -c SHA256SUMS.txt`
after downloading the assets to one folder; on Linux use `sha256sum -c SHA256SUMS.txt`.
On Windows use `Get-FileHash .\CallScribe-Windows-Setup.exe -Algorithm SHA256` (and the
same command for the portable ZIP if downloaded) and compare the values.

> **Legal notice:** call-recording laws differ by country and state. Many places require you to tell the other person, or get their consent, before you record. Follow your local laws. CallScribe shows a "Remember to tell the other person" reminder on every recording.

Record only with the required consent. Audio/transcripts stay on your devices by default;
choosing the optional Claude provider sends transcript text to Anthropic.

## Known issues and limitations

See **[KNOWN-ISSUES.md](KNOWN-ISSUES.md)** for current problems and workarounds. The most important ones:

What is still left to build: [TODO.md](TODO.md).

- **Android, WhatsApp auto-record:** v0.1.3 still fails on some vivo / Android 16 phones (under investigation). For now, start the recording by hand. Please export Settings → Diagnostics → Detection log and attach it to an issue.
- **Banking/UPI apps refuse to open:** this happens while Developer options / USB debugging are on, or sometimes while an Accessibility service from outside the Play Store is on. Turn **Developer options off**: CallScribe needs them only for the optional "Better call audio" mode.
- **WhatsApp recording is unavailable in normal mode:** during a voice/VoIP call Android gives audio to the call app. Only Accessibility apps or pre-installed apps with `CAPTURE_AUDIO_OUTPUT` can capture alongside it. CallScribe is not a pre-installed system app.
- **The other side's voice can be faint** without "Better call audio" or Shizuku. An optional speaker fallback (off by default) can help.
- **Wireless debugging** turns off after a reboot and needs Wi-Fi.
- **Mac:** allow Microphone and System audio recording on first launch.

## Build locally

See [desktop packaging](desktop/README.md#distributable-builds) and
[Android signing](android/README.md#release-builds-and-signing). All build tools are free.
CI tests pushes/PRs and checks workflow syntax. The release workflow tests all platforms,
builds both Mac architectures and Windows, requires a real Android signing key, and uploads
all seven downloads plus checksums only after every build succeeds. Its actions are pinned to
commit SHAs. It uses standard `macos-15` (ARM) and `macos-15-intel` runners because the older
`macos-13`/`macos-14` labels are retired; the resulting names still identify the CPU architecture.

Publishing requires the `RELEASES_TOKEN` secret (fine-grained PAT with Contents read/write on `akash-electron/CallScribe-releases` only).

Status: work in progress, personal-use project (not on the Play Store).
