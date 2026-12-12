"""Assemble actual Playwright PNGs beside the supplied Android frame sheets."""
from pathlib import Path
import json
import re
from PIL import Image, ImageDraw

ROOT = Path(__file__).resolve().parents[1]
REPO = ROOT.parents[1]
REVIEW = ROOT / "review"


def assemble(theme, variant):
    sheet = Image.new("RGB", (720, 1600), "black" if theme == "dark" else "white")
    for i in range(16):
        with Image.open(REVIEW / f"{theme}-{variant}-{i:02d}.png") as frame:
            assert frame.size == (180, 400)
            sheet.paste(frame.convert("RGB"), ((i % 4) * 180, (i // 4) * 400))
    sheet.save(REVIEW / f"web-{theme}-{variant}-frames.png")
    return sheet


for theme in ("dark", "light"):
    comparison = Image.new("RGB", (1440, 3312), "#e8e8e8")
    draw = ImageDraw.Draw(comparison)
    for row, (variant, android_variant) in enumerate((("full", "first"), ("short", "repeat"))):
        y = row * 1656
        draw.text((16, y + 12), f"ANDROID / {android_variant} (recorded frames, native chrome)", fill="black")
        draw.text((736, y + 12), f"WEB / {variant} (uniform public-API frame samples)", fill="black")
        source = REPO / f"android/ux-review/v2b-intro-{theme}-{android_variant}-frames.png"
        with Image.open(source) as android:
            comparison.paste(android.convert("RGB").resize((720, 1600), Image.Resampling.LANCZOS), (0, y + 40))
        comparison.paste(assemble(theme, variant), (720, y + 40))
    comparison.save(REVIEW / f"compare-{theme}.png")

# Source path equality is useful here: the mark must come from the app, not a
# visually similar glyph. Pixel comparisons above retain native chrome/timing.
kotlin = (REPO / "android/app/src/main/java/com/callscribe/app/ui/IntroScreen.kt").read_text()
web = (ROOT / "electron-intro.js").read_text()
paths = re.findall(r'val (letter|foot|orbit|orbitLine) = path\("([^\"]+)"\)', kotlin)
assert len(paths) == 4
for name, path in paths:
    assert path in web, f"Original Android path differs: {name}"

# At the early key frame, the seven independently visible particle cores must
# survive the port. Count connected high-contrast regions, ignoring the glow.
for theme in ("dark", "light"):
    with Image.open(REVIEW / f"{theme}-particles.png") as frame:
        pixels = frame.convert("L")
        width, height = pixels.size
        data = pixels.load()
        seen = set()
        components = []
        for y in range(height):
            for x in range(width):
                visible = data[x, y] > 200 if theme == "dark" else data[x, y] < 55
                if not visible or (x, y) in seen:
                    continue
                pending = [(x, y)]
                seen.add((x, y))
                count = 0
                while pending:
                    px, py = pending.pop()
                    count += 1
                    for nx, ny in ((px-1, py), (px+1, py), (px, py-1), (px, py+1)):
                        if not (0 <= nx < width and 0 <= ny < height) or (nx, ny) in seen:
                            continue
                        core = data[nx, ny] > 200 if theme == "dark" else data[nx, ny] < 55
                        if core:
                            seen.add((nx, ny))
                            pending.append((nx, ny))
                if count > 4:
                    components.append(count)
        assert len(components) == 7, (theme, components)

(REVIEW / "geometry-checks.json").write_text(json.dumps({
    "exactAndroidPaths": [name for name, _ in paths],
    "visibleParticleCores": {"dark": 7, "light": 7},
    "comparison": "Android first/repeat beside web full/short; not synchronized pixel diffs"
}, indent=2) + "\n")
print("Original paths match; seven particle cores in both themes; comparison sheets saved.")
