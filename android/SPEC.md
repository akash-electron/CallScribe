# SPEC: CallScribe Android

Personal-use Android app, sideloaded, not for the Play Store. It must install and work on every Android phone the user might have, any brand. Kotlin, Jetpack Compose, minSdk 26, targetSdk 34, Gradle wrapper included.

- Records WhatsApp (com.whatsapp and com.whatsapp.w4b) voice and video calls and normal phone calls.
- Call detection: an AccessibilityService watching WhatsApp window changes for the ongoing-call screen, plus READ_PHONE_STATE for normal calls. Auto start and stop. Manual record button as a fallback.
- Recording: foreground service (type microphone) with AudioRecord. Audio source configurable, tried in order VOICE_RECOGNITION, VOICE_COMMUNICATION, MIC, and VOICE_CALL only if permitted (rooted). Keeping the accessibility service active during recording is what lets many phones capture both sides. A "Test audio source" screen records a short test with each source and plays it back so the user picks the best one for their phone, and the app remembers it. If no source captures the other side, the app tells the user to use speaker mode, which works on every phone, and can auto-enable speakerphone during WhatsApp calls (setting).
- Handle brand quirks: battery-optimisation exemption, autostart guidance for Xiaomi, Oppo, Vivo, Realme, OnePlus and Samsung.
- Save AAC .m4a in app storage. Notification at start: "Recording. Remember to tell the other person."
- Send for summary: settings field for the desktop address (e.g. 192.168.1.5:8765) and token. Upload with WorkManager when on Wi-Fi, retry on failure, then poll GET /notes/ID and show the summary and transcript in the app. Share button to send audio anywhere (e.g. Google Drive).
- Screens: recordings list (status: recorded, uploading, summarized), note detail (summary and transcript), settings, onboarding for accessibility, mic, notification and phone permissions plus battery exemption.
- Build a debug APK with ./gradlew assembleDebug. README with install steps (allow install from unknown sources, enable the accessibility service).

Desktop API it talks to (CallScribe Desktop): POST /upload (multipart field "file", optional header "X-CallScribe-Token") returns JSON with "id"; GET /notes/{id} returns 202 while processing and 200 with markdown when ready; GET /health.

## Build environment notes (this Mac)
- JDK: JAVA_HOME="/Applications/Android Studio.app/Contents/jbr/Contents/Home" (OpenJDK 25). Pick Gradle/AGP/Kotlin versions that run on JDK 25.
- Android SDK: ANDROID_HOME=$HOME/Library/Android/sdk. Installed platforms: android-35, android-36, android-37.0 (NOT 34). Build-tools 36.0.0. So compileSdk 35 or 36, targetSdk 34. Write local.properties with sdk.dir.
- Add JUnit unit tests for pure logic (call-screen detection matching, audio source fallback order, URL building) and make ./gradlew testDebugUnitTest pass.
