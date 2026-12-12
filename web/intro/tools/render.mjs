/** Optional OSS tooling. The shipped module needs neither Node nor Playwright. */
import assert from 'node:assert/strict';
import { createServer } from 'node:http';
import { readFile, writeFile, mkdir, stat } from 'node:fs/promises';
import { dirname, extname, resolve, sep } from 'node:path';
import { fileURLToPath, pathToFileURL } from 'node:url';
import { spawn, spawnSync } from 'node:child_process';
import { once } from 'node:events';

const root = resolve(dirname(fileURLToPath(import.meta.url)), '..');
const review = resolve(root, 'review');
const exportsDir = resolve(root, 'exports');
const checksOnly = process.argv.includes('--check-only');
const exportsOnly = process.argv.includes('--exports-only');
const { chromium } = await import(process.env.PLAYWRIGHT_MODULE
  ? pathToFileURL(process.env.PLAYWRIGHT_MODULE).href : 'playwright');
await Promise.all([mkdir(review, { recursive: true }), mkdir(exportsDir, { recursive: true })]);

const server = createServer(async (request, response) => {
  try {
    const file = resolve(root, '.' + decodeURIComponent(new URL(request.url, 'http://localhost').pathname));
    if (!file.startsWith(root + sep)) { response.writeHead(403).end(); return; }
    const data = await readFile(file);
    response.setHeader('Content-Type', ({ '.html': 'text/html', '.js': 'text/javascript', '.md': 'text/plain' })[extname(file)] || 'application/octet-stream');
    response.end(data);
  } catch { response.writeHead(404).end(); }
});
await new Promise(resolve => server.listen(0, '127.0.0.1', resolve));
const url = `http://127.0.0.1:${server.address().port}`;
const browser = await chromium.launch({ headless: true,
  ...(process.env.CHROMIUM_PATH ? { executablePath: process.env.CHROMIUM_PATH } : {}) });
const results = [];
const browserErrors = [];
const externalRequests = [];

// Drive the real public API with a deterministic browser frame clock. There is
// no second renderer, exported seek API, or modified production source.
function clock() {
  let id = 0;
  const frames = new Map();
  window.__now = 0;
  window.__hidden = false;
  Object.defineProperty(document, 'hidden', { configurable: true, get: () => window.__hidden });
  window.requestAnimationFrame = callback => { frames.set(++id, callback); return id; };
  window.cancelAnimationFrame = token => frames.delete(token);
  window.__advance = time => {
    window.__now = time;
    const queued = [...frames.values()];
    frames.clear();
    queued.forEach(callback => callback(time));
  };
  window.__pending = () => frames.size;
  window.__visibility = hidden => {
    window.__hidden = hidden;
    document.dispatchEvent(new Event('visibilitychange'));
  };
}

async function fixture({ theme = 'dark', variant = 'full', width = 360, height = 800, dpr = 1, reducedMotion = 'no-preference' } = {}) {
  const context = await browser.newContext({ viewport: { width, height }, deviceScaleFactor: dpr, colorScheme: theme, reducedMotion });
  const page = await context.newPage();
  page.on('pageerror', error => browserErrors.push(String(error)));
  page.on('request', request => { if (!request.url().startsWith(url)) externalRequests.push(request.url()); });
  await page.addInitScript(clock);
  await page.goto(url + '/tools/capture.html');
  await page.waitForFunction(() => window.fixtureReady, null, { polling: 20 });
  await page.evaluate(({ theme, variant }) => {
    document.body.style.background = theme === 'dark' ? '#000' : '#fff';
    window.done = 0;
    window.intro = ElectronIntro.mount(document.querySelector('#stage'), {
      theme, variant, onDone: () => window.done++
    });
    window.__advance(0);
  }, { theme, variant });
  return { page, context };
}

async function advance(page, time) { await page.evaluate(time => __advance(time), time); }
async function check(name, fn) { await fn(); results.push({ check: name, passed: true }); console.log(`PASS ${name}`); }
async function run(command, args) {
  const child = spawn(command, args, { stdio: ['ignore', 'ignore', 'pipe'] });
  let stderr = '';
  child.stderr.on('data', data => { stderr += data; });
  const [code] = await once(child, 'close');
  if (code) throw new Error(`${command} exited ${code}: ${stderr}`);
}

async function verify() {
  const { page, context } = await fixture();
  await check('full: completes at 2600ms, with a 250ms fade and one callback', async () => {
    await advance(page, 2350);
    assert.equal(await page.locator('canvas').evaluate(node => Number(node.style.opacity)), 1);
    await advance(page, 2475);
    assert.equal(await page.locator('canvas').evaluate(node => Number(node.style.opacity)), 0.5);
    await advance(page, 2599);
    assert.equal(await page.evaluate(() => done), 0);
    await advance(page, 2600);
    await advance(page, 3000);
    assert.equal(await page.evaluate(() => done), 1);
    assert.equal(await page.evaluate(() => __pending()), 0);
  });
  await check('play restarts; skip freezes geometry and finishes in 200ms, once', async () => {
    await page.evaluate(() => { intro.play(); __advance(3000); __advance(3500); intro.skip(); intro.skip(); });
    await advance(page, 3600);
    assert.equal(await page.locator('canvas').evaluate(node => Number(node.style.opacity)), 0.5);
    await advance(page, 3700);
    assert.equal(await page.evaluate(() => done), 2);
    await page.evaluate(() => intro.skip());
    assert.equal(await page.evaluate(() => done), 2);
  });
  await check('tab hiding cancels frames and excludes hidden time from the clock', async () => {
    await page.evaluate(() => { intro.play(); __advance(4000); __advance(4500); __visibility(true); });
    assert.equal(await page.evaluate(() => __pending()), 0);
    await advance(page, 14500);
    assert.equal(await page.evaluate(() => done), 2);
    await page.evaluate(() => { __visibility(false); __advance(15000); __advance(17099); });
    assert.equal(await page.evaluate(() => done), 2);
    await advance(page, 17100);
    assert.equal(await page.evaluate(() => done), 3);
  });
  await check('short: 1200ms total with the same 250ms handoff', async () => {
    await page.evaluate(() => {
      intro.destroy(); done = 0;
      intro = ElectronIntro.mount(document.querySelector('#stage'), { variant: 'short', onDone: () => done++ });
      __advance(0); __advance(950);
    });
    assert.equal(await page.locator('canvas').evaluate(node => Number(node.style.opacity)), 1);
    await advance(page, 1199);
    assert.equal(await page.evaluate(() => done), 0);
    await advance(page, 1200);
    assert.equal(await page.evaluate(() => done), 1);
  });
  await check('auto changes live; a fixed theme ignores system changes', async () => {
    await page.evaluate(() => { intro.destroy(); intro = ElectronIntro.mount(document.querySelector('#stage'), { theme: 'auto' }); __advance(0); __advance(100); });
    const pixel = () => page.locator('canvas').evaluate(node => [...node.getContext('2d').getImageData(0, 0, 1, 1).data]);
    assert.deepEqual(await pixel(), [0, 0, 0, 255]);
    await page.emulateMedia({ colorScheme: 'light' });
    await page.waitForFunction(() => document.querySelector('canvas').getContext('2d').getImageData(0, 0, 1, 1).data[0] === 255, null, { polling: 20 });
    assert.deepEqual(await pixel(), [255, 255, 255, 255]);
    await page.evaluate(() => { intro.destroy(); intro = ElectronIntro.mount(document.querySelector('#stage'), { theme: 'dark' }); });
    assert.deepEqual(await pixel(), [0, 0, 0, 255]);
  });
  await check('ResizeObserver resizes the backing store; DPR stays crisp', async () => {
    await page.setViewportSize({ width: 740, height: 420 });
    await page.waitForFunction(() => document.querySelector('canvas').width === 740, null, { polling: 20 });
    assert.equal(await page.locator('canvas').evaluate(node => node.height), 420);
    const hi = await fixture({ width: 375, height: 600, dpr: 2 });
    assert.deepEqual(await hi.page.locator('canvas').evaluate(node => [node.width, node.height]), [750, 1200]);
    await hi.context.close();
  });
  await check('reduced motion: static final mark, 300ms, no looping', async () => {
    await page.emulateMedia({ reducedMotion: 'reduce' });
    await page.evaluate(() => {
      intro.destroy(); done = 0;
      intro = ElectronIntro.mount(document.querySelector('#stage'), { theme: 'dark', loop: true, onDone: () => done++ });
      __advance(0);
    });
    const start = await page.locator('canvas').evaluate(node => node.toDataURL());
    await advance(page, 299);
    assert.ok(await page.locator('canvas').evaluate((node, start) => node.toDataURL() === start, start), 'Reduced-motion pixels changed');
    assert.equal(await page.evaluate(() => done), 0);
    await advance(page, 300);
    assert.equal(await page.evaluate(() => done), 1);
    assert.equal(await page.evaluate(() => __pending()), 0);
  });
  await check('live reduced-motion change replaces moving particles with a static mark', async () => {
    await page.emulateMedia({ reducedMotion: 'no-preference' });
    await page.evaluate(() => {
      intro.play(); __advance(1000); __advance(1100);
      window.__motionObserved = false;
      matchMedia('(prefers-reduced-motion: reduce)').addEventListener('change', event => {
        if (event.matches) window.__motionObserved = true;
      }, { once: true });
    });
    await page.emulateMedia({ reducedMotion: 'reduce' });
    await page.waitForFunction(() => window.__motionObserved, null, { polling: 20 });
    await advance(page, 1200);
    const still = await page.locator('canvas').evaluate(node => node.toDataURL());
    await advance(page, 1499);
    assert.ok(await page.locator('canvas').evaluate((node, still) => node.toDataURL() === still, still), 'Live reduced-motion pixels changed');
    assert.equal(await page.evaluate(() => done), 1);
    await advance(page, 1500);
    assert.equal(await page.evaluate(() => done), 2);
  });
  await check('loop replays without duplicate clocks; callbacks can destroy safely', async () => {
    await page.emulateMedia({ reducedMotion: 'no-preference' });
    await page.evaluate(() => {
      intro.destroy(); done = 0;
      intro = ElectronIntro.mount(document.querySelector('#stage'), { loop: true, variant: 'short', onDone() { done++; if (done === 2) intro.destroy(); } });
      __advance(0); __advance(1200); __advance(1200); __advance(2400);
    });
    assert.equal(await page.evaluate(() => done), 2);
    assert.equal(await page.evaluate(() => __pending()), 0);
    assert.equal(await page.locator('canvas').count(), 0);
  });
  await check('independent instances; destroy removes only owned canvas and is idempotent', async () => {
    await page.evaluate(() => {
      const stage = document.querySelector('#stage');
      stage.innerHTML = '<span id="existing">Existing content</span>';
      window.first = ElectronIntro.mount(stage);
      window.second = ElectronIntro.mount(stage);
      first.destroy(); first.destroy(); first.play(); first.skip();
    });
    assert.equal(await page.locator('canvas').count(), 1);
    assert.equal(await page.locator('#existing').textContent(), 'Existing content');
    await page.evaluate(() => { second.destroy(); __visibility(true); __visibility(false); });
    assert.equal(await page.evaluate(() => __pending()), 0);
  });
  await check('invalid options fail before adding elements', async () => {
    const count = await page.evaluate(() => {
      let failures = 0;
      for (const options of [{ theme: 'blue' }, { variant: 'fast' }, { loop: 'yes' }, { onDone: true }]) {
        try { ElectronIntro.mount(document.querySelector('#stage'), options); } catch { failures++; }
      }
      try { ElectronIntro.mount(null); } catch { failures++; }
      return failures;
    });
    assert.equal(count, 5);
    assert.equal(await page.locator('canvas').count(), 0);
  });
  await context.close();

  await check('demo: automatic reveal, theme/duration controls, replay and keyboard skip', async () => {
    const context = await browser.newContext({ viewport: { width: 375, height: 812 }, colorScheme: 'light' });
    const page = await context.newPage();
    page.on('pageerror', error => browserErrors.push(String(error)));
    await page.addInitScript(clock);
    await page.goto(url + '/index.html');
    await page.waitForSelector('.splash canvas');
    assert.equal(await page.locator('#content').evaluate(node => node.inert), true);
    await page.evaluate(() => { __advance(0); __advance(2600); });
    assert.equal(await page.locator('.splash').count(), 0);
    assert.equal(await page.locator('#content').evaluate(node => node.inert), false);
    await page.getByRole('radio', { name: 'Dark', exact: true }).check();
    await page.locator('#variant').selectOption('short');
    await page.getByRole('button', { name: 'Replay intro' }).click();
    assert.equal(await page.locator('html').getAttribute('data-theme'), 'dark');
    await page.evaluate(() => { __advance(3000); __advance(3100); });
    await page.keyboard.press('Escape');
    await advance(page, 3300);
    assert.equal(await page.locator('.splash').count(), 0);
    assert.equal(await page.locator('#replay').evaluate(node => node === document.activeElement), true);
    assert.equal(await page.evaluate(() => document.documentElement.scrollWidth <= innerWidth), true);
    await page.setViewportSize({ width: 812, height: 375 });
    assert.equal(await page.evaluate(() => document.documentElement.scrollWidth <= innerWidth), true);
    await page.getByRole('radio', { name: 'Light', exact: true }).check();
    await page.setViewportSize({ width: 375, height: 812 });
    await page.getByRole('button', { name: 'Replay intro' }).click();
    await page.evaluate(() => { __advance(4000); __advance(4100); });
    await page.getByRole('button', { name: 'Skip intro' }).click();
    await advance(page, 4300);
    assert.equal(await page.locator('.splash').count(), 0);
    await page.evaluate(() => { document.documentElement.style.fontSize = '200%'; });
    assert.equal(await page.evaluate(() => document.documentElement.scrollWidth <= innerWidth), true);
    await context.close();
  });
  await check('embed: onDone removes overlay and restores content; no JS remains usable', async () => {
    const context = await browser.newContext();
    const page = await context.newPage();
    await page.addInitScript(clock);
    await page.goto(url + '/embed.html');
    await page.waitForSelector('canvas');
    await page.evaluate(() => { __advance(0); __advance(2600); });
    assert.equal(await page.locator('canvas').count(), 0);
    assert.equal(await page.locator('#site-content').evaluate(node => node.inert), false);
    await context.close();
    const noJS = await browser.newContext({ javaScriptEnabled: false });
    const plain = await noJS.newPage();
    for (const file of ['index.html', 'embed.html']) {
      await plain.goto(url + '/' + file);
      assert.equal(await plain.locator('main').evaluate(node => node.inert), false);
      assert.equal(await plain.locator('canvas').count(), 0);
    }
    await noJS.close();
  });
  await check('real browser clock: animation completes, releases frames, and has no JS errors', async () => {
    const context = await browser.newContext({ viewport: { width: 1024, height: 768 }, colorScheme: 'dark' });
    const page = await context.newPage();
    page.on('pageerror', error => browserErrors.push(String(error)));
    await page.goto(url + '/tools/capture.html');
    await page.waitForFunction(() => window.fixtureReady);
    await page.evaluate(() => {
      window.finished = false;
      window.started = performance.now();
      window.intro = ElectronIntro.mount(document.querySelector('#stage'), {
        theme: 'dark', variant: 'short', onDone() {
          window.finished = true;
          window.runtime = performance.now() - window.started;
        }
      });
    });
    await page.waitForFunction(() => window.finished);
    assert.ok(await page.evaluate(() => runtime >= 1200 && runtime < 2500), 'Real frame clock missed its time bounds');
    await page.evaluate(() => intro.destroy());
    await context.close();
  });
}

async function screenshots() {
  const stages = [ ['particles', .12], ['converge', .46], ['morph', .58], ['shine', .72], ['orbit', .80], ['complete', .90] ];
  for (const theme of ['dark', 'light']) {
    const { page, context } = await fixture({ theme, dpr: 1.5 });
    for (const [name, progress] of stages) {
      await advance(page, progress * 2600);
      await page.screenshot({ path: resolve(review, `${theme}-${name}.png`) });
    }
    await context.close();
    const reduced = await fixture({ theme, reducedMotion: 'reduce', dpr: 1.5 });
    await reduced.page.screenshot({ path: resolve(review, `${theme}-reduced-motion.png`) });
    await reduced.context.close();
    for (const variant of ['full', 'short']) {
      const sheet = await fixture({ theme, variant, dpr: 0.5 });
      for (let i = 0; i < 16; i++) {
        await advance(sheet.page, i * (variant === 'full' ? 2600 : 1200) / 16);
        await sheet.page.screenshot({ path: resolve(review, `${theme}-${variant}-${String(i).padStart(2, '0')}.png`) });
      }
      await sheet.context.close();
    }
  }
  // Capture the content with the browser's real compositor clock. In
  // particular, a full-page capture after resizing a controlled-clock page
  // can retain stale offscreen tiles in Chromium.
  for (const [theme, width, height, name] of [
    ['light', 375, 812, 'demo-light-mobile.png'],
    ['dark', 812, 375, 'demo-dark-landscape.png']
  ]) {
    const context = await browser.newContext({ viewport: { width, height }, colorScheme: theme });
    const page = await context.newPage();
    await page.goto(url + '/index.html');
    await page.waitForFunction(() => !document.querySelector('.splash') && document.querySelector('#status').textContent.startsWith('Your site'));
    await page.screenshot({ path: resolve(review, name), fullPage: true });
    await context.close();
  }
}

async function encode(theme, width, height) {
  const base = resolve(exportsDir, `electron-intro-${theme}-${width}x${height}`);
  const { page, context } = await fixture({ theme, width, height });
  const child = spawn('ffmpeg', ['-hide_banner', '-loglevel', 'error', '-y', '-framerate', '60', '-f', 'image2pipe', '-vcodec', 'png', '-i', 'pipe:0',
    '-map', '0:v', '-an', '-c:v', 'libx264', '-preset', 'fast', '-crf', '18', '-pix_fmt', 'yuv420p', '-movflags', '+faststart', base + '.mp4',
    '-map', '0:v', '-an', '-c:v', 'libvpx-vp9', '-b:v', '0', '-crf', '24', '-cpu-used', '4', '-row-mt', '1', '-pix_fmt', 'yuv420p', base + '.webm'],
  { stdio: ['pipe', 'ignore', 'pipe'] });
  let errors = '';
  child.stderr.on('data', data => { errors += data; });
  const completed = once(child, 'close');
  child.stdin.on('error', () => {});
  for (let i = 0; i < 156; i++) {
    await advance(page, i * 1000 / 60);
    const image = await page.screenshot({ animations: 'allow' });
    if (child.exitCode !== null) throw new Error(errors);
    if (!child.stdin.write(image)) await once(child.stdin, 'drain');
  }
  child.stdin.end();
  const [code] = await completed;
  await context.close();
  if (code) throw new Error(`ffmpeg: ${errors}`);
  console.log(`Exported ${theme} ${width}×${height} (MP4 + WebM)`);
}

async function recordWebM(theme, width, height) {
  const context = await browser.newContext({ viewport: { width, height }, colorScheme: theme });
  const page = await context.newPage();
  await page.goto(url + '/tools/capture.html');
  await page.waitForFunction(() => window.fixtureReady, null, { polling: 20 });
  const data = await page.evaluate(async theme => {
    document.body.style.background = theme === 'dark' ? '#000' : '#fff';
    const stage = document.querySelector('#stage');
    let finish;
    const done = new Promise(resolve => { finish = resolve; });
    const intro = ElectronIntro.mount(stage, { theme, onDone: () => finish() });
    const stream = stage.querySelector('canvas').captureStream(60);
    const type = ['video/webm;codecs=vp9', 'video/webm;codecs=vp8', 'video/webm'].find(type => MediaRecorder.isTypeSupported(type));
    const recorder = new MediaRecorder(stream, { mimeType: type });
    const chunks = [];
    recorder.ondataavailable = event => chunks.push(event.data);
    const stopped = new Promise(resolve => { recorder.onstop = resolve; });
    recorder.start();
    intro.play();
    await done;
    recorder.stop();
    await stopped;
    const bytes = new Uint8Array(await new Blob(chunks).arrayBuffer());
    let binary = '';
    for (const byte of bytes) binary += String.fromCharCode(byte);
    intro.destroy();
    stream.getTracks().forEach(track => track.stop());
    return btoa(binary);
  }, theme);
  await writeFile(resolve(exportsDir, `electron-intro-${theme}-${width}x${height}.webm`), Buffer.from(data, 'base64'));
  await context.close();
}

async function exportAll() {
  const ffmpeg = spawnSync('which', ['ffmpeg'], { encoding: 'utf8' }).status === 0;
  const manifest = { renderer: 'Playwright Chromium, public ElectronIntro.mount API', fps: 60, durationSeconds: 2.6, ffmpeg, files: [] };
  for (const [width, height] of [[1080, 1080], [1920, 1080], [1080, 1920]]) {
    await Promise.all(['dark', 'light'].map(theme => ffmpeg ? encode(theme, width, height) : recordWebM(theme, width, height)));
  }
  if (ffmpeg) for (const theme of ['dark', 'light']) {
    const output = resolve(exportsDir, `electron-intro-${theme}-preview.gif`);
    await run('ffmpeg', ['-hide_banner', '-loglevel', 'error', '-y', '-i', resolve(exportsDir, `electron-intro-${theme}-1080x1080.mp4`),
      '-filter_complex', 'fps=20,scale=540:540:flags=lanczos,split[a][b];[a]palettegen=max_colors=96[p];[b][p]paletteuse=dither=sierra2_4a', '-loop', '0', output]);
    assert.ok((await stat(output)).size <= 3_000_000, 'GIF exceeds 3 MB');
  }
  if (!ffmpeg) console.log('FFmpeg unavailable: MediaRecorder WebM only; MP4 and GIF require FFmpeg.');
  const { readdir } = await import('node:fs/promises');
  for (const name of (await readdir(exportsDir)).filter(name => /\.(mp4|webm|gif)$/.test(name)).sort()) {
    const file = { name, bytes: (await stat(resolve(exportsDir, name))).size };
    if (ffmpeg && !name.endsWith('.gif')) {
      const probe = spawnSync('ffprobe', ['-v', 'error', '-select_streams', 'v:0', '-show_entries', 'stream=codec_name,width,height,r_frame_rate,nb_frames:format=duration', '-of', 'json', resolve(exportsDir, name)], { encoding: 'utf8' });
      assert.equal(probe.status, 0);
      const info = JSON.parse(probe.stdout);
      Object.assign(file, info.streams[0], { durationSeconds: Number(info.format.duration) });
      assert.ok(Math.abs(file.durationSeconds - 2.6) < .02);
      assert.equal(file.r_frame_rate, '60/1');
    }
    manifest.files.push(file);
  }
  await writeFile(resolve(exportsDir, 'manifest.json'), JSON.stringify(manifest, null, 2) + '\n');
}

try {
  if (!exportsOnly) {
    await verify();
    await screenshots();
    assert.deepEqual(browserErrors, []);
    assert.deepEqual(externalRequests, []);
    await writeFile(resolve(review, 'checks.json'), JSON.stringify({ browser: await browser.version(), checks: results, browserErrors, externalRequests }, null, 2) + '\n');
    console.log(`${results.length} browser checks passed; light/dark screenshots captured.`);
  }
  if (!checksOnly) await exportAll();
} finally {
  await browser.close();
  await new Promise(resolve => server.close(resolve));
}
