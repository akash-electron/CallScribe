/** Canvas port of IntroScreen.kt, IntroGeometry.kt and AppMotion (no dependencies). */
const TAU = Math.PI * 2;
const ORIGIN = { x: 256, y: 252 };
const COUNT = 7;
const FULL = 2600;
const SHORT = 1200;
const STATIC = 300;
const HANDOFF = 250;
const QUICK = 200;
const clamp = value => Math.max(0, Math.min(1, value));
const phase = (value, start, end) => clamp((value - start) / (end - start));
const smooth = value => { const t = clamp(value); return t * t * (3 - 2 * t); };

// These are the original 512 × 512 paths, not a font or a raster image.
const LETTER = 'M216,170 L342,170 L308,203 L191,203 L211,213 L211,237 L308,237 Q311,237 308,240 L279,267 L211,267 L211,297 L249,297 L175,330 L175,206 Q175,203 178,200 L209,173 Q212,170 216,170 Z';
const FOOT = 'M202,330 L282,295 L342,295 L304,330 Z';
const ORBIT = 'M166,244 C126,282 100,322 131,332 C168,347 271,300 338,253 C370,231 390,203 387,181 C385,162 362,155 342,159 C366,159 381,167 383,181 C386,207 357,232 330,250 C262,296 165,339 132,327 C111,318 132,279 166,244 Z';
const ORBIT_LINE = 'M166,244 C128,282 103,321 132,329 C167,342 268,298 334,251 C366,229 386,204 385,182 C384,164 363,156 342,159';
const geometryCache = new WeakMap();

function geometry(doc, Path) {
  if (geometryCache.has(doc)) return geometryCache.get(doc);
  // SVG's native arc-length API replaces Compose PathMeasure. Nothing is added
  // to the DOM; all visible geometry is painted by Canvas. Sample only once.
  const sample = (data, count) => {
    const path = doc.createElementNS('http://www.w3.org/2000/svg', 'path');
    path.setAttribute('d', data);
    const length = path.getTotalLength();
    return { length, points: Array.from({ length: count }, (_, i) => {
      const point = path.getPointAtLength(length * i / (count - 1));
      return { x: point.x, y: point.y };
    }) };
  };
  const letter = sample(LETTER, 97).points.slice(0, 96);
  const round = letter.map((_, i) => ({
    x: ORIGIN.x + Math.cos(-Math.PI / 2 + TAU * i / 96) * 26,
    y: ORIGIN.y + Math.sin(-Math.PI / 2 + TAU * i / 96) * 26
  }));
  const result = {
    letter: new Path(LETTER), foot: new Path(FOOT), orbit: new Path(ORBIT),
    orbitLine: new Path(ORBIT_LINE), letterPoints: letter, roundPoints: round,
    orbitSamples: sample(ORBIT_LINE, 1025)
  };
  geometryCache.set(doc, result);
  return result;
}

// Direct ports of introParticleAngle / introParticlePosition / introContainer.
function particlePosition(progress, index) {
  const angle = index * TAU / COUNT - Math.PI / 2 + phase(progress, 0, 0.54) * TAU * 2.25;
  const radius = (196 + (index % 3 - 1) * 9) * (1 - smooth(phase(progress, 0.16, 0.54)));
  return { x: ORIGIN.x + Math.cos(angle) * radius, y: ORIGIN.y + Math.sin(angle) * radius };
}

function container(width, height, radius, progress) {
  const amount = smooth(progress);
  const w = radius * 2 + (width - radius * 2) * amount;
  const h = radius * 2 + (height - radius * 2) * amount;
  return { x: (width - w) / 2, y: (height - h) / 2, width: w, height: h, radius: radius * (1 - amount) };
}

function draw(ctx, paths, width, height, p, dark, full, motion) {
  const ink = dark ? '#ffffff' : '#000000';
  const background = dark ? '#000000' : '#ffffff';
  const transparent = dark ? 'rgba(255,255,255,0)' : 'rgba(0,0,0,0)';
  const unit = Math.min(Math.min(width, height) * 0.65, 280) / 512;
  ctx.fillStyle = background;
  ctx.fillRect(0, 0, width, height);

  const expansion = phase(p, 0.67, 0.90);
  const box = container(width, height, 220 * unit, expansion);
  const edge = motion ? Math.max(0, Math.sin(expansion * Math.PI)) : 0;
  ctx.beginPath();
  ctx.roundRect(box.x, box.y, box.width, box.height, box.radius);
  ctx.fill();
  if (edge > 0) {
    ctx.strokeStyle = ink;
    ctx.lineWidth = 12;
    ctx.globalAlpha = edge * 0.035;
    ctx.stroke();
    ctx.lineWidth = 1;
    ctx.globalAlpha = edge * 0.18;
    ctx.stroke();
  }
  ctx.globalAlpha = 1;
  ctx.save();
  ctx.translate(width / 2 - 256 * unit, height / 2 - 256 * unit);
  ctx.scale(unit, unit);
  ctx.fillStyle = ink;
  ctx.strokeStyle = ink;
  ctx.lineCap = 'round';

  const circle = (x, y, radius, alpha = 1) => {
    ctx.globalAlpha = alpha;
    ctx.beginPath();
    ctx.arc(x, y, radius, 0, TAU);
    ctx.fill();
  };
  const morph = smooth(phase(p, 0.50, 0.66));
  if (p < 0.56) {
    const visible = smooth(phase(p, 0, 0.04)) * (1 - smooth(phase(p, 0.50, 0.56)));
    for (let index = 0; index < COUNT; index++) {
      const bubble = particlePosition(p, index);
      const radius = 10 + index % 3 * 1.5 + 3 * smooth(phase(p, 0.16, 0.54));
      if (full) for (let trail = 0; trail < 5; trail++) {
        const behind = particlePosition(Math.max(0, p - (trail + 1) * 0.0035), index);
        circle(behind.x, behind.y, radius * (1 - (trail + 1) / 7), visible * 0.10 * (1 - trail / 5));
      }
      ctx.save();
      ctx.translate(bubble.x, bubble.y);
      ctx.scale(radius * (full ? 4.5 : 3), radius * 4);
      const glow = ctx.createRadialGradient(0, 0, 0, 0, 0, 1);
      glow.addColorStop(0, dark ? `rgba(255,255,255,${full ? 0.20 : 0.12})` : `rgba(0,0,0,${full ? 0.20 : 0.12})`);
      glow.addColorStop(1, transparent);
      ctx.fillStyle = glow;
      circle(0, 0, 1, visible);
      ctx.restore();
      ctx.fillStyle = ink;
      circle(bubble.x, bubble.y, radius, visible);
    }
  }
  if (p >= 0.50) {
    let letter = paths.letter;
    if (morph < 1) {
      ctx.beginPath();
      paths.letterPoints.forEach((point, index) => {
        const round = paths.roundPoints[index];
        const x = round.x + (point.x - round.x) * morph;
        const y = round.y + (point.y - round.y) * morph;
        if (index === 0) ctx.moveTo(x, y); else ctx.lineTo(x, y);
      });
      ctx.closePath();
      letter = null;
    }
    ctx.globalAlpha = smooth(phase(p, 0.50, 0.54));
    if (letter) ctx.fill(letter); else ctx.fill();
    ctx.globalAlpha = morph;
    ctx.fill(paths.foot);
  }
  const ring = smooth(phase(p, 0.69, 0.83));
  ctx.globalAlpha = 1;
  if (ring > 0) {
    ctx.beginPath();
    ctx.arc(256, 252, 191, -Math.PI / 2, -Math.PI / 2 + TAU * ring);
    ctx.lineWidth = 6.5;
    ctx.stroke();
  }
  const orbit = smooth(phase(p, 0.74, 0.87));
  if (orbit > 0) {
    const { length, points } = paths.orbitSamples;
    if (orbit < 1) {
      ctx.lineWidth = 5;
      ctx.setLineDash([length * orbit, length + 1]);
      ctx.stroke(paths.orbitLine);
      ctx.setLineDash([]);
    } else ctx.fill(paths.orbit);
    const index = orbit * (points.length - 1);
    const a = points[Math.floor(index)];
    const b = points[Math.min(points.length - 1, Math.floor(index) + 1)];
    const head = { x: a.x + (b.x - a.x) * (index % 1), y: a.y + (b.y - a.y) * (index % 1) };
    const settle = smooth(phase(orbit, 0.85, 1));
    circle(head.x + (382 - head.x) * settle, head.y + (198 - head.y) * settle, 12 * orbit);
  }
  if (motion && p >= 0.65 && p <= 0.88) {
    const shine = smooth(phase(p, 0.65, 0.82));
    const alpha = smooth(phase(p, 0.65, 0.68)) * (1 - smooth(phase(p, 0.82, 0.88)));
    ctx.save();
    ctx.translate(256, 252);
    ctx.rotate(shine * TAU);
    ctx.translate(-256, -252);
    const brush = ctx.createConicGradient(0, 256, 252);
    [transparent, transparent, dark ? 'rgba(230,155,125,0.16)' : 'rgba(201,100,66,0.16)', ink, transparent]
      .forEach((color, index) => brush.addColorStop(index / 4, color));
    ctx.strokeStyle = brush;
    ctx.lineCap = 'butt';
    ctx.beginPath();
    ctx.arc(256, 252, 191, 0, TAU);
    ctx.lineWidth = 24;
    ctx.globalAlpha = alpha * 0.28;
    ctx.stroke();
    ctx.lineWidth = 9;
    ctx.globalAlpha = alpha;
    ctx.stroke();
    ctx.restore();
  }
  ctx.restore();
  ctx.globalAlpha = 1;
}

/** Mount autoplays. play() restarts, skip() hands off, destroy() releases everything. */
function mount(element, options = {}) {
  if (!element || element.nodeType !== 1) throw new TypeError('ElectronIntro.mount needs a container element.');
  const { theme = 'auto', variant = 'full', loop = false, onDone } = options;
  if (!['auto', 'light', 'dark'].includes(theme)) throw new TypeError('Invalid intro theme.');
  if (!['full', 'short'].includes(variant)) throw new TypeError('Invalid intro variant.');
  if (typeof loop !== 'boolean' || (onDone !== undefined && typeof onDone !== 'function')) {
    throw new TypeError('loop must be a boolean; onDone must be a function.');
  }
  const doc = element.ownerDocument;
  const win = doc.defaultView;
  const canvas = doc.createElement('canvas');
  const ctx = canvas.getContext('2d');
  if (!ctx) throw new Error('Canvas 2D is unavailable.');
  const paths = geometry(doc, win.Path2D);
  canvas.setAttribute('role', 'img');
  canvas.setAttribute('aria-label', 'Electron logo');
  canvas.textContent = 'Electron logo';
  canvas.style.cssText = 'display:block;width:100%;height:100%;pointer-events:none;';
  element.append(canvas);
  const scheme = win.matchMedia('(prefers-color-scheme: dark)');
  const reduced = win.matchMedia('(prefers-reduced-motion: reduce)');
  const duration = variant === 'full' ? FULL : SHORT;
  let width = 0, height = 0, dpr = 1, frame = 0, last = null, elapsed = 0;
  let active = false, destroyed = false, staticRun = false, skipAt = null;
  let skippedProgress = 0, progress = 0, exit = 0, generation = 0, resolution;

  function paint() {
    if (destroyed || width <= 0 || height <= 0) return;
    ctx.setTransform(dpr, 0, 0, dpr, 0, 0);
    draw(ctx, paths, width, height, progress, theme === 'dark' || (theme === 'auto' && scheme.matches), variant === 'full', !staticRun);
    canvas.style.opacity = String(1 - exit);
    canvas.style.transform = staticRun ? '' : `translateY(${-12 * exit}px)`;
  }
  function resize() {
    if (destroyed) return;
    const bounds = element.getBoundingClientRect();
    width = Math.max(0, bounds.width);
    height = Math.max(0, bounds.height);
    dpr = win.devicePixelRatio || 1;
    canvas.width = Math.round(width * dpr);
    canvas.height = Math.round(height * dpr);
    paint();
  }
  function schedule() {
    if (active && !destroyed && !doc.hidden && !frame) frame = win.requestAnimationFrame(tick);
  }
  function finish() {
    if (!active || destroyed) return;
    active = false;
    const ended = generation;
    if (onDone) onDone();
    // A callback may destroy or replay the instance. Never start a second clock.
    if (loop && !staticRun && !destroyed && generation === ended) play();
  }
  function tick(now) {
    frame = 0;
    if (!active || destroyed || doc.hidden) { last = null; return; }
    if (dpr !== (win.devicePixelRatio || 1)) resize();
    if (last !== null) elapsed += Math.max(0, now - last);
    last = now;
    if (staticRun) {
      progress = 1;
      exit = elapsed >= STATIC ? 1 : 0;
    } else {
      progress = skipAt === null ? clamp(elapsed / duration / (variant === 'full' ? 1 : 0.88)) : skippedProgress;
      exit = Math.max(smooth(phase(elapsed, duration - HANDOFF, duration)), skipAt === null ? 0 : smooth((elapsed - skipAt) / QUICK));
    }
    paint();
    if (exit >= 1) finish(); else schedule();
  }
  function play() {
    if (destroyed) return;
    if (frame) win.cancelAnimationFrame(frame);
    frame = 0;
    generation++;
    elapsed = 0;
    last = null;
    skipAt = null;
    exit = 0;
    staticRun = reduced.matches;
    progress = staticRun ? 1 : 0;
    active = true;
    paint();
    schedule();
  }
  function skip() {
    if (!active || destroyed || skipAt !== null) return;
    if (staticRun) { exit = 1; paint(); finish(); return; }
    skippedProgress = progress;
    skipAt = elapsed;
    schedule();
  }
  function visibility() {
    if (frame) win.cancelAnimationFrame(frame);
    frame = 0;
    last = null;
    schedule();
  }
  function motionChange() {
    if (reduced.matches && active && !staticRun) {
      staticRun = true;
      elapsed = 0;
      last = null;
      skipAt = null;
      progress = 1;
      exit = 0;
      paint();
      schedule();
    }
  }
  function schemeChange() { if (theme === 'auto') paint(); }
  function resolutionChange() {
    resolution.removeEventListener('change', resolutionChange);
    resize();
    resolution = win.matchMedia(`(resolution: ${win.devicePixelRatio || 1}dppx)`);
    resolution.addEventListener('change', resolutionChange);
  }
  const observer = new win.ResizeObserver(resize);
  observer.observe(element);
  doc.addEventListener('visibilitychange', visibility);
  scheme.addEventListener('change', schemeChange);
  reduced.addEventListener('change', motionChange);
  resolution = win.matchMedia(`(resolution: ${win.devicePixelRatio || 1}dppx)`);
  resolution.addEventListener('change', resolutionChange);
  resize();
  play();
  return {
    play, skip,
    destroy() {
      if (destroyed) return;
      destroyed = true;
      active = false;
      if (frame) win.cancelAnimationFrame(frame);
      observer.disconnect();
      doc.removeEventListener('visibilitychange', visibility);
      scheme.removeEventListener('change', schemeChange);
      reduced.removeEventListener('change', motionChange);
      resolution.removeEventListener('change', resolutionChange);
      canvas.remove();
    }
  };
}

export const ElectronIntro = Object.freeze({ mount });
export default ElectronIntro;
