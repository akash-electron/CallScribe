# Web intro review

The renderer is a direct port of the current Android sources. All work for this
task is under `web/`; the Android references are read-only. Nothing was
committed, pushed, published or posted.

## What is preserved

- Exactly seven particles, the 2.25-turn trajectory, 196 ± 9 radii, phase
  boundaries, particle sizes, five full-variant trail samples, and glow alpha.
- The four original traced paths, 96 equally spaced letter perimeter samples,
  26-unit round morph origin, ring radius/stroke, orbit stroke and settling dot.
- `introPhase`, `introSmooth`, `introParticleAngle`, `introParticlePosition` and
  `introContainer` math, including full viewport expansion in landscape.
- Full: 2,600 ms; short: 1,200 ms with choreography progress divided by 0.88;
  final handoff: 250 ms with smoothstep and a 12 CSS px lift; skip: 200 ms.
- Black/white backgrounds and inverse ink, with clay only in the faint shine:
  `#E69B7D` dark, `#C96442` light, both at 0.16 alpha in the sweep gradient.
- A static, final logo for 300 ms under reduced motion. The web also follows
  both media preferences live and stops looping under reduced motion.

## Review artifacts

- `{dark,light}-{particles,converge,morph,shine,orbit,complete}.png`: headless
  Playwright screenshots at choreography progress 0.12, 0.46, 0.58, 0.72, 0.80
  and 0.90 respectively, in the full variant.
- `{dark,light}-reduced-motion.png`: the static final logo.
- `web-{dark,light}-{full,short}-frames.png`: 4 × 4 frame sheets, each sampled
  uniformly at `i × duration / 16`, `i = 0…15`.
- `compare-{dark,light}.png`: the **actual supplied Android sheets** on the left
  and web sheets on the right. Full/first is the upper pair; short/repeat is the
  lower pair. These are side-by-side visual comparisons, not synchronized
  pixel-error claims.
- `demo-light-mobile.png`, `demo-dark-landscape.png`: demo after its handoff.
- `checks.json`, `geometry-checks.json`, `sizes.json`: reproducible check and
  budget evidence. `exports/manifest.json` records all encoded media dimensions,
  durations, formats and file sizes.

## Differences and their reasons

1. **Native chrome / first frame.** Android sheets include the OS status bar,
   navigation gesture area, native launch splash and skip hint, and sometimes
   the underlying CallScribe home screen. The web renderer owns only its canvas;
   demo/embed provide accessible DOM skip controls and placeholder site content.
   The screenshot/export fixture has no chrome or skip text.
2. **Reference timing.** The supplied recordings include process startup and
   platform splash frames, and the light/dark sheets do not start on the same
   choreography frame. Web sheets start exactly at the public API's first frame
   and sample uniformly. Compare progression and geometry, not corresponding
   frame indices as if they were simultaneous.
3. **Ink settlement.** The older `V2B-INTRO-MOTION.md` prose mentions three
   clay particles and a clay-to-ink letter transition. The current Kotlin code
   and actual supplied sheets use seven ink particles and an ink letter. The
   port follows those sources: the E/foot settle through the same opacity/morph
   phases; no extra coloured-letter phase is invented.
4. **PathMeasure / rasterization.** The web uses the browser's SVG arc-length
   measurement at initialization to cache the same 96 morph positions. Orbit
   trimming uses a Canvas dash on the exact cubic path; the travelling dot uses
   1,025 cached arc-length positions with interpolation. Android uses Skia
   PathMeasure directly. Subpixel antialiasing, gradient interpolation and this
   tiny dot sampling approximation can differ at edges. No paths are parsed
   during animation, and no SVG is displayed.
5. **Density and centering.** Android dp maps to CSS px; the same 280-unit cap
   is retained at all export resolutions, so the logo does not scale up just
   because a social export is 1080p. Device density changes backing-store
   resolution, not the CSS layout. Android's drawable area excludes some OS
   insets; the web fixture centers on its entire viewport. Android screen
   recordings are also downscaled from the device's native resolution.
6. **Exit in media exports.** Canvas drawing remains opaque and monochrome;
   the source's opacity/translation handoff lives on the canvas element. Page
   screenshots capture it composited over the same theme background, ending
   cleanly on that background. A deployed loader reveals the site's content
   instead. MediaRecorder fallback captures the canvas bitmap, so CSS exit
   compositing is absent from that fallback.
7. **60 fps scheduling.** Live playback follows requestAnimationFrame at the
   display's refresh rate, using elapsed time rather than frame increments.
   Hidden tabs cancel callbacks and exclude hidden time. FFmpeg exports sample
   the exact same public API at 60 fps. Browser checks establish lifecycle and
   timing behavior; they do not claim sustained frame rate on every device.

Only the demonstration and authoring tools add UI; the deployed module returns
exactly `{ play, skip, destroy }`. The module never changes host styles or other
children, downloads assets, or makes network requests.

## Validation result

- Chromium through headless Playwright: lifecycle/timing, real frame clock,
  skip/replay, fixed/live auto theme, reduced-motion startup and live changes,
  loop cancellation, independent mounts, resize/DPR, cleanup, demo keyboard and
  pointer controls, mobile/landscape layout, and no-JavaScript content fallback.
  Exact passed-check count and browser version are in `checks.json`.
- All four original Android path strings match byte for byte. Image analysis
  finds exactly seven separate particle cores in both theme key frames.
- FFprobe verifies all 12 videos: expected dimensions, 60 fps and 2.600 s.
  The six H.264 files contain 156 frames each. MP4 files are 99,946–108,262
  bytes; WebM files are 167,350–176,795 bytes.
- Dark GIF: 178,512 bytes; light GIF: 196,587 bytes. Both are far below 3 MB.
- Module: 13,266 bytes editable, 6,734 minified, 3,166 minified + gzip.
  Demo including its inline JS: 7,804 bytes minified-equivalent; minimal embed:
  7,617 bytes. The 15,000-byte total production-JS budget passes.
- Source JS syntax and `git diff --check -- web` pass. No runtime external
  requests or page errors were observed. No Android/desktop tests were needed
  for this isolated static web implementation.
