# Electron intro for the web

A dependency-free Canvas 2D port of the Android intro. The four paths, seven
particle trajectories, 96-point morph, phase boundaries, smoothstep easing,
ring/orbit/dot, shine and viewport expansion come from `IntroScreen.kt`,
`IntroGeometry.kt`, `theme/Tokens.kt` and `theme/Theme.kt`.

Open `index.html` through a local HTTP server to try the full-screen loader,
appearance controls, full/short cuts and replay. `embed.html` is the complete
minimal example. No framework, bundler, build step, fonts, CDN, images or runtime
dependencies are needed.

```sh
# From the repository root; then visit http://localhost:8080/intro/
python3 -m http.server 8080 --bind 127.0.0.1 --directory web
```

Use HTTP(S), including localhost: browsers restrict ES module imports from
`file://`. The module works in current Chrome/Edge, Firefox and Safari with
Canvas 2D, Path2D, conic gradients, ResizeObserver and MediaQueryList events.

## Plain HTML

Copy **only `electron-intro.js`** to your site's assets folder and add a module
script. The host needs a nonzero width and height. Mounting appends one canvas
and starts immediately; existing host children remain intact. Keep the overlay
transparent so the module's final 250 ms fade reveals your real content.

```html
<main id="site-content">Your existing site content…</main>
<script type="module">
  import { ElectronIntro } from '/assets/electron-intro.js';

  const splash = document.createElement('div');
  splash.style.cssText = 'position:fixed;inset:0;z-index:10000;overflow:hidden';
  document.body.append(splash);
  const intro = ElectronIntro.mount(splash, {
    theme: 'auto', variant: 'full', loop: false,
    onDone() {
      intro.destroy();
      splash.remove();
    }
  });
  splash.addEventListener('click', () => intro.skip());
</script>
```

For keyboard skipping, a visible skip button, Escape handling and focus
restoration, copy the script in `embed.html`. It creates the overlay only after
the import succeeds, makes the underlying content inert while playing, restores
content on completion, and removes its event handler. Content stays available
with JavaScript disabled or if the import fails. A splash should never gate
loading the actual site or fetching essential content.

## API

```js
import ElectronIntro from './electron-intro.js'; // named export also available
const intro = ElectronIntro.mount(element, {
  theme: 'auto',
  variant: 'full',
  loop: false,
  onDone: () => { /* reveal or remove your overlay */ }
});
intro.play();    // restart from the beginning, including after completion
intro.skip();    // freeze the current geometry and fade out within 200 ms
intro.destroy();// cancel frames, remove canvas, release observers/listeners
```

| Option | Default | Behavior |
| --- | --- | --- |
| `theme` | `'auto'` | `'light'`: white/black; `'dark'`: black/white. `'auto'` follows `prefers-color-scheme` live. |
| `variant` | `'full'` | `'full'`: 2,600 ms, trails and stronger glow. `'short'`: 1,200 ms, compressed choreography, no trails. Both include the final 250 ms fade/12 CSS px lift. |
| `loop` | `false` | Replay after each completion. `onDone` runs once per cycle, including skips. Reduced motion always stops after one static display. |
| `onDone` | none | Called once when a run completes or is skipped. May safely destroy or replay the instance. Destroying does not call it. |

The API returns exactly `{ play(), skip(), destroy() }`. `destroy()` is
idempotent; subsequent methods do nothing. Multiple mounts are independent.
Options are fixed for an instance; destroy and remount to change them. `play()`
reads the current motion preference. Turning reduced motion on during a run
immediately switches to the final static mark for 300 ms; turning it off takes
effect on the next replay. Hidden tabs cancel frame callbacks and pause the
animation clock. Resizing the host or changing display pixel density redraws
at `devicePixelRatio` without restarting the timeline.

Like the app, the logo occupies `min(65% of the shorter viewport side, 280 CSS
px) / 512` units. The 280 cap and 12 px handoff correspond to Android dp, not
physical pixels. Do not add a CSS transform that scales the canvas's host if you
want that same sizing. The subtle clay accent exists only in the shine; the
letter and particles use theme ink, matching the current Kotlin source.

## React / Next.js

Place `electron-intro.js` in `public/intro/`. In Next.js App Router, use a client
component. The module import happens in an effect, so SSR does not access the
browser. The cancellation flag also handles React Strict Mode's effect replay
and unmounting before the import resolves.

```jsx
'use client';
import { useEffect, useRef, useState } from 'react';

export default function IntroSplash() {
  const host = useRef(null);
  const controller = useRef(null);
  const [done, setDone] = useState(false);

  useEffect(() => {
    let cancelled = false;
    let instance;
    // A variable URL keeps this a browser import of the public asset.
    const url = '/intro/electron-intro.js';
    import(/* webpackIgnore: true */ /* @vite-ignore */ url).then(({ ElectronIntro }) => {
      if (cancelled || !host.current) return;
      instance = ElectronIntro.mount(host.current, {
        theme: 'auto', variant: 'full', loop: false,
        onDone() { instance.destroy(); setDone(true); }
      });
      controller.current = instance;
    }).catch(() => { if (!cancelled) setDone(true); });
    const escape = event => {
      if (event.key === 'Escape') controller.current?.skip();
    };
    document.addEventListener('keydown', escape);
    return () => {
      cancelled = true;
      instance?.destroy();
      controller.current = null;
      document.removeEventListener('keydown', escape);
    };
  }, []);

  if (done) return null;
  return <div ref={host} style={{ position: 'fixed', inset: 0, zIndex: 10000, overflow: 'hidden' }}>
    <button onClick={() => controller.current?.skip()}
      style={{ position: 'absolute', zIndex: 1, bottom: 24, left: 24, minHeight: 44 }}>
      Skip intro
    </button>
  </div>;
}
```

Render `<IntroSplash />` beside your page content, not around the application's
data loading. For a modal loader, also manage the content's inert state and
focus as shown in `embed.html`. With plain React/Vite, you can instead put the
file under `src/` and use a normal static import.

## Webflow / WordPress

1. Host `electron-intro.js` on your own site, for example
   `/assets/electron-intro.js` (Webflow: an approved custom asset host; WordPress:
   your theme's assets directory).
2. Paste the module script from `embed.html` into Webflow's page/footer custom
   code, or a WordPress Custom HTML block/footer template. Change its import to
   the hosted file URL and its `#site-content` selector to your actual content
   wrapper. Keep the visible skip control and cleanup.
3. Serve the file with a JavaScript MIME type. A different origin also needs
   CORS headers. Ensure your editor preserves `type="module"`; custom-code
   previews may require a page preview before scripts execute. Configure your
   own CSP nonce or self-hosted bootstrap if your site blocks inline scripts.

No global script, third-party loader or CDN is required. The named/default ES
module export is the same for all integrations.

## Social / non-JavaScript exports

`exports/` contains the full 2.6 s intro, with opaque backgrounds, no UI or
audio. The final handoff fades to the same theme background. Each MP4/WebM has
156 frames at 60 fps; MP4 is H.264/yuv420p with fast-start, WebM is VP9/yuv420p.

| Theme | Square | Landscape | Portrait | Preview |
| --- | --- | --- | --- | --- |
| Dark | `electron-intro-dark-1080x1080.{mp4,webm}` | `electron-intro-dark-1920x1080.{mp4,webm}` | `electron-intro-dark-1080x1920.{mp4,webm}` | `electron-intro-dark-preview.gif` |
| Light | `electron-intro-light-1080x1080.{mp4,webm}` | `electron-intro-light-1920x1080.{mp4,webm}` | `electron-intro-light-1080x1920.{mp4,webm}` | `electron-intro-light-preview.gif` |

GIF previews are 540 × 540, 20 fps, looping, each below 3 MB. File sizes and
ffprobe metadata are recorded in `exports/manifest.json`. Use video with native
controls for accessible playback; under reduced motion, prefer a static poster
such as `review/dark-reduced-motion.png` or `review/light-reduced-motion.png`.

## Reproduce verification and exports (optional)

These development tools are separate from the shipped JS. Install only if you
want to regenerate evidence. Playwright, Terser, Pillow and FFmpeg are OSS.

```sh
cd web/intro/tools
npm install --ignore-scripts
npx playwright install chromium
node render.mjs --check-only # behavioral checks and screenshots
node render.mjs --exports-only # six MP4s, six WebMs, two GIFs
node render.mjs # both
python3 -m pip install Pillow # in your preferred virtual environment
python3 compare.py
```

Run `which ffmpeg` to check video export support. If FFmpeg is missing, the
renderer automatically records the six WebMs through Canvas.captureStream and
MediaRecorder instead and reports that MP4/GIF generation was unavailable. That
fallback uses real-time capture and cannot guarantee deterministic frame counts.
With FFmpeg, every encoded image is a headless Playwright screenshot of the
same `ElectronIntro.mount()` implementation, advanced at exactly 60 fps by a
test-only frame clock. There is no separate drawing implementation or special
render/seek API in the production module.

If using an existing local Playwright installation, set `PLAYWRIGHT_MODULE` to
its absolute `index.mjs` path. `CHROMIUM_PATH` can select an installed Chrome or
Chromium executable. The tool serves a temporary port on **127.0.0.1** and
closes the server and browser on completion. No site is published.

`compare.py` needs the supplied, local-only Android reference sheets under
`android/ux-review/`. It compares both full/first and short/repeat cuts and
checks that the source path strings match exactly and that early frames contain
seven visible particle cores. See `review/NOTES.md` for timing and renderer
differences, and `review/checks.json` for browser checks.

## Size budget

The source module is below **15,000 bytes even before minification**. Its
Canvas renderer has no external assets or runtime dependencies. The optional
tooling, documentation and exported media are not shipped to a site.

| Asset | Bytes |
| --- | ---: |
| Editable `electron-intro.js` | 13,266 |
| Module, minified-equivalent | 6,734 |
| Module, minified + gzip | 3,166 |
| Total demo JS, including module, minified-equivalent | 7,804 |
| Total embed JS, including module, minified-equivalent | 7,617 |
| Each MP4 | 99,946–108,262 |
| Each WebM | 167,350–176,795 |
| Dark / light GIF | 178,512 / 196,587 |

Exact measurements are in `review/sizes.json` and `exports/manifest.json`.

To measure a deployable version without changing the editable source:

```sh
node --input-type=module -e '
import {readFile,writeFile} from "node:fs/promises";
import {gzipSync} from "node:zlib";
import {minify} from "terser";
const source = await readFile("../electron-intro.js", "utf8");
const result = await minify(source, {module:true});
await writeFile("../review/sizes.json", JSON.stringify({
  moduleRawBytes: Buffer.byteLength(source),
  moduleMinifiedBytes: Buffer.byteLength(result.code),
  moduleMinifiedGzipBytes: gzipSync(result.code).length
}, null, 2) + "\n");
'
```
