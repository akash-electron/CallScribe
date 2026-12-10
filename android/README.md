# CallScribe Android

CallScribe is a personal-use Android call recorder that saves AAC `.m4a` files locally and can send them to CallScribe Desktop for summaries.

## Build

```bash
export JAVA_HOME="/Applications/Android Studio.app/Contents/jbr/Contents/Home"
./gradlew assembleDebug testDebugUnitTest
```

The APK is written to `app/build/outputs/apk/debug/app-debug.apk`.

## Install and set up

1. Copy the debug APK to the phone and allow **Install unknown apps** for the file manager.
2. Install and open CallScribe.
3. Allow microphone, phone state and notifications when prompted.
4. Tap **Enable call detection** and enable **CallScribe call detection** in Android Accessibility settings.
5. Allow battery optimisation exemption. On Xiaomi, Oppo, Vivo, Realme, OnePlus and Samsung, also allow background activity / Auto-start for CallScribe.
6. Use **Test audio sources** during a call with Speaker off. Listen to each test and mark whether the other side is audible. A working source is saved automatically, and auto-speaker stays off.
7. For summaries, enter the desktop address (for example `192.168.1.5:8765`) and optional token in Settings.

## Privacy and limitations

Audio stays in app storage until you share or upload it. A recording notification reminds you to tell the other person. Android does not provide a universal, unprivileged API for both-sided call audio; results depend on the phone and selected source.

## Find a source that works without speaker

Some phones capture both sides without speaker, especially while CallScribe's accessibility service remains enabled and connected. CallScribe leaves that service connected throughout normal recording and source tests. The test screen shows its actual connection status and a link to Accessibility settings if it is disconnected; it does not disable or rebind the service to switch audio sources. OEM background restrictions can still interrupt it, so allow the background activity described above.

**Test audio sources** compares **VOICE_RECOGNITION**, **VOICE_COMMUNICATION**, **MIC** and **CAMCORDER**. **UNPROCESSED** is included only when `AudioManager.PROPERTY_SUPPORT_AUDIO_SOURCE_UNPROCESSED` reports support. These remain ordinary app audio sources. The optional Shizuku sources below run in a separate ADB shell process. There is no root mode, Magisk module or `su` command.

Opening the test screen turns auto-speaker off and stops any existing recording to free the microphone. Keep Speaker off in WhatsApp or the phone app, confirm **Speaker is off during these tests**, and record four seconds with each source while both people speak. Tests use the production AAC encoder in the microphone foreground service, so they can continue while you switch to the call app. Call detection stays connected without starting a competing recording. Each source has its own **Record 4s**, **Play** and audible/missing result controls. Test clips stay in app cache and are not added to the upload queue.

Choose **Normal phone call** or **WhatsApp call** before testing. Play a clip to the end before marking **Other side audible** (both people must be audible) or **Other side missing**. If any source works without speaker, CallScribe shows **“Speaker not needed on this phone”**, saves that source for the selected call type and keeps auto-speaker off. If several work, use **Use this source** to choose between them. WhatsApp and WhatsApp Business detection use the WhatsApp choice; phone-state detection uses the normal phone choice. Manual recording uses the call type last selected on the test screen. A reviewed normal source remains preferred for its call type even when Shizuku mode is enabled. Unsupported or failed tests are shown as failures; they are never treated as successful recordings.

Only after every available source has been reviewed as missing the other side or has failed does the screen offer **Enable auto-speaker**, with the privacy note **“Others nearby can hear the call”**. Nothing enables it automatically. Exiting the screen stops an unfinished test; clips and reviewed results remain available for comparison during the current app process.

## Shizuku mode (no root)

**Off by default.** Open **Settings → Shizuku mode (no root)** to enable it. Live status shows **not installed**, **not running**, **permission needed** or **ready**. The card includes **Request Shizuku permission**, **Open Shizuku app** and a dedicated **Step-by-step Shizuku setup** screen. Shizuku mode does not enable speaker; the separate auto-speaker setting still requires explicit opt-in. Keep accessibility call detection enabled for automatic WhatsApp detection and normal audio fallback.

### Android 11 and later: Wireless debugging

1. Install the free, open-source [Shizuku app](https://shizuku.rikka.app/download/).
2. Open Android **Settings → About phone** and tap **Build number** seven times to enable **Developer options**. Some phones use **OS version** instead.
3. Connect to Wi-Fi. Open **Developer options → Wireless debugging** and enable it.
4. Open Shizuku and choose **Pairing**. In Wireless debugging choose **Pair device with pairing code**, then enter the code in Shizuku's pairing notification.
5. Return to Shizuku and tap **Start** under **Start via Wireless debugging**. Wait for its running status. On Android 11, keep the phone unlocked when starting capture: the shell process briefly starts Android's shell activity to meet that version's foreground requirement.
6. Return to CallScribe and tap **Request Shizuku permission**, then allow access. Enable **Shizuku mode (no root)**.
7. During a real call with Speaker off, open **Test audio sources**, choose the call type, compare the Shizuku sources, listen and mark both sides audible, then save the best source.

### Android 8–10: start from a PC

Install Shizuku, enable **Developer options → USB debugging**, connect to a PC with Android platform-tools, and authorize that PC on the phone. Run:

```bash
adb shell sh /sdcard/Android/data/moe.shizuku.privileged.api/start.sh
```

Then grant CallScribe permission and test as above. Direct shell audio capture on these versions is best effort; rejected sources fall back automatically. Privileged playback capture requires Android 13 or later.

**Shizuku must be restarted after every phone reboot.** A previous permission grant does not mean its server is running. If access was denied permanently, open Shizuku's **Authorized applications** and allow CallScribe there. Start Shizuku via ADB / Wireless debugging: CallScribe's recorder requires shell uid 2000.

### Sources and fallback

Each shell option is listed separately next to the ordinary sources, with its own **Record 4s**, **Play**, **Other side audible/missing** and **Use this source** controls. The UI shows the overall peak and independent **Them** peak after each test. Shell tests need a running Shizuku server and permission; unsupported options explain the requirement and stay disabled. Tests never silently substitute a different source.

| Shizuku source | Audio saved |
| --- | --- |
| **VOICE_CALL** | Combined telephony uplink/downlink, duplicated into both stereo channels. A separate VOICE_DOWNLINK probe meters the remote side. |
| **VOICE_DOWNLINK + VOICE_UPLINK** | Stereo: left = You/uplink, right = Them/downlink. |
| **REMOTE_SUBMIX + mic** | Stereo: left = VOICE_COMMUNICATION mic, right = device output. Some phones change local playback when remote submix is captured; compare the playback-capture option if this happens. |
| **AudioPlaybackCapture + mic** | Android 13+: privileged playback policy including **USAGE_VOICE_COMMUNICATION** and signalling. Stereo: left = mic, right = output. The playback policy retains the existing earpiece/headset playback route. |

The Shizuku **UserService** runs as ADB shell and creates audio with `com.android.shell` package/attribution, following [scrcpy's shell audio approach](https://github.com/Genymobile/scrcpy/tree/master/server/src/main/java/com/genymobile/scrcpy/audio). It receives an app-opened `ParcelFileDescriptor`, encodes PCM to AAC `.m4a`, and reports the chosen source and peak levels over AIDL. The app never makes its private storage globally readable. AudioRecord, registered playback policies, the file descriptor and service connection are released on stop, test completion or owner death.

Without a reviewed preference, normal calls try VOICE_CALL, split telephony, remote submix, then playback capture. WhatsApp tries VOICE_CALL, remote submix, playback capture, then split telephony. A saved shell choice goes first; unsupported choices are skipped. If Shizuku is missing, stopped or not granted, CallScribe immediately uses the normal accessibility-assisted recorder. Shell startup failure or a remote peak at/below 64/32768 (about −54 dBFS) throughout the first five seconds also triggers normal fallback. A loud local mic cannot mask a silent remote stream. If a phone cannot expose the separate VOICE_CALL downlink meter, automatic recording conservatively falls back after five seconds; the test screen explains this so another shell source can be chosen. This is a signal check, not speech recognition: ask the other person to speak near the start of the call.

Normal fallback tries the saved ordinary source for that call type, then voice recognition, voice communication, mic, camcorder and supported unprocessed, without duplicates. **Recording details** show the actual source and fallback reason. When capture falls back after it has started, the shell portion and normal continuation are saved separately to preserve any captured audio despite their different AAC formats; an unfinalized shell portion is marked failed. A later Shizuku disconnection also triggers fallback. Speaker is never enabled by fallback unless its independent setting was explicitly enabled.

Android and OEM policies can reject or silence even shell audio, particularly VoIP audio on older Android releases. Build/unit tests cannot establish that a specific phone captures both sides: compare and listen during an actual call. Sources are remembered separately for phone and WhatsApp calls; test clips and review state are held separately for each call type during the current app process.

### Implementation references

[Shizuku API](https://github.com/RikkaApps/Shizuku-API) and [scrcpy](https://github.com/Genymobile/scrcpy) are Apache-2.0 projects. Dependencies use Shizuku API/provider **13.1.5** (latest stable on Maven Central when implemented). [ShizuCallRecorder](https://github.com/kitsumed/ShizuCallRecorder) was consulted for the conceptual cellular uplink/downlink approach only; it is GPL-3.0, and no source code from it was copied into this app.

## Auto-enable speaker mode

**Off by default, opt-in only. Others nearby can hear the call when Speaker is on.** Enable it explicitly in Settings, or through the test screen's suggestion after testing all sources. Both the accessibility layer and recording service check the saved setting before requesting speaker, including when an intent requests it. Private audio-source tests veto speaker requests even if an old intent contains an enabled flag.

When **Auto-enable speaker mode** is on, CallScribe first looks for WhatsApp's own Speaker control on the active ongoing-call screen, for both WhatsApp and WhatsApp Business. Accessibility call detection must be enabled. English and Hindi labels are supported. It clicks the control or its nearest clickable parent at most once per detected call, and leaves an already checked, selected or labelled-on speaker alone. If the control loads late, it checks again at one-second intervals for about five seconds. Notifications or switching to another app do not reset the per-call click guard.

If the accessibility attempt does not confirm a click or find the speaker already on, CallScribe also requests the built-in speaker through `AudioManager.setCommunicationDevice` on Android 12 and later, or `isSpeakerphoneOn` on older versions. The app declares `MODIFY_AUDIO_SETTINGS` for this fallback. Its routing request is cleared when recording stops or the recording service is destroyed. Android can still ignore a routing request for another app's call.

Until accessibility confirms the speaker control, the recording notification says: **"Recording. Remember to tell the other person. Tap Speaker in WhatsApp to capture both sides."** Tap Speaker manually in WhatsApp if needed. After confirmation, the notification returns to the consent reminder. With the setting off, CallScribe does not click Speaker, request speaker routing or show the Speaker reminder. Turning it off during recording cancels pending accessibility retries and clears CallScribe's fallback routing request. A Speaker toggle already enabled inside WhatsApp remains under your control; switch it off there if needed.
