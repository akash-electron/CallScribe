# CallScribe Android

CallScribe is a personal-use Android recorder that encrypts recordings locally and can send them to a securely paired CallScribe Desktop for summaries. **Phone calls (built-in recorder)** is the recommended automatic SIM-call path: your Phone app records the call and CallScribe imports its audio without a tap. Microphone and notifications support manual recording; WhatsApp Accessibility backup stays optional under **Settings → WhatsApp recording**.

> Known issues (WhatsApp auto-record, banking apps and Accessibility): see [../KNOWN-ISSUES.md](../KNOWN-ISSUES.md).

## Build

```bash
export JAVA_HOME="/Applications/Android Studio.app/Contents/jbr/Contents/Home"
./gradlew assembleDebug testDebugUnitTest
```

The APK is written to `app/build/outputs/apk/debug/app-debug.apk`.

## Install and set up

1. Copy the debug APK to the phone and allow **Install unknown apps** for the file manager.
2. Install and open CallScribe. The first-run wizard follows the OS language (English/Hindi), lets you change it and saves your current step. Reopen it or change language later in **Settings**. Non-technical English/Hindi installation instructions are in the [root guide](../README.md#download).
3. The pager has Language → Welcome → Permissions → Keep CallScribe running → optional WhatsApp Accessibility guide → Done. Every step permits **Continue / Later**, including denied permissions. On **Permissions**, allow **Music & audio** to enable phone-recording import (`READ_MEDIA_AUDIO` on Android 13+, `READ_EXTERNAL_STORAGE` earlier). Enable **Phone app → Settings → Call recording → Auto record all calls**. Microphone supports manual capture; notification access shows recording/saved alerts. Contacts, call log and **Show earbuds name** (`BLUETOOTH_CONNECT` on Android 12+) are optional. Setup can be reopened from Settings.
4. In Normal mode, no Accessibility, Developer options, Shizuku or speaker fallback is required. Android does not let a normal app record WhatsApp call audio alongside the call app, so Normal mode cannot record WhatsApp calls.
5. If you need WhatsApp call recording, open **Settings → WhatsApp recording** and opt into Accessibility. Your voice is clear. The other person is recorded only as loud as your microphone hears the earpiece, unless you turn on the optional speaker fallback. Some banking apps refuse to run while an Accessibility app is on. Use **Pause for payments** to turn CallScribe’s service fully off, then enable it yourself again from the paused notification or Home card.
6. Follow the battery/autostart advice selected from your phone manufacturer. It covers Xiaomi/Redmi/Poco, Oppo, Vivo/iQOO, Realme, OnePlus, Samsung, Huawei/Honor and a generic Android fallback; menu names vary by Android version.
7. Use **Test audio sources** during a call with Speaker off. Listen to each test and mark whether the other side is audible. A working source is saved automatically, and auto-speaker stays off.
8. Select the apps and caller rules in Settings. Manual **Start recording** bypasses these automatic-recording filters.
9. For summaries, scan any CallScribe desktop's HTTPS pairing QR in Settings, or copy its HTTPS address, required token and SHA-256 certificate fingerprint. Use the same Wi-Fi. The desktop must serve HTTPS with the matching certificate; an older HTTP-only desktop needs its matching security update first.

Accessibility and speaker fallback live in **Settings → WhatsApp recording** and are off by default. Experimental shell transports are isolated behind **About → tap the version seven times → Lab**, off by default, with pairing service/provider disabled outside Lab. Setup, Home and ordinary recording screens have no debugging setup links; legacy transport flags cannot enable them.
**Settings → Copy diagnostics** copies app/Android versions, a generic device type,
permission and component status. It never copies calls, caller names/numbers,
tokens, addresses, fingerprints, file contents or custom device identifiers.

### Payment apps (v0.1.4)

CallScribe does not require Developer options or USB/Wireless debugging. Home reads the three system flags and offers a dismissible explanation and **Open Developer options** button when any is on. Turn them off with the system's top switch. CallScribe never writes these settings or hides them from another app.

When WhatsApp Accessibility is connected, its persistent notification, Home and the **WhatsApp recording** Quick Settings tile offer **Pause for payments**. It calls Android's `AccessibilityService.disableSelf()` and stops detection. The paused notification and Home card open the service's Accessibility entry where supported, falling back to Accessibility settings. Android requires you to enable it yourself. **Settings → WhatsApp recording → Payment apps** explains this in English and Hindi and offers an optional WorkManager reminder (off by default, 10 minutes when selected; Android can delay it). Allow notifications to receive the persistent control and reminder; the tile and Home also work with notifications denied. SIM-call recorder import continues without Accessibility.

**During a call, pausing detection keeps the foreground microphone recording running.** The ongoing **Recording WhatsApp call** notification also offers **Pause for payments**, then says **Recording continues · WhatsApp detection paused for payments**. The foreground service watches communication audio mode independently: an API 31+ mode listener (a 1-second mode poll on older Android), a 3-second debounce outside communication mode, and a separate 30-second silence cap in normal mode. Brief route changes reset the debounce. A payment app coming to the foreground never stops or pauses capture. When the call ends, normal finalization/encryption and processing run, followed by **Turn WhatsApp recording back on**. Re-enabling detection is always manual; finish paying first.

Home and the paused/recording notification also offer **Open <payment app> again** when a payment package is known from the pause event; otherwise **Choose payment app** lists installed GPay, PhonePe, Paytm, Snapmint and explicit user picks. **Add another payment app** uses Android's installed-launcher picker. The selected launcher uses `FLAG_ACTIVITY_NEW_TASK | FLAG_ACTIVITY_CLEAR_TASK` to restart its task, followed by **If it still complains, swipe it away from Recents and open it again.** This does not force-stop another app. Accessibility retains its narrow call-package/event subscription and never reads payment-window contents; if no package is available, use the picker. The existing Developer options/USB-debugging warning remains on Home.

Accessibility requests only call-window state/content events and view IDs for WhatsApp/Business and selected dialers. It is explicitly **not** an accessibility tool. Runtime window traversal rejects other packages, including other VoIP and payment apps; it never reads their text.

Validation: `JAVA_HOME="/Applications/Android Studio.app/Contents/jbr/Contents/Home" ./gradlew testDebugUnitTest lint assembleRelease`. The Robolectric payment-safety tests verify the `disableSelf()` call boundary, persistent/paused notification actions, opt-in reminder scheduling and cancellation, and the Lab-only transport gate. `python3 scripts/smoke_release.py <signed-release-copy.apk> --serial emulator-5554` checks the release binary on an emulator only. Without release credentials, sign an emulator-only copy with a test key; the normal release output remains unsigned.

Pay-during-call implementation and current test evidence: [FIX-V014-PAY-DURING-CALL-VALIDATION.md](FIX-V014-PAY-DURING-CALL-VALIDATION.md).

### App language

Setup and **Settings → App language** show the selected English / हिन्दी
radio option. On Android 13+, changes use the platform `LocaleManager`, recreate the
activity with Android's localized resources and persist across restarts. The same
choice is available in **Android Settings → Apps → CallScribe → Language** and stays
in sync, including a reset to the device language. `res/xml/locales_config.xml`
advertises both supported languages. This Compose app uses `ComponentActivity`, so
it does not use AppCompat delegates or the `autoStoreLocales` metadata service.
The previous private language preference migrates once without overwriting an
existing system choice. Android 8–12 retain the saved preference and Compose
resource context because per-app framework locales are unavailable there.

After building `:app:assembleDebug :app:assembleDebugAndroidTest`, run
`python3 scripts/verify_v014_language.py`. It targets **emulator-5554** only and
checks both pickers, translated text, selected/unselected states, activity
recreation, system locale changes, device-language reset and a force-stop/restart.
It restores the prior language/wizard state, preserves recordings and saves
screenshots/XML under `build/language-device-api<SDK>/`. The Robolectric
`AppLanguageTest` uses `@ConscryptMode(OFF)` and checks API 32/34 persistence and
one-time migration.

### Appearance and startup motion (UI v2)

**Settings → Appearance → System / Light / Dark** controls the warm paper/clay
and charcoal/cream palettes. New installs follow Android; an explicitly saved
legacy Light/Dark preference is preserved. The choice is private and persists
across restarts. Android 12+ persists the matching resource appearance for the
system splash, including explicit app choices opposite to the device theme.
Screen/setup transitions share a 250 ms emphasized slide/fade, list rows stagger
their first fade-in, buttons/chips scale with Material ripples, dialogs/sheets
scale/fade in, sections resize smoothly, search expands, and Phone/WhatsApp tabs
use a sliding indicator plus crossfade. Interaction motion is 200–300 ms.

The first process launch shows a tappable, 2.6-second Canvas intro after the
system splash; later cold starts use the same sequence in 1.2 seconds. Seven
glowing particles orbit twice and spiral into the E. Progress uses the Compose
frame clock with a maximum 32 ms advance per frame, starting after two frame
callbacks: a dropped frame slows the sequence instead of consuming a phase.
An independent deadline always opens the app within 4 seconds on first launch
or 2.5 seconds on repeat, measured from the first intro frame. Tap or Back skips
immediately, including when the frame clock stalls; frame/draw failures also
continue. A shine leads the outer circle, orbit and dot. All colours use
theme tokens. The vector is traced from our own `assets/logo-512.png`; no video
assets or animation dependencies ship. Returning from another app, changing
language/theme or rotating does not replay it. **Remove animations** shows the
completed static logo for 300 ms and disables added screen/list/press motion.

Keystore/preferences and language/theme migration load off the main thread.
Application maintenance, WorkManager initialization/enqueues, caller resolution,
imports, news and update checks wait for intro completion/skip, with startup I/O
on a background-priority executor. The app's navigation/screens are composed only
after that gate. Paths, morph/orbit samples, particle trails, brushes and strokes
are cached outside Canvas draw. `app/src/main/baseline-prof.txt` covers startup,
the intro and generated callbacks; ProfileInstaller and Compose's library profiles
are merged into the release APK. ART compilation follows the installer's/device's
profile support and scheduling, so sideloading alone does not guarantee immediate AOT.
See [`ux-review/INTRO-PERF.md`](ux-review/INTRO-PERF.md) for release measurements
and recordings. `scripts/measure_intro_release.py <signed-copy.apk> --label after
--record` captures a cold start on **emulator-5554** without clearing app data.

Validation and emulator evidence are recorded in
[`ux-review/V2-THEME-INTRO.md`](ux-review/V2-THEME-INTRO.md). Release smoke uses
`scripts/smoke_release.py` to skip an intro that is still visible before checking
onboarding. All device checks must select an emulator explicitly. Run
`python3 scripts/verify_v2_intro_motion.py --serial emulator-5554` after building
debug/test APKs for four cold-start videos/contact sheets and the navigation
video in `ux-review/v2b-*`. It tests explicit themes against the opposite OS theme,
restores settings, and removes only its own sample call. See
[`ux-review/V2B-INTRO-MOTION.md`](ux-review/V2B-INTRO-MOTION.md) for current evidence.

### Setup, Calls and notifications (UI v2)

Setup uses one six-page swipe pager with progress, Back, Continue and Later. It
keeps language changes immediate and persists the current page. Permission status
refreshes on return from Android settings; denying access never blocks setup.
The background guide tries OEM intents safely and falls back to App info. vivo /
iQOO instructions include i Manager → App manager → Autostart and Background
power consumption → Allow. Accessibility has three illustrated steps, including
Allow restricted settings for sideloaded installs, and a live service status.

Home retains automatic-recording status and shows recent calls and quick totals.
Calls separates **Phone calls** from **WhatsApp** (including Business, Telegram,
Meet and Signal), with independent search queries and local-date groups. Call
detail includes the player, Enhanced/Original for VoIP, capture method, audio
device history, notes, sharing and confirmed deletion. Device changes preserve
ordered product names; missing Bluetooth permission uses “Bluetooth earbuds”.
SIM phone-state events also keep an encrypted, bounded 48-hour route-only history
for matching the phone recorder's imports by call time and duration. Ambiguous,
unobserved and older imports show unavailable rather than the device connected
at import time. Phone access is needed to observe these SIM events.

Notification channels are Recording in progress (low importance, ongoing, Stop),
Call saved (opens that call), Updates, and News from Electron. Daily update alerts
appear once per version, defer during calls and open the in-app update screen.
Downloads and in-app repository links use **CallScribe-releases**. Download-host
validation, checksums and installed-signer verification remain in place.
News is cached for About and uses the same daily check plus app-open checks at
most every six hours. See [NEWS.md](NEWS.md) for publishing/schema instructions.
Flow validation and emulator screenshots are in
[`ux-review/V2-FLOW-CALLS.md`](ux-review/V2-FLOW-CALLS.md).

The final per-requirement audit is in [`ux-review/v2-checklist.md`](ux-review/v2-checklist.md).
After building `:app:assembleDebug :app:assembleDebugAndroidTest`, run
`python3 scripts/verify_v2_final.py --serial emulator-5554` to capture all main
screens in both themes as `ux-review/v2-final-*.png`. The instrumentation test
creates its own sample calls/news, exercises the real enhanced-audio player and
restores the previous settings/news, deleting only its own sample recordings.
`--class FlowCallsDeviceTest` runs the bilingual setup, section-search and
notification-destination checks. All device operations reject physical devices.
Release smoke can also reopen setup on an existing install without clearing its
data: `python3 scripts/smoke_release.py <signed-release.apk> --serial emulator-5554`.

### Play Protect and Accessibility on Android 13+

On some phones in India, Play Protect may show **“Blocked to protect your device”** for a sideloaded APK that uses Accessibility. Review that warning only when you downloaded the APK from a source you trust. Android 13 and later can also show **Restricted setting** when Accessibility is requested by a sideloaded app. Open **Settings → Apps → CallScribe → App info**, tap **⋮ → Allow restricted settings**, then return to **Accessibility** and enable **CallScribe call detection**. The first-run wizard has an **Open App info** button for this path.

### Detection health and missed WhatsApp calls

Home shows **Auto-record: ON** with a chip for each available automatic path: **Phone calls · built-in recorder** and/or **WhatsApp · Accessibility**. With no active path it shows a red **Auto-record OFF** card with a reason and **Fix** action. If the phone recorder is detected but audio access is missing, it shows **Phone calls not imported – Allow audio access**, even when setup import was skipped or WhatsApp is working. **Fix** requests audio access directly and enables import on grant; repeated denials offer App info. The WhatsApp chip requires a connected Accessibility service enabled in settings, microphone access, app selection and automatic caller rules. Advanced retains detection health and a **Turn off WhatsApp recording** shortcut. On vivo/iQOO, allow **Autostart** and **High background power consumption** / background activity, and lock CallScribe in Recents. Menu names vary across FuntouchOS versions.

Home, Detection log and WhatsApp recording share one detection status with a **3-second debounce**. Detection is active while the service is connected, enabled in Accessibility settings and has microphone access; an idle screen or previous recording-start error cannot turn it off. A separate Handler heartbeat runs every **30 seconds** while connected, independently of accessibility events and the existing call-signal poll. A heartbeat **more than 2 minutes** old shows **“Detection may be paused by the system”** after the same debounce, keeping the WhatsApp path on. A fresh heartbeat clears the warning after 3 seconds. Recording failures remain in the detection log.

Detection combines accessible call controls/view IDs and the ongoing-call bar with Android's communication audio mode. Recording is saved only from **answer/connection**: an in-call timer or connected label, disappearance of Calling/Ringing with call controls still present, or communication mode together with a recognized call screen/ongoing-call notification. A plain chat window is insufficient; visible Answer controls and ringing screen/notification labels veto an early audio-mode change. Once connected, minimising preserves the session, and returning to normal audio mode ends it. Enable **Settings → Recording → Call notifications (optional)** for background notification ownership. Audio playback/recording configurations supply additional UID attribution when Android exposes it; ordinary apps usually receive anonymized configurations, so that attribution is supplementary.

For automatically permitted VoIP calls, the foreground microphone can warm up while ringing with a bounded **2-second PCM buffer in RAM**, under a **Waiting for call answer** notification. It creates no codec, audio file, recording entry or recording timer before connection. Answer transfers the same microphone to the AAC encoder and removes samples before the monotonic connection point, using the visible timer when available. Ringback is discarded; unanswered/declined calls discard the buffer and save nothing. Pending Ask/Skip rules never prepare the microphone. Disabling detection, changing rules, hangup and a two-minute preparation timeout release it. This uses the existing Android foreground-service/accessibility start exemption and existing encryption/processing after connection.

`AnswerStartRegressionTest` replays the four answer/unanswered/declined accessibility sequences in `app/src/test/resources/answer-start/sequences.json` on API 28/34. The event fixtures reconstruct anonymised call-window layouts; they are not a new physical-phone capture. `AnswerStartCaptureTest` runs the real service, PCM handoff, AAC muxer and store with a synthetic microphone and test crypto boundary. Additional pure JVM tests cover the connection gate, early-mode veto, exact PCM trim and two-second capacity. All new Robolectric classes use `@ConscryptMode(ConscryptMode.Mode.OFF)`. Physical-phone validation is outside this fix's scope.

Answer-start validation (12 December 2026): `JAVA_HOME="/Applications/Android Studio.app/Contents/jbr/Contents/Home" ./gradlew testDebugUnitTest lint assembleRelease` passed. The original four sequence tests first reproduced the early-start bug on both API levels (8 failures); the final suite has **438 passed, 0 failures, 1 opt-in WAV test skipped**, including all **27 new answer-start tests**. The same sequences also cover WhatsApp Business. Debug lint reports 0 errors (183 warnings). The unsigned release is `app/build/outputs/apk/release/app-release-unsigned.apk`; the local build log is `build/answer-start-final-validation.log`. No physical device was used, and `spike-passthrough/` was untouched.

Automatic microphone foreground starts, including consent replies and timeouts, go through the connected accessibility service. Android background-start or microphone-permission rejection appears in health/diagnostics. **Settings → Diagnostics → Detection log** shows and exports the last 200 enumerated events. It contains no audio, names, numbers, window text or notification contents. The retained log is encrypted in app storage.

The `voipTest` module builds a separate debug-only VoIP fixture. Its package override exists only in CallScribe's debug source set and is absent from release. Emulator validation installs both debug APKs and runs `AutoRecordDeviceTest` to check communication-mode auto-start, minimisation and normal-mode stop. The fixture is not a production dependency.

### Automatic built-in recorder import

The process observes external audio in MediaStore and coalesces recorder updates. App opens and audio-permission grants scan immediately. WorkManager repeats the scan every **15 minutes** as a fallback; Android can defer background jobs. No microphone, Accessibility or Developer options are needed for import. The folder allowlist lives in `core/BuiltInRecordings.kt` and covers vivo/iQOO (`Recordings/Record/Call/`), Xiaomi (`MIUI/sound_recorder/call_rec/`), Samsung (`Recordings/Call/`, `Call/`) and OnePlus/Oppo/Realme (`Music/Recordings/Call Recordings/`, `Record/PhoneRecord/`). Google Phone’s private recordings are inaccessible and skipped. These folders are recognized; the app does not enable the OEM recorder itself.

Enabling import saves the time and automatically imports recordings from the **last 24 hours**, then new recordings. The cutoff stays fixed at enable time; older history stays behind **Import older recordings (N)** in setup and Settings. A snapshot protects older existing MediaStore entries; upgrades release recent entries from the earlier all-history snapshot without resetting enable time or the imported ledger. Revoking and restoring permission preserves the original cutoff. Pending, empty and invalid/incomplete audio stays eligible for a later scan. A durable encrypted source ledger and deterministic recording IDs prevent duplicates across observer notifications, worker retries, restarts and local retention/deletion. Original files are read only and never changed or removed.

vivo filenames such as `Test Contact 2026-12-11 15-00-00.m4a` supply the caller and local call date; other patterns use the filename and MediaStore date. Audio is copied to private staging, validated, encrypted with the existing RecordingStore and saved as a normal `PHONE` recording. Import enablement gives SIM calls priority over concurrent microphone capture. Selecting Phone calls off pauses automatic import; it does not change the Phone app’s recording setting. **Settings → Recording rules** also filters SIM imports by number/name before copying and again before saving. OEM call filters remain configurable in the Phone app.

Caller labels use **name → number → Unknown caller**. Calls and call detail show both name and number when known. For imported recordings, the parsed original filename takes priority, including vivo names and `+91` numbers. For app-made SIM recordings, optional **Caller ID → To show who the call was with** (`READ_CALL_LOG`) matches the call by time after hangup; optional **Contact names** (`READ_CONTACTS`) resolves the number to a name. Denying either permission keeps recording available. Existing unknown SIM recordings receive one local metadata backfill, repeated only if optional data access later becomes available; older imports can recover their filename through their existing MediaStore source identity without copying audio again.

In Accessibility mode, WhatsApp, WhatsApp Business and supported VoIP apps read the visible incoming contact header as well as outgoing call titles, in English/Hindi. The optional call notification listener also reads incoming/ongoing notification titles and text. The first usable name stays with the call across answer, minimisation, status/timer updates and late recording startup; later identity updates reach the encrypted recording metadata. Caller text and notification contents never enter diagnostics.

Both imported and app-made finalized recordings use `RecordingProcessing` and the existing Wi-Fi/pinned desktop upload → note polling chain when securely paired. Desktop cloud summaries follow the desktop’s existing opt-in configuration. Without a pairing, recordings remain local and can be sent after pairing. No separate Android cloud provider or API key is introduced.

For an emulator-only import check, build `:app:assembleDebugAndroidTest`, then run `python3 scripts/verify_v014_import.py` on a debug installation where import has not yet been enabled. It targets **emulator-5554** explicitly, generates and pushes a tone with the required vivo filename, verifies import of recent existing rows on enable, the observer’s automatic import, encrypted round-trip, untouched originals and duplicate protection, and saves `ux-review/v014-import-*.png`. Use `--resume` to recheck that validated installation after a build update, preserving its cutoff and fixtures. It preserves app data and never uses a physical phone.

`python3 scripts/verify_v014_import_ux.py` checks the recommended setup step, continuing with import skipped, the final reminder, Home’s direct permission Fix, immediate import on grant and cold-open import on **emulator-5554**. It installs only the debug app/test APKs, resets that emulator debug app’s audio permission for the flow, preserves existing recordings and saves screenshots/XML in `build/import-ux-device/`. Unit tests use fake MediaStore rows to verify the exact 24-hour boundary, older-history counts, explicit backfill and snapshot migration on Android 9/14; MediaStore date columns are read-only on current emulators.

## Apps and caller rules

### Smart enhance for WhatsApp and VoIP (v0.1.4)

**Settings → WhatsApp call recording (advanced) → Smart enhance** defaults ON.
After a WhatsApp, WhatsApp Business, Telegram, Meet or Signal call ends, an offline
WorkManager job enhances its microphone recording, even without desktop pairing.
Built-in SIM recordings and other `PHONE` recordings keep their original audio.
Call detail has one player with **Enhanced / Original**, default Enhanced. The
original remains separately encrypted. Share and transcription/upload use the
enhanced WAV, regardless of the player's selected version. Upload waits for
enhancement; while it runs, the original can still be played. Failed enhancement
offers Retry and original playback. Turning the setting off skips future jobs;
previously enhanced recordings retain both versions. Retention/deletion covers both.

The DSP is Kotlin only: second-order Butterworth high-pass at 120 Hz and low-pass
at 4 kHz, conservative adaptive downward expansion, 150 ms peak normalisation
toward 0.9 with at most 30× gain (8× on speaker segments), a 15-frame Gaussian gain envelope with interpolation,
and a linked-channel 5 ms look-ahead limiter at 0.9 with 50 ms release. At an 8 kHz
sample rate the low-pass sits just below Nyquist. Android's platform codec decodes
AAC; no ffmpeg, native DSP library, added dependency or third-party DSP code is used.
Enhanced PCM16 WAV avoids lossy AAC re-encoding overshoot. Disk staging is private,
excluded from backup and cleaned on completion/failure/cancellation or next startup.
PCM is streamed; memory holds one audio frame, a small limiter window and one gain
per 150 ms. This is an approximation of the approved ffmpeg chain, not bit-identical.

The recording tracks its audio route from the start and whenever it changes:
earpiece, speaker, Bluetooth SCO/LE, or wired/USB headset. The encrypted call metadata
stores route changes with monotonic offsets. Home's recording card shows a live
**Audio route** chip; call detail shows **Recorded via: earpiece → speaker → earbuds**
in recording order, including returns to an earlier route. Existing/imported calls
without route data keep their existing presentation. Android 12+ uses the selected
communication device and its change listener, alongside `AudioDeviceCallback`;
legacy Android uses speakerphone/headset routing flags. A 500 ms check also covers
legacy speaker toggles and missing OEM callbacks. Observers stop with the recording.
Merely connected devices never override a selected speaker or earpiece.

Whenever a VoIP recording uses earbuds, the existing single call-detail note retains
**“Earbuds were connected: the other person was not recorded”**, using that same route
timeline. The ongoing notification warns **“Earbuds connected – the other person
isn't being recorded”**, retains the consent reminder, and offers **Use speaker**.
That action targets only the current recording and requests the built-in speaker
without opening a screen or changing the saved preference. The existing optional
auto-speaker setting remains off by default; opting in also switches when earbuds
become active during the recording. App-requested routing restores the previous
route on exit when it is still available. Audio-source tests suppress these actions.
The WhatsApp recording screen also explains the earbuds limitation. Enhancement
cannot recover a voice the microphone never captured.

The offline enhance job reads the stored timeline by recording ID and caps each
150 ms frame that overlaps speaker audio at **8×**, including after Gaussian
smoothing/interpolation. Earpiece/earbud segments and older calls without route
metadata retain the **30×** cap. No route data or audio is added to WorkManager input.

Run the production Kotlin chain on a WAV without a phone or ffmpeg:

```bash
JAVA_HOME="/Applications/Android Studio.app/Contents/jbr/Contents/Home" \
CALLSCRIBE_ENHANCE_INPUT="/absolute/path/input.wav" \
CALLSCRIBE_ENHANCE_OUTPUT="$PWD/app/build/enhance-comparison.wav" \
./gradlew :app:testDebugUnitTest --tests com.callscribe.app.enhance.EnhanceWavToolTest --console=plain
```

The test prints **Enhanced WAV: /absolute/output/path** and refuses to overwrite
either the input or an existing output. Without an input environment variable it
is skipped in the normal suite. Supports mono/stereo PCM16/24/32 and float32 WAV.
The owner will compare against the approved ffmpeg result using the actual call.
**Numerical constraint:** −50 dBFS has peak 0.003162; the specified 30× maximum can
lift it only to ~0.0949 (−20.46 dBFS). Reaching 0.9 requires ~285×, so tests enforce
the 30× bound for that tone and target 0.9 for a tone within the allowed gain range.

```bash
JAVA_HOME="/Applications/Android Studio.app/Contents/jbr/Contents/Home" ./gradlew testDebugUnitTest lint assembleRelease
```

Settings has independent checkboxes for WhatsApp, WhatsApp Business, normal phone calls, Telegram, Google Meet (both supported package names) and Signal. WhatsApp, WhatsApp Business and phone calls are selected initially. Accessibility receives events only from the selected packages, with the filter updated when selection changes. Selecting no apps keeps a restrictive empty-selection filter. Normal calls use Android's protected phone-state broadcast, with action/state validation and sender validation when Android supplies its identity.

**Settings → Recording rules** offers **Record all calls** (the default) or **Record only selected contacts**. **Never record** excludes contacts in both modes and takes priority over **Always record**, which is used in the selected-contact mode. Both lists stay on the phone, encrypted, and survive mode changes. All-calls mode records unidentified callers by default; selected-contact mode waits for a matching identity. Caller labels remain **Unknown caller** when no identity is available.

Add a name/number manually or use **Pick contact**, which launches the system `ACTION_PICK` picker and reads only the selected row without requesting `READ_CONTACTS`. If the optional contacts permission is already granted, **Search phone contacts** also offers a searchable in-app list. Numbers use libphonenumber and normalize to E.164, including `+91`, spaces and a leading `0`. SIM imports match caller names/numbers from the filename and available local metadata. WhatsApp and supported VoIP apps match the contact name shown on the call screen using exact Unicode-normalized, case-insensitive names with repeated whitespace collapsed. If an excluded caller is identified after capture starts, the current recording and its earlier portions are stopped and discarded. Original OEM audio is never modified. Live SIM detection uses optional phone-state access; call-log access adds caller numbers and Settings offers **Enable phone caller matching** separately. App selection and recording import do not require either permission.

Existing blocklists/allowlists migrate to the corresponding new lists. A previously saved **Ask me each time** choice and its timeout/default remain enforced until the owner explicitly selects a new mode; the rules page explains this. Legacy unknown-caller preferences also survive migration. Incoming phone consent never opens the microphone before `OFFHOOK`; missing numbers in later broadcasts retain the earlier identity. Ended/replaced calls invalidate stale actions and timers. The recording service rechecks the live session, current app selection and caller rules before capture, including after an asynchronous Shizuku bind.

**Settings → About** shows the app logo/version, **Made with ❤️ · Built by Electron**, browser links to the public downloads repository, Electron’s GitHub profile and Instagram, bundled open-source notices and **Everything stays on your phone**. **Check for updates** opens the existing updater. The app opens normally without login or email. Review evidence: `ux-review/V2-RULES-ABOUT.md` and `ux-review/v2-rules-*.png`, `ux-review/v2-about.png`.

Other VoIP apps use the audio-source profile saved for WhatsApp; normal phone calls retain their separate source profile.

## Privacy and limitations

Audio stays in app storage until you share or upload it. The ongoing recording notification always reminds you to tell the other person. Android does not provide a universal, unprivileged API for both-sided call audio; results depend on the phone and selected source.

- Android backup, cloud backup and device-transfer backup exclude app data. Cleartext network traffic is disabled.
- Recordings use Jetpack Security `EncryptedFile` with an Android Keystore master key. The AAC muxer writes a private, non-backed-up staging file during capture; finalization encrypts it and removes the staging copy. Shizuku portions are encrypted before normal fallback continues. Interrupted captures are recovered and encrypted by maintenance.
- Recording metadata, note text, transcripts, tokens and caller rules use `EncryptedSharedPreferences`. Legacy private preferences and audio are migrated; key/storage failures never fall back to plaintext storage.
- Upload decrypts into a private temporary cache file, streams it over pinned HTTPS, and deletes it in `finally`, including connection/setup failures. New WorkManager requests contain recording IDs; credentials come from encrypted settings. Worker status updates preserve the latest encrypted audio path and retention state.
- Share decrypts only the chosen recording into the dedicated cache directory exposed by FileProvider. A cleanup request is scheduled after 16 minutes to remove cache files older than 15 minutes; cleanup also runs at startup/daily. Android may delay background work. Upload cache is also swept after interruptions.
- The existing manual source tester deletes clips after playback, stopped/failed playback, failed/interrupted capture and leaving its screen. Review results remain in the current process. The explicitly armed WhatsApp matrix exports described below are retained in public Downloads instead.
- **Delete audio after N days** defaults to **0 (off)**. Background maintenance removes expired audio and keeps the notes/transcript. Sharing and uploading expired audio are blocked.
- `checkPrivateLogging` runs before builds and unit tests, rejects production Log/Timber/print calls, and release shrinking strips Android Log calls as an additional safeguard.

The pairing QR contract is `{"v":1,"host":"192.168.x.x","port":8765,"token":"...","sha256":"AB:CD:..."}`. Only the paired leaf certificate's SHA-256 fingerprint is trusted, including a self-signed certificate; certificate validity is checked. Requests also require the exact paired HTTPS host/port and reject redirects. A changing LAN address can be entered again with the same certificate pin.

## Find a source that works without speaker

### WhatsApp 6-second matrix (v0.1.4 audio test)

Open **Settings → WhatsApp call recording (advanced) → Audio test (during a call)**.
With Accessibility connected and microphone permission granted, choose software gain
**x1 / x2 / x4**, confirm consent, then **Arm next WhatsApp call** before calling.
Both people should speak through the test. Detection starts the foreground test
without opening any screen. It tries **VOICE_RECOGNITION → VOICE_COMMUNICATION → MIC
→ CAMCORDER → UNPROCESSED (only if reported supported)**, each with hints **off,
then on**, for six seconds per setup. Gain stays fixed for that run. x2/x4 apply a
bounded soft limiter after PCM capture and before AAC encoding; x1 is unchanged.

The hints use only `AudioManager.setParameters` with `INCALL_RECORDING_MODE=ON` and
`VOICE_RECORDING_MODE=ON`. They may be ignored by an OEM. Both are set OFF in cleanup,
including partial startup failures and service destruction. A durable marker retries
OFF at app startup after abrupt process death, when Android cannot run `finally`.
Testing never changes audio mode or requests audio focus. **Manual speaker for this
test** is a separate option, off by default, chosen before arming; only that option
requests speaker routing and restores the prior route on exit. Existing auto-speaker
is suppressed during the entire test call without changing its saved preference.

After hangup, return to this screen. Each finalized segment is exported as **AAC LC,
48 kHz, mono m4a** in **Downloads/CallScribe-tests/&lt;timestamp&gt;/**, such as
`01_VOICE_RECOGNITION_hints-off.m4a`. `results.txt` lists every setup, start success
or failure, outcome, gain, RMS/peak and captured duration. A shortened last segment
is marked partial. Playback and **Use this setup** become available after the call;
listen to a clip to the end before choosing it. No volume score chooses for you.
That explicit choice saves source + hints + gain and takes priority for WhatsApp
Accessibility capture. Without a saved setup, the default is the owner's approved
clip 02: **VOICE_RECOGNITION + hints ON + gain x1**, at 48 kHz mono. A source explicitly
saved in the older manual tester also keeps priority with its original hints-off,
gain-x1 behavior. Reading the default does not save an owner choice.

Each ordinary WhatsApp call produces **one microphone m4a**, including the other side
as the microphone hears it, and automatically appears in **Calls** when it ends.
WhatsApp uses this mic path even when a shell helper is enabled, so it never creates
separate shell/continuation files. If an input's first **3 seconds** are digital
silence (**peak == 0**, including no PCM frames), the watchdog releases that input
and advances **VOICE_RECOGNITION → MIC → VOICE_COMMUNICATION**. A saved source starts
first; the watchdog advances from its position in that order (or into the order
after another saved source). It never loops. Any nonzero sample, even ±1, prevents
switching for that input. The same AAC encoder, timestamps and output file continue;
hints are restored before each replacement and reapplied according to the selected
setup. Detection log records each successful silence switch and its destination.

**These test exports are intentionally public and retained**, including after
playback or leaving the screen. They never enter Calls or automatic upload. The app
retains the latest review index across restarts; older folders remain available in
any file manager. Android 8–9 additionally request legacy write permission to the
public Downloads folder; Android 10+ use scoped MediaStore Downloads. Stop/call end
finalizes the current segment, restores hints/speaker and leaves unattempted setups
listed in the report. Ordinary recording stays suppressed until that call ends.

Emulator-only smoke (all device commands explicitly target `emulator-5554`):

```bash
JAVA_HOME="/Applications/Android Studio.app/Contents/jbr/Contents/Home" ./gradlew testDebugUnitTest lint assembleRelease :app:assembleDebug :app:assembleDebugAndroidTest :voipTest:assembleDebug
adb -s emulator-5554 install -r app/build/outputs/apk/debug/app-debug.apk
adb -s emulator-5554 install -r voipTest/build/outputs/apk/debug/voipTest-debug.apk
adb -s emulator-5554 install -r app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk
adb -s emulator-5554 shell am instrument -w -e class com.callscribe.app.WhatsAppAudioMatrixDeviceTest com.callscribe.app.dev.test/androidx.test.runner.AndroidJUnitRunner
```

The test exercises actual call detection, the full matrix, no UI/routing changes,
48 kHz AAC exports, the durable report, playback and explicit setup selection,
the saved hints in ordinary Accessibility capture, and service destruction during
hints-on. A second check reopens the persisted results and plays/selects a sample.
The harness restores settings and disables desktop pairing temporarily for its
ordinary-recording check, so synthetic test audio cannot be sent to a desktop.

### Existing manual source tester

Some phones capture both sides without speaker, especially while CallScribe's accessibility service remains enabled and connected. CallScribe leaves that service connected throughout normal recording and source tests. The test screen shows its actual connection status and a link to Accessibility settings if it is disconnected; it does not disable or rebind the service to switch audio sources. OEM background restrictions can still interrupt it, so allow the background activity described above.

**Test audio sources** compares **VOICE_RECOGNITION**, **VOICE_COMMUNICATION**, **MIC** and **CAMCORDER**. **UNPROCESSED** is included only when `AudioManager.PROPERTY_SUPPORT_AUDIO_SOURCE_UNPROCESSED` reports support. These remain ordinary app audio sources. The optional Shizuku sources below run in a separate ADB shell process. There is no root mode, Magisk module or `su` command.

Opening the test screen turns auto-speaker off and stops any existing recording to free the microphone. Keep Speaker off in WhatsApp or the phone app, confirm **Speaker is off during these tests**, and record four seconds with each source while both people speak. Tests use the production AAC encoder in the microphone foreground service, so they can continue while you switch to the call app. Call detection stays connected without starting a competing recording. Each source has its own **Record 4s**, **Play** and audible/missing result controls. Temporary test clips are never added to the upload queue and are deleted after playback.

Choose **Normal phone call** or **WhatsApp call** before testing. Play a clip to the end before marking **Other side audible** (both people must be audible) or **Other side missing**. If any source works without speaker, CallScribe shows **“Speaker not needed on this phone”**, saves that source for the selected call type and keeps auto-speaker off. If several work, use **Use this source** to choose between them. WhatsApp and WhatsApp Business detection use the WhatsApp choice; phone-state detection uses the normal phone choice. Manual recording uses the call type last selected on the test screen. A reviewed normal source remains preferred for its call type even when Shizuku mode is enabled. Unsupported or failed tests are shown as failures; they are never treated as successful recordings.

Only after every available source has been reviewed as missing the other side or has failed does the screen offer **Enable auto-speaker**, with the privacy note **“Others nearby can hear the call”**. Nothing enables it automatically. Exiting the screen stops an unfinished test and removes test audio. Reviewed results remain available for comparison during the current app process.

## Experimental built-in audio (Lab only)

The retained Android 11+ shell experiment is reachable only through **About →
tap the version seven times → Lab**. It is off by default and absent from setup,
Home and normal recording screens. Use an already configured test connection;
debugging can block banking and payment apps. The pairing foreground component
is disabled unless Lab is explicitly enabled. Normal recording does not need it.

CallScribe discovers `_adb-tls-pairing._tcp` and `_adb-tls-connect._tcp` with
`NsdManager`, using only their ports on `127.0.0.1`. Pairing uses TLS 1.3 with its
exporter bound into BoringSSL-compatible SPAKE2, then authenticated AES-GCM peer
exchange. The RSA key/certificate and pairing metadata are in Keystore-backed
encrypted preferences, excluded from backup. Pairing codes are never persisted
or logged. [Third-party licences](THIRD_PARTY.md) explain the minimal client and
permissive cryptographic dependencies; no GPL/LGPL ADB library is included.

The app bootstraps `com.callscribe.app.selfadb.ShellMain` through `app_process`
using the installed APK as its class path. The helper must have **uid 2000** and
connect back over an authenticated local socket. Both socket peer UIDs and a fresh
32-byte session token are checked. The token is delivered over the encrypted ADB
stream/stdin, never in process arguments or files. App-owned audio descriptors
are passed over the socket; recording paths are not exposed. The helper delegates
to the existing `ShellRecorderService`, `ShellAudioInput`, `ShellAudioContext`
and shared AAC encoder. EOF/app death closes capture and exits the helper.

The built-in mode is the first shell choice, then enabled/authorized Shizuku,
then accessibility-assisted concurrent microphone capture on Android 10+, then
ordinary mic sources. Auto-speaker remains a separate explicit opt-in. Shell
silence/disconnect falls back while preserving finalized audio portions. The
source test screen uses the same shared shell sources and transport.

Inside Lab, Wi-Fi and an existing debugging connection must be available. Status explicitly shows
**Connected**, **Needs Wi-Fi**, or **Needs re-pair** (with intermediate discovery /
connection states). Boot, unlock, package update and Wi-Fi changes trigger
reconnection attempts only when Lab and the transport are enabled. The app cannot enable system debugging switches.
If pairing was forgotten, repeat the notification flow. Until connected, normal
mic recording and optional speaker fallback remain available.

## Experimental Shizuku mode (Lab only; no root)

**Off by default, gated by Lab.** Its provider and saved enable flag are inactive outside Lab. The retained card shows **not installed**, **not running**, **permission needed** or **ready**, with permission/app controls for an existing experimental connection. Shizuku does not enable speaker; the separate speaker setting requires explicit opt-in.

### Existing test connections

The code supports the free, open-source [Shizuku app](https://shizuku.rikka.app/download/) with a running shell server and explicit CallScribe permission. It is retained for isolated testing. Turn Lab off afterward; no normal setup step asks for debugging.

### Android 8–10: start from a PC

On an existing authorized PC test connection, the legacy helper command is:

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

WhatsApp automatic recording uses the single-file Accessibility-assisted microphone path on every device. On vivo/iQOO, its direct VoIP route also makes output-copy capture silent, so shell call-output sources remain skipped in WhatsApp source tests. Speaker fallback remains off unless explicitly enabled. Phone calls retain the shell source order: VOICE_CALL, split telephony, remote submix, then playback capture. A saved shell choice goes first; unsupported choices are skipped. If Shizuku is missing, stopped or not granted, CallScribe immediately uses the normal accessibility-assisted recorder. Shell startup failure or a remote peak at/below 64/32768 (about −54 dBFS) throughout the first five seconds also triggers normal fallback. A loud local mic cannot mask a silent remote stream. If a phone cannot expose the separate VOICE_CALL downlink meter, automatic recording conservatively falls back after five seconds; the test screen explains this so another shell source can be chosen.

Normal phone fallback tries the saved ordinary source, then voice recognition, voice communication, mic, camcorder and supported unprocessed, without duplicates. **Recording details** show the actual source and fallback reason. For phone calls, when capture falls back after it has started, the shell portion and normal continuation are saved separately to preserve any captured audio despite their different AAC formats; an unfinalized shell portion is marked failed. A later Shizuku disconnection also triggers fallback. WhatsApp microphone source switches keep one output file as described above. Speaker is never enabled by fallback unless its independent setting was explicitly enabled.

Android and OEM policies can reject or silence even shell audio, particularly VoIP audio on older Android releases. Build/unit tests cannot establish that a specific phone captures both sides: compare and listen during an actual call. Sources are remembered separately for phone and WhatsApp calls; test clips and review state are held separately for each call type during the current app process.

### Implementation references

[Shizuku API](https://github.com/RikkaApps/Shizuku-API) and [scrcpy](https://github.com/Genymobile/scrcpy) are Apache-2.0 projects. Dependencies use Shizuku API/provider **13.1.5** (latest stable on Maven Central when implemented). [ShizuCallRecorder](https://github.com/kitsumed/ShizuCallRecorder) was consulted for the conceptual cellular uplink/downlink approach only; it is GPL-3.0, and no source code from it was copied into this app.

## Auto-enable speaker mode

**Off by default, opt-in only. Others nearby can hear the call when Speaker is on.** Enable it explicitly in Settings, or through the test screen's suggestion after testing all sources. Both the accessibility layer and recording service check the saved setting before requesting speaker, including when an intent requests it. Private audio-source tests veto speaker requests even if an old intent contains an enabled flag.

When **Auto-enable speaker mode** is on, CallScribe first looks for WhatsApp's own Speaker control on the active ongoing-call screen, for both WhatsApp and WhatsApp Business. Accessibility call detection must be enabled. English and Hindi labels are supported. It clicks the control or its nearest clickable parent at most once per detected call, and leaves an already checked, selected or labelled-on speaker alone. If the control loads late, it checks again at one-second intervals for about five seconds. Notifications or switching to another app do not reset the per-call click guard.

If the accessibility attempt does not confirm a click or find the speaker already on, CallScribe also requests the built-in speaker through `AudioManager.setCommunicationDevice` on Android 12 and later, or `isSpeakerphoneOn` on older versions. The app declares `MODIFY_AUDIO_SETTINGS` for this fallback. Its routing request is cleared when recording stops or the recording service is destroyed. Android can still ignore a routing request for another app's call.

Until accessibility confirms the speaker control, the recording notification says: **"Recording. Remember to tell the other person. Tap Speaker in WhatsApp to capture both sides."** Tap Speaker manually in WhatsApp if needed. After confirmation, the notification returns to the consent reminder. With the setting off, CallScribe does not click Speaker, request speaker routing or show the Speaker reminder. Turning it off during recording cancels pending accessibility retries and clears CallScribe's fallback routing request. A Speaker toggle already enabled inside WhatsApp remains under your control; switch it off there if needed.

## Release builds and signing

### App updates

**Settings → Updates** shows the installed/latest version, the first three nonempty
release-note lines and **Check now**. **Auto-check for updates** defaults on. A unique
WorkManager job checks `akash-electron/CallScribe-releases` once per 24 hours on any connected
network; the last attempted request is persisted, including failures. Manual checks
also work with automatic checks off. `test-N` builds only offer stable updates after
a manual check. **Update now** is an explicit action; it can use mobile data. It
downloads, verifies and then opens the Android install confirmation by itself.

The updater requires `CallScribe-Android.apk` and `SHA256SUMS.txt` from the same
complete stable release, HTTPS on `github.com` / `objects.githubusercontent.com`
at every download hop, and at most 200 MiB of APK data. It verifies SHA-256, the APK
package name and the exact current signer set with PackageManager (signing-certificate
API on Android 9+, legacy signature API on Android 8). It checks again before handing
the file to PackageInstaller, refuses version-code downgrades and explicitly requires
system user confirmation. The **Update ready · tap to install** notification and
Settings both open the installer; allow **Install unknown apps** for CallScribe if
Android asks. Denied notification permission leaves the Settings action available.

Checks, downloads and installation defer while the recording service, an audio test
or a phone/VoIP call is active. A call/recording start abandons a pending installation
session and schedules a fresh ready notification after the call. A deferred installer
never opens itself. Other redirect hosts are deliberately refused, even if a future
GitHub download uses them; the allowlist follows `FIX-V014-UPDATE.md` exactly.

`UpdateDeviceTest` uses **emulator-5554 only** with the separately installed debug app.
It captures Settings, verifies a real signed APK and checks PackageInstaller consent
and pending-session cancellation. It never confirms installation or clears app data.
After building `assembleDebug :app:assembleDebugAndroidTest`, run
`python3 scripts/verify_v014_update.py`. It temporarily allows installation for the
emulator debug app, restores the app-op afterwards, and saves
`ux-review/v014-update.png` and `ux-review/v014-update-installer.png`.

From `android/`, run `./gradlew assembleRelease testDebugUnitTest`. Without signing
credentials this produces an **unsigned** release APK. Release minification and
resource shrinking are temporarily disabled because of the startup crash tracked in
[`R8-TODO.md`](R8-TODO.md); the build still works locally without making a keystore.
`./gradlew packageReleaseApk` also copies the APK to
`app/build/outputs/releases/CallScribe-Android.apk`. An unsigned APK needs signing
before installation; use `assembleDebug` for an installable local debug build.

To create a release identity explicitly, run `bash scripts/make_keystore.sh` once.
It prompts via `keytool`, defaults to `~/CallScribe-keys/CallScribe-release.jks`,
rejects paths inside the repository (including symlink targets), and refuses to
overwrite an existing file. **Back up the key and password; every future update
must use this same key.** Never commit a key or credentials.

The helper checks `keytool -help` and uses the first working tool in this order:
`$JAVA_HOME/bin/keytool`, Android Studio's bundled JDK at
`/Applications/Android Studio.app/Contents/jbr/Contents/Home/bin/keytool`, Homebrew
OpenJDK at `/opt/homebrew/opt/openjdk/bin/keytool` then
`/usr/local/opt/openjdk/bin/keytool`, the JDK returned by
`/usr/libexec/java_home -v '17+'`, then `keytool` on `PATH`. This skips macOS's
`/usr/bin/keytool` shim when no system Java runtime is installed. If none works,
install a JDK 17 or newer (for example, `brew install openjdk`) or Android Studio,
or set `JAVA_HOME` to an existing JDK; the helper exits with an install hint before
creating any directories or a keystore.

Signed local builds read `CALLSCRIBE_KEYSTORE_PATH`, `CALLSCRIBE_KEYSTORE_PASSWORD`,
`CALLSCRIBE_KEY_ALIAS` and `CALLSCRIBE_KEY_PASSWORD` from the environment. Alternatively,
create this owner-only file outside git at `~/CallScribe-keys/keystore.properties`:

```properties
storeFile=CallScribe-release.jks
storePassword=YOUR_PRIVATE_PASSWORD
keyAlias=callscribe
keyPassword=YOUR_PRIVATE_PASSWORD
```

The relative path resolves beside that properties file. Use `chmod 600` on it;
`CALLSCRIBE_KEYSTORE_PROPERTIES` can select another external properties file.
Environment values override matching properties. A supplied but incomplete signing
configuration fails with an explanation; it cannot silently produce an unsigned release.
Keystore and properties paths inside the repository are rejected.

For future GitHub releases, a maintainer must manually add these Actions secrets:

- `CALLSCRIBE_KEYSTORE_BASE64`: base64 of the whole existing keystore.
- `CALLSCRIBE_KEYSTORE_PASSWORD`: its store password.
- `CALLSCRIBE_KEY_ALIAS`: `callscribe` with the helper's default.
- `CALLSCRIBE_KEY_PASSWORD`: its key password (same as store password for PKCS12).

The helper prints setup instructions but never sets secrets. Gradle also accepts
`CALLSCRIBE_KEYSTORE_BASE64` directly and decodes it into an owner-only OS temp file,
outside the repository. The release job uses `--no-daemon`, so that file is removed
when its JVM exits. It sets `CALLSCRIBE_REQUIRE_SIGNING=true` and verifies the APK
signature before upload: missing secrets fail publishing, while local builds can
remain unsigned. `CALLSCRIBE_VERSION_CODE`/`CALLSCRIBE_VERSION_NAME` override defaults;
the tag workflow uses the increasing run number and tag name for update versions.

Keep rules preserve the Shizuku API, reflected UserService and AIDL interface,
persisted WorkManager worker constructors, encrypted-storage classes and
libphonenumber metadata lookup names. Compose supplies its own consumer rules.

## Security validation

Run `./gradlew assembleDebug testDebugUnitTest lintDebug` for compilation, APK generation, pure Kotlin regression tests and Android lint. Tests cover detection for every supported VoIP package, number formats, every rule mode/unknown-caller combination, phone/consent lifetimes, timeout defaults, stale actions, retention, test-clip deletion, pairing validation and real X.509 pin/hostname checks. Device calls, OEM background restrictions, contact/QR permission flows and end-to-end desktop pairing still need a physical-device check.

The 2026-12-10 dependency review ran Gradle dependency reports for app and unit-test runtime classpaths and a free OSV Maven advisory scan: **151 resolved package versions, 0 known advisory findings**. AndroidX, Kotlin, libphonenumber, ZXing and Shizuku versions were checked against the stable Maven metadata. Coroutines is **1.11.0**, Jetpack Security's Tink dependency is constrained to **1.24.0**, and the JVM JSON test dependency is **20260814**. An offline OWASP dependency-check installation/database was unavailable. Generated dependency inventory/advisory results are in `build/dependency-report.txt`, `build/dependency-unit-test-report.txt` and `build/dependency-audit.json`; these are build artifacts, not a guarantee against future advisories.
