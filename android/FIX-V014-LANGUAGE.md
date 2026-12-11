# v0.1.4 (Android run 9): the App language picker does not select (owner's vivo, Android 16)

The owner reports that "App language" shows English / हिन्दी, but tapping does not select anything, both in setup and in Settings.
- Investigate: the per-app locale via AppCompatDelegate.setApplicationLocales / LocaleManager (API 33+), locales_config.xml, android:localeConfig in the manifest, AppCompat's autoStoreLocales service, and Compose recomposition and selected state after the change.
- Note: CI smoke taps the language on an API 34 emulator and it "works", but on the real Android 16 phone it does not. Check Activity recreation, a stored preference that overrides the system per-app locale, and a radio/selected state bound to a stale value.
- Also make the system "App languages" setting (Settings → Apps → CallScribe → Language) work, and stay in sync.
- Fix it so the tap changes the language immediately, persists across restarts, and the selected option is shown.
- Add a unit test or UI test (Robolectric with @ConscryptMode(OFF)) for the selection state and persistence. Verify on emulator-5554 for API 34 and, if available, an Android 16 image. Run testDebugUnitTest, lint, assembleRelease (JAVA_HOME=/Applications/Android Studio.app/Contents/jbr/Contents/Home).

Constraints: there is a turn limit, so be focused. android/ only, but NOT android/spike-passthrough/. No physical phone. Do not commit or push.
