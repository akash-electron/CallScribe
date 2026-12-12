# Web intro: port the Android intro animation for the owner's website

The owner loves the Android intro (android/app/src/main/java/com/callscribe/app/ui/IntroScreen.kt + IntroGeometry.kt) and wants the same animation on a website.

## Build `web/intro/` (no framework, no build step, free/OSS only)
- `electron-intro.js`: one dependency-free ES module that renders the SAME animation on a `<canvas>` with the same geometry, timings and easing as the Kotlin code:
  1. Seven particles spiral in.
  2. They merge into the E.
  3. The E's colour settles.
  4. The shine sweeps.
  5. The ring, orbit and dot draw on.
  6. The circle expands into a full-viewport rectangle.
  Port the math from IntroGeometry.kt directly.
  - API: `ElectronIntro.mount(element, { theme: 'auto'|'light'|'dark', variant: 'full'|'short', loop: false, onDone })`, returning `{ play(), skip(), destroy() }`.
  - `auto` follows `prefers-color-scheme` live. Dark: black background, white logo. Light: white background, black logo. Accent only as a subtle glow, as in the app.
  - Respect `prefers-reduced-motion` with a static logo.
  - Use devicePixelRatio for crisp rendering, ResizeObserver, 60 fps via requestAnimationFrame, and pause when the tab is hidden.
- `index.html`: a demo page using it full-screen as a site loader that fades into placeholder content. Add a toggle for light/dark/auto, a replay button, and full/short.
- `embed.html`: a minimal, copy-paste snippet example for any site (a splash overlay that removes itself on done).
- `README.md`: how to drop it into a site (plain HTML, React/Next.js usage example, Webflow/WordPress via a script tag), options, file sizes.
- Exports for social media / non-JS use, rendered headlessly with Playwright from the same JS:
  - `exports/electron-intro-{dark,light}-1080x1080.mp4` and `-1920x1080.mp4` and `-1080x1920.mp4`;
  - `.webm` for each;
  - a `.gif` preview (≤ 3 MB) for dark and light.
  - Use ffmpeg if installed (check `which ffmpeg`); otherwise WebM only via MediaRecorder and say so.
- Keep the total JS ≤ 15 KB minified-equivalent, with no external assets. The logo must be drawn in code from the same paths as the app, not a PNG.

## Checks
- Playwright screenshots of key frames in light and dark → web/intro/review/*.png.
- A frame-sheet comparison against android/ux-review/v2b-intro-*-frames.png → web/intro/review/compare-{dark,light}.png.
- Note any differences in web/intro/review/NOTES.md.

Constraints: turn limit (100), so be focused. Only touch web/. Do not commit or push. Do not publish anything.
