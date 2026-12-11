# UI v2 (Android run 1 of 3): calm theme, motion, intro animation

Owner's vision (translated): "Make the UI lovely: light, fast, smooth. Calm colours, easy on the eyes day and night, like Claude's style. Screens slide properly when they change. People should look at it and feel happy."

## Theme
- A new design system in Compose Material 3: warm, calm, low-glare palettes for LIGHT and DARK. Follow the system setting by default, with an option in Settings: System / Light / Dark.
  - Light: warm off-white paper (around #FAF9F5), soft sand surfaces, ink text around #2B2A27, and a muted terracotta/clay accent (around #C96442) used sparingly.
  - Dark: warm charcoal (around #1F1E1C / #262624 surfaces), soft cream text, the same clay accent slightly lighter.
  - Do NOT use any third-party logo or brand assets; just a warm, calm palette.
- WCAG AA contrast for all text. Rounded 16–20 dp cards, generous spacing, one type scale.
- Motion:
  - shared slide + fade transitions between screens (NavHost enter/exit/popEnter/popExit, about 250 ms, with an emphasized easing);
  - list item fade-in;
  - press feedback.
  Respect the system "Remove animations" setting.

## Intro / splash animation (first launch and every cold start, ≤ 1.8 s, skippable by tap)
- Use the app's own logo (assets/logo-512.png: a white "E" with an orbit ring and a dot, inside a circle on black). Recreate it as a vector (ImageVector / AnimatedVectorDrawable) from the PNG shape. It is our own logo.
- Sequence:
  1. Soft glowing bubbles drift in from the edges.
  2. They merge in the centre (metaball-like blend) and morph into the "E".
  3. The orbit ring draws on, the dot travels along it.
  4. The outer circle gets a strong shine sweep (light sweeping around the circle stroke).
  5. Fade into the app.
- Must be smooth at 60fps on a mid-range phone: Canvas/Compose animation, no video, no Lottie dependency, no heavy assets.
- Android 12+ SplashScreen API for the system splash, then this Compose intro.

## Checks
Run testDebugUnitTest, lint, assembleRelease (JAVA_HOME=/Applications/Android Studio.app/Contents/jbr/Contents/Home). Screenshots on emulator-5554 in light and dark → android/ux-review/v2-theme-*.png, plus a short screen recording of the intro (adb screenrecord, ≤ 5 s) → android/ux-review/v2-intro.mp4. Update android/scripts/smoke_release.py so it taps through or skips the intro.
Constraints: turn limit, so be focused. android/ only (not spike-passthrough). No physical phone. Do not commit or push.
