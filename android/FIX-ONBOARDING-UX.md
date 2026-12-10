# Android onboarding and permissions redesign (owner feedback, live iteration)

Owner (vivo I2221, Android 16) says the phone app UX is bad: it says "go there and give access", and after granting it the app never shows "access granted". Findings from v0.1.1 on an emulator (screenshots in android/ux-review/, not committed):
- Step 2 "Permissions" is a wall of text + 3 buttons ("Allow permissions", "Enable call detection", "Open App info") and plain text rows "Microphone: Not granted".
- Runtime permissions do refresh on resume, but **Accessibility (call detection) status is not shown at all**, so after enabling it in Settings nothing confirms it. Same for restricted settings, battery optimization, autostart, Shizuku.
- No sense of what is required vs optional, and no progress.

Build:
1. ONE clear checklist screen (after language) with a card per item, each with an icon, one-line why, a live status chip (✓ Granted, green / Needed, amber / Optional, grey) and a single "Grant"/"Open settings" button:
   Required: Microphone, Phone state, Notifications (Android 13+), Call detection (Accessibility service enabled, checked via AccessibilityManager/Settings.Secure enabled_accessibility_services), Battery: unrestricted (PowerManager.isIgnoringBatteryOptimizations, request via ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS with fallback).
   Optional: Caller ID/Contacts, Autostart / background (vivo/iQOO, Xiaomi, Oppo/Realme, Samsung deep links with fallbacks to app details; mark "Done" by user confirmation since it cannot be read), Shizuku (installed / running / permission granted), Pair with desktop.
   Android 13+: when Accessibility is blocked for a sideloaded app, show the "Restricted setting" helper inline on the Accessibility card (Open App info → ⋮ → Allow restricted settings), with a short step list.
2. Live re-check: re-evaluate every status in onResume via a lifecycle observer (LifecycleEventEffect/ON_RESUME) and also listen for AccessibilityManager state changes, so a chip flips to Granted the moment the user returns. Animate the change and show a small snackbar "Microphone granted ✓".
3. Every button opens the exact screen: runtime permission dialog (or app details if permanently denied), accessibility settings (try to highlight CallScribe's service), battery optimization request, vendor autostart screens. Under the button, a 1-2 line hint of what to tap there. All text in English and Hindi (values-hi).
4. Header: app name + progress "4 of 6 required done" with a progress bar. Big "Continue" button enabled only when required items are done; "Set up later" small text link. Last step: "Test recording" (records 5 s from the mic, shows a level bar and plays back).
5. Look: Material 3, clean cards, 16/24 dp spacing, 48 dp+ touch targets, dark and light mode, dynamic color off (use the app's teal brand), no walls of text. Move "Copy diagnostics" into an overflow menu.
6. Debug builds must install next to the release app: debug buildType `applicationIdSuffix = ".dev"`, `versionNameSuffix = "-dev"`, app label "CallScribe Dev" (resValue). Do not change the release applicationId.
7. Keep existing tests passing, add unit tests for the status model (required/optional, counts, Continue enabled logic).

Constraints: ONLY edit android/app/src/main/java/**, android/app/src/main/res/values*/strings.xml, layouts/themes if needed, android/app/build.gradle.kts (debug buildType only) and android/app/src/test/**. Another run is editing launcher icons (res/mipmap*, res/drawable* icon files, assets/): do not touch those. Do not touch desktop/ or workflows. Do not install on the physical phone; emulator-5554 is fine. Do not commit or push. Done when testDebugUnitTest, lint and assembleDebug pass.
