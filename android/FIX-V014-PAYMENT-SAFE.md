# v0.1.4 (Android, TOP PRIORITY): CallScribe must never break payment/banking apps

The owner reports that payment apps (e.g. Snapmint) do not open or payments fail on his phone. Fintech/banking SDKs refuse to run when:
(a) Developer options / USB debugging / Wireless debugging are on, or
(b) a third-party Accessibility service is enabled.

CallScribe must never require (a), and must make (b) painless. We must NOT try to hide or spoof these states from other apps; that is evasion. Instead we give the user clean, fast control.

## Do
1. No Developer options, ever, for normal users.
   - Remove Shizuku / Wireless-debugging pairing / ADB helper flows from the normal UI, setup, Home cards and notifications. Keep the code behind a hidden "Lab" flag that is OFF by default, not reachable from setup, and only reachable via 7 taps on the version in About.
   - Remove the related wireless-debugging foreground service declaration from the manifest if it is only for that flow (gate it if removal breaks tests). Any copy telling users to enable Developer options must go.
2. Developer options warning (honest helper): if Settings.Global DEVELOPMENT_SETTINGS_ENABLED or ADB_ENABLED (or adb_wifi_enabled) is on, Home shows a dismissible info card: "Developer options are on. Some banking and payment apps refuse to work while they're on. CallScribe doesn't need them." It has an "Open Developer options" button (Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS) so the user can turn them off at the top switch. Use read-only checks.
3. Payment-safe WhatsApp recording (Accessibility).
   - Keep the service config narrow (already limited to WhatsApp/dialers; verify canRetrieveWindowContent is used only for those packages and the minimal eventTypes). Make sure android:isAccessibilityTool is NOT set to true.
   - Add "Pause for payments":
     - a persistent-notification action and a Quick Settings tile "WhatsApp recording" that calls AccessibilityService.disableSelf() (API 24+). This fully turns the service off, so payment apps see it off.
     - Then show a notification "WhatsApp recording paused. Tap to turn back on" which deep-links straight to the Accessibility settings (and to CallScribe's entry where the OEM supports it).
     - Show a Home card with the same.
   - Add "Payment apps" help (Settings → WhatsApp recording): a short explanation and the steps above, in English and Hindi.
   - Optional "Remind me to turn it back on" after X minutes (default 10), via WorkManager and a notification. Never auto-enable; Android doesn't allow it, and we don't try.
4. Setup copy: in the WhatsApp step, add one line "Some payment apps don't open while this is on, so you can pause it in one tap." The SIM-call path stays Accessibility-free.
5. Tests:
   - unit tests for the dev-options card logic;
   - a Robolectric test that disableSelf is called and the reminder is scheduled;
   - assert no setup/Home string mentions Developer options or Wireless debugging except the warning card.
   Run testDebugUnitTest, lint, assembleRelease (JAVA_HOME=/Applications/Android Studio.app/Contents/jbr/Contents/Home), and smoke_release.py on emulator-5554.

Constraints: turn limit (100), so be focused. android/ only (not spike-passthrough, not web/). No physical phone. Do not commit or push.
