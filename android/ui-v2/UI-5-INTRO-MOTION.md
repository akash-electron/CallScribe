# UI v2 (Android run 5): intro redo + tap animations (the owner's feedback)

The owner watched the intro and wants these changes.

## 1. Theme sync (main complaint)
The intro must fully follow the app theme: dark mode → dark from the very first frame, light → light.
Right now the pieces draw in white and then the scene flips to black, so the colours don't match. Use theme tokens for every intro colour: background, particles, glow, the E, the ring and the shine. The system splash (SplashScreen API) background must match the theme too, so there is no white/black flash between the splash and the intro.

## 2. New sequence, in this order
1. Three glowing particles appear and orbit around the centre in a circle, a couple of turns, spiralling inward.
2. They converge and morph into the "E".
3. The E's colour transitions to its final colour: a gentle accent-to-ink transition (light) or accent-to-cream (dark).
4. A shine sweeps in around where the outer circle will be.
5. The outer circle (and the orbit ring with its dot) draws on, following the shine.
6. The background settles into the theme's final colour (dark → near-black, light → near-white) and the logo badge matches; nothing changes abruptly.
7. A smooth transition into the app (shared scale/fade into the top-bar logo if feasible, otherwise fade + slide).

## Timing
- First launch ever: the full, richer version, about 2.6 s (slower orbit, extra glow).
- Later cold starts: a short version, about 1.2 s.
- Tap anywhere skips. Respect "Remove animations" by showing a static logo for 300 ms.

## 3. Tap / navigation animations everywhere
Nothing should "just appear" on tap:
- Screens: slide + fade (keep the existing NavHost transitions and make sure every route uses them, including setup steps, call detail, rules, About, News, Settings sub-screens).
- Dialogs and bottom sheets: scale + fade in.
- Expanding cards and sections: animateContentSize.
- List items: staggered fade-in on first show.
- Buttons and chips: a press-scale ripple.
- Search fields: open with an expand animation.
- Tab switches (Phone / WhatsApp): sliding indicator + crossfade.
Keep the durations at 200–300 ms with emphasized easing.

## Checks
- Record the intro on emulator-5554 in BOTH light and dark, first-launch and repeat-launch variants: android/ux-review/v2b-intro-{light,dark}-{first,repeat}.mp4 (adb screenrecord).
- Also a contact sheet PNG of frames for each: v2b-intro-*-frames.png.
- A short recording of navigating Home → Calls → detail → back → Settings → About: v2b-nav.mp4.
- Run testDebugUnitTest, lint, assembleRelease (JAVA_HOME=/Applications/Android Studio.app/Contents/jbr/Contents/Home), and smoke_release.py.

Constraints: turn limit (100), so be focused. android/ only (not spike-passthrough). No physical phone. Do not commit or push.
