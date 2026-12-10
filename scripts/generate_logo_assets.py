#!/usr/bin/env python3
"""Regenerate CallScribe branding with Pillow; no app, network or device access."""

from __future__ import annotations

from pathlib import Path
import shutil
import subprocess
import sys
import tempfile

from PIL import Image, ImageDraw, ImageFilter, ImageFont, ImageOps


ROOT = Path(__file__).resolve().parents[1]
ASSETS = ROOT / "assets"
WEB = ROOT / "desktop/callscribe/web"
ICONS = ROOT / "desktop/callscribe/icons"
RES = ROOT / "android/app/src/main/res"
DENSITIES = {"ldpi": 0.75, "mdpi": 1, "tvdpi": 4 / 3, "hdpi": 1.5, "xhdpi": 2, "xxhdpi": 3, "xxxhdpi": 4}
ICO_SIZES = [(size, size) for size in (16, 24, 32, 48, 64, 128, 256)]


def save(image: Image.Image, path: Path) -> None:
    path.parent.mkdir(parents=True, exist_ok=True)
    image.save(path, optimize=True)


def place_mark(mark: Image.Image, size: int, width: int) -> Image.Image:
    foreground = ImageOps.contain(mark, (width, width), Image.Resampling.LANCZOS)
    canvas = Image.new("RGBA", (size, size))
    canvas.alpha_composite(foreground, ((size - foreground.width) // 2, (size - foreground.height) // 2))
    return canvas


def adaptive_foreground(mark: Image.Image) -> Image.Image:
    # The 66dp safe zone is a circle, not just a 66dp bounding square. Fit all
    # visible pixels inside a 64dp circle, leaving 1dp for resampling at its edge.
    alpha = mark.getchannel("A")
    cx, cy = (alpha.width - 1) / 2, (alpha.height - 1) / 2
    radius = max(((x - cx) ** 2 + (y - cy) ** 2) ** 0.5
                 for y in range(alpha.height) for x in range(alpha.width) if alpha.getpixel((x, y)) > 16)
    return place_mark(mark, 432, int(mark.width * 128 / radius))


def mac_icon(logo: Image.Image) -> None:
    with tempfile.TemporaryDirectory(prefix="callscribe-icons-") as scratch:
        iconset = Path(scratch) / "CallScribe.iconset"
        iconset.mkdir()
        for points in (16, 32, 128, 256, 512):
            for scale in (1, 2):
                pixels = points * scale
                suffix = "@2x" if scale == 2 else ""
                save(logo.resize((pixels, pixels), Image.Resampling.LANCZOS),
                     iconset / f"icon_{points}x{points}{suffix}.png")
        if sys.platform == "darwin" and shutil.which("iconutil"):
            subprocess.run(["iconutil", "-c", "icns", str(iconset), "-o", str(ASSETS / "CallScribe.icns")], check=True)
        else:
            logo.save(ASSETS / "CallScribe.icns", sizes=[(size, size) for size in (16, 32, 64, 128, 256, 512, 1024)])


def social_preview(logo: Image.Image) -> None:
    image = Image.new("RGB", (1280, 640), "black")
    image.paste(logo.resize((420, 420), Image.Resampling.LANCZOS), (60, 110))
    draw = ImageDraw.Draw(image)
    draw.text((530, 205), "CallScribe", font=ImageFont.load_default(size=84), fill="white")
    font = ImageFont.load_default(size=34)
    draw.text((534, 325), "Free, private AI call recorder", font=font, fill="white")
    draw.text((534, 378), "· Mac · Windows · Android", font=font, fill="white")
    save(image, ASSETS / "social-preview.png")


def preview_icons() -> None:
    image = Image.new("RGB", (1280, 880), "#171717")
    draw = ImageDraw.Draw(image)
    title = ImageFont.load_default(size=30)
    label = ImageFont.load_default(size=21)
    draw.text((36, 24), "CallScribe · generated icon preview", font=title, fill="white")
    samples = [("macOS · decoded ICNS", ASSETS / "CallScribe.icns"),
               ("Windows · decoded ICO", ASSETS / "CallScribe.ico"),
               ("Android · xxxhdpi mipmap", RES / "mipmap-xxxhdpi/ic_launcher.png"),
               ("Android · round mipmap", RES / "mipmap-xxxhdpi/ic_launcher_round.png")]
    for index, (name, path) in enumerate(samples):
        x = 36 + index * 312
        draw.text((x, 91), name, font=label, fill="white")
        with Image.open(path) as icon:
            icon.thumbnail((240, 240), Image.Resampling.LANCZOS)
            image.paste(icon, (x + 20, 135), icon if icon.mode == "RGBA" else None)
    draw.text((36, 420), "Adaptive / themed", font=label, fill="white")
    draw.text((36, 449), "66dp safe zone", font=label, fill="white")
    with Image.open(RES / "drawable-xxxhdpi/ic_launcher_foreground.png") as foreground:
        adaptive = Image.new("RGBA", foreground.size, "black")
        adaptive.alpha_composite(foreground)
        mask = Image.new("L", foreground.size)
        ImageDraw.Draw(mask).ellipse((0, 0, 431, 431), fill=255)
        adaptive.putalpha(mask)
        adaptive.thumbnail((240, 240), Image.Resampling.LANCZOS)
        image.paste(adaptive, (40, 476), adaptive)
        ImageDraw.Draw(image).ellipse((40 + 240 * 21 / 108, 476 + 240 * 21 / 108,
                                      40 + 240 * 87 / 108, 476 + 240 * 87 / 108), outline="#777777")
    draw.text((370, 420), "Menu bar · native sizes 16 / 22 / 32", font=label, fill="white")
    for row, background in enumerate(("#f3f3f3", "#252525")):
        top = 480 + row * 108
        draw.rounded_rectangle((370, top, 1210, top + 80), radius=10, fill=background)
        with Image.open(ASSETS / "tray-template.png") as template, Image.open(ASSETS / "tray.png") as windows:
            for index, size in enumerate((16, 22, 32)):
                icon = template.resize((size, size), Image.Resampling.LANCZOS)
                if row == 0:  # NSImage template rendering supplies the system tint.
                    alpha = icon.getchannel("A")
                    icon = Image.new("RGBA", icon.size, "black")
                    icon.putalpha(alpha)
                image.paste(icon, (410 + index * 160, top + (80 - size) // 2), icon)
            windows = windows.resize((24, 24), Image.Resampling.LANCZOS)
            image.paste(windows, (880, top + 28), windows)
        draw.text((930, top + 27), "Windows tray", font=label, fill="black" if row == 0 else "white")
    draw.text((36, 797), "Source: owner-provided logo · black launcher background · transparent E + orbit template", font=label, fill="white")
    save(image, ASSETS / "preview-icons.png")


def main() -> None:
    with Image.open(ASSETS / "logo-source.jpg") as source:
        # Remove JPEG speckle while retaining antialiased edges and the black field.
        luminance = source.convert("L").point(lambda value: round(max(0, min(255, (value - 12) * 255 / 231))))
    logo = luminance.convert("RGB").resize((1024, 1024), Image.Resampling.LANCZOS)
    for size, filename in ((1024, "logo.png"), (512, "logo-512.png"), (256, "logo-256.png")):
        save(logo.resize((size, size), Image.Resampling.LANCZOS), ASSETS / filename)

    # Extract the original E + orbit; omit the enclosing circle on tiny templates.
    alpha = luminance.crop((235, 315, 848, 720))
    alpha = alpha.crop(alpha.point(lambda value: 255 if value > 24 else 0).getbbox())
    mark = Image.new("RGBA", alpha.size, "white")
    mark.putalpha(alpha)
    template = place_mark(mark, 256, 232)
    template.putalpha(template.getchannel("A").filter(ImageFilter.MaxFilter(3)))
    save(template.resize((64, 64), Image.Resampling.LANCZOS), ASSETS / "tray-template.png")
    # Windows does not tint template images. A thin black keyline keeps the white
    # silhouette legible on light taskbars while the rest stays transparent.
    windows_tray = Image.new("RGBA", template.size, "black")
    windows_tray.putalpha(template.getchannel("A").filter(ImageFilter.MaxFilter(13)))
    windows_tray.alpha_composite(template)
    save(windows_tray.resize((64, 64), Image.Resampling.LANCZOS), ASSETS / "tray.png")
    mac_icon(logo)
    logo.save(ASSETS / "CallScribe.ico", sizes=ICO_SIZES)
    WEB.mkdir(parents=True, exist_ok=True)
    ICONS.mkdir(parents=True, exist_ok=True)
    shutil.copyfile(ASSETS / "logo-256.png", WEB / "logo.png")
    shutil.copyfile(ASSETS / "CallScribe.ico", WEB / "favicon.ico")
    for name in ("tray-template.png", "tray.png"):
        shutil.copyfile(ASSETS / name, ICONS / name)

    foreground = adaptive_foreground(mark)
    for density, scale in DENSITIES.items():
        size = round(48 * scale)
        legacy = logo.resize((size, size), Image.Resampling.LANCZOS).convert("RGBA")
        corner_mask = Image.new("L", (size * 4, size * 4))
        ImageDraw.Draw(corner_mask).rounded_rectangle((0, 0, size * 4 - 1, size * 4 - 1),
                                                     radius=size * 0.8, fill=255)
        legacy.putalpha(corner_mask.resize((size, size), Image.Resampling.LANCZOS))
        save(legacy, RES / f"mipmap-{density}/ic_launcher.png")
        mask = Image.new("L", (size * 4, size * 4))
        ImageDraw.Draw(mask).ellipse((0, 0, size * 4 - 1, size * 4 - 1), fill=255)
        rounded = legacy.convert("RGBA")
        rounded.putalpha(mask.resize((size, size), Image.Resampling.LANCZOS))
        save(rounded, RES / f"mipmap-{density}/ic_launcher_round.png")
        pixels = round(108 * scale)
        save(foreground.resize((pixels, pixels), Image.Resampling.LANCZOS),
             RES / f"drawable-{density}/ic_launcher_foreground.png")
    social_preview(logo)
    preview_icons()
    print("Generated desktop, web, Android and social assets; preview: assets/preview-icons.png")


if __name__ == "__main__":
    main()
