# UI-7 settings and right drawer

Implements `UI-7-SETTINGS-DRAWER.md` over the intentional, uncommitted payment-safe changes.

## Settings

The root is a grouped list of icon/title/current-summary/chevron rows. Appearance,
Language, Phone calls, WhatsApp recording, Recording rules, Notifications, Updates,
Privacy, Summary & sync and About each have a dedicated destination with the existing
navigation slide/back transitions. Settings and the drawer use one destination catalog.

`SettingsScaffold`, `SettingsSection`, `SettingsRow`, `SettingsToggle` and
`SettingsRadio` provide the shared page layout and controls. Existing rules, About,
update, diagnostics and audio/Lab sub-pages use that layout too.

Existing controls remain available:

- Phone calls: recorder import and older-import action, status, caller matching,
  setup wizard and background/battery help.
- WhatsApp: Accessibility status/settings, payment pause and optional reminder,
  payment-app help, notification-listener access, smart enhancement, speaker setting,
  source/matrix testing and diagnostics.
- Recording rules: all six app choices, recording modes and contact lists.
- Summary & sync: QR/manual desktop pairing, including certificate fingerprint.
- Privacy: encrypted-storage explanation and the existing audio-retention setting.
- Updates: actual build version, latest release, release notes, progress/status,
  manual check, automatic checks and download/install controls.
- About: links, news, licences, private diagnostics and the existing seven-tap Lab gate.

Notifications groups recording, saved-call, update and news switches. Saved-call
and update choices persist and suppress/cancel only their optional alerts; news
keeps its existing preference. Android owns the recording foreground-service
channel: that switch displays the actual system state and opens the channel's
system settings. Recording retains its required foreground notification.

## Drawer and accessibility

The right app-bar profile button and an inward swipe open the drawer from the
right. The modal scrim, close button, Back and outward swipe dismiss it. Selecting
a destination closes the drawer before navigating. The same theme-aware E drawn
in code appears in the Electron profile. Follow opens the GitHub profile; Star and
Instagram use the existing public URLs. CallScribe, maker/about text and the actual
`BuildConfig.VERSION_NAME` follow the profile. Social actions and the requested
credit appear in the footer.

Only the middle 200 dp of the right edge is excluded from Android's Back gesture
to make the requested swipe work. The remainder and the entire left edge retain
system Back. Pointer observation does not place a touch-blocking overlay over rows.

English/Hindi strings, semantic theme colors, minimum 48 dp targets, scrolling and
reduced motion are supported. At large font scales, app-bar titles and the Electron
name get naturally measured full-width lines. Row summaries wrap at large text sizes.
Secondary text contrast is 6.91:1 in Light and 11.31:1 in Dark; icon-tile contrast is
5.46:1 and 6.99:1 respectively.

The default local build has `versionName = 1.0` (`1.0-dev` in debug), so these
are the versions shown in the captures. The implementation does not hardcode the
specification's example version `0.1.4` or change the existing version configuration.

The payment pause implementation, limited Accessibility service, Quick Settings
tile, notification actions and Lab guards are retained. No normal Settings or
drawer destination exposes Lab, Shizuku or wireless pairing.

## Reproduce

```sh
JAVA_HOME="/Applications/Android Studio.app/Contents/jbr/Contents/Home" \
  ./gradlew testDebugUnitTest lint assembleRelease

# Install debug app and androidTest APK on an explicitly selected emulator, then:
adb -s emulator-5554 shell am instrument -w -r \
  -e class com.callscribe.app.SettingsDrawerDeviceTest \
  com.callscribe.app.dev.test/androidx.test.runner.AndroidJUnitRunner
python3 -m venv build/ui7-review-venv
build/ui7-review-venv/bin/pip install Pillow
build/ui7-review-venv/bin/python scripts/collect_settings_review.py --serial emulator-5554

# A local emulator-only signed copy of the unsigned release:
python3 scripts/smoke_release.py build/ui7-release-emulator.apk \
  --serial emulator-5554 --output-dir build/ui7-release-smoke
```

The smoke script now reopens setup through Settings → Phone calls and exercises
the row-only Settings root, dedicated screens and drawer navigation without clearing
application data. Device tests and the collection script refuse physical devices.

## Evidence

Required JBR Gradle checks pass: **389 unit tests, 388 passed, one optional test
skipped, zero failures/errors**; lint has **zero errors and 167 warnings**. Debug,
instrumentation and unsigned release APKs build successfully.

`SettingsDrawerDeviceTest` passes the real light/dark routes and screenshots,
right-edge opening, Back/scrim dismissal, Hindi at 200% text and 375 dp width,
landscape, reduced motion and a drawer-to-News route (94.454 seconds).

The release smoke passes cold launch, immediate English/Hindi switching, optional
setup, Calls sections, the flat settings root, dedicated Appearance/Phone/WhatsApp
screens and drawer selection on the isolated emulator. The tested APK is a separate
locally signed copy: all **647 non-signature ZIP entries** match the unsigned
release. No production signing configuration or credentials were changed.

Required screenshots: `../ux-review/v2c-{settings-root,appearance,phone-calls,whatsapp,updates,drawer}-{light,dark}.png`.
Frame sheet: `../ux-review/v2c-preview.png`. Additional captures cover Notifications,
Privacy, Summary, payment controls and Hindi at 200% text in portrait/landscape.

Build/unit/lint results: `../build/ui7-checks.log`, `../build/ui7-check-results.json`.
Final required checks: `../build/ui7-final-checks.log`.
Emulator results: `../build/ui7-device.log`.
Theme/flow regressions: `../build/ui7-regression-device.log`.
Release smoke: `../build/ui7-release-smoke.log` and `../build/ui7-release-smoke/`.
Repeated smoke with preserved app data: `../build/ui7-release-repeat-smoke.log`.
Unsigned/emulator-copy identity: `../build/ui7-release-identity.json`.

All work is under `android/`; earlier uncommitted changes are retained. The existing
emulator-5556 app has a different signing certificate, so it was preserved and a
separate UI-7 AVD was created under `android/build/ui7-avds` on emulator-5554.
No physical phone, commit or push was used.

An unrelated `TODO.md` edit appeared during validation alongside the pre-existing
`.gitignore` change. Both were left intact; no edits outside `android/` were made
for this task.
