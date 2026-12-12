#!/usr/bin/env python3
"""Collect SettingsDrawerDeviceTest captures and build a frame sheet (requires Pillow)."""
import argparse
import re
import subprocess
from pathlib import Path

from PIL import Image, ImageDraw, ImageFont


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--serial", required=True)
    args = parser.parse_args()
    if not re.fullmatch(r"emulator-\d+", args.serial):
        parser.error("Only explicit emulator serials are accepted")

    def adb(*parts):
        return subprocess.run(["adb", "-s", args.serial, *parts], capture_output=True, text=True, check=True, timeout=60)

    if adb("shell", "getprop", "ro.kernel.qemu").stdout.strip() != "1":
        raise RuntimeError("An emulator is required")
    output = Path(__file__).resolve().parents[1] / "ux-review"
    output.mkdir(exist_ok=True)
    remote = "/sdcard/Android/data/com.callscribe.app.dev/files"
    names = adb("shell", "ls", remote).stdout.splitlines()
    for name in names:
        if re.fullmatch(r"v2c-[\w-]+\.(png|xml)", name):
            adb("pull", f"{remote}/{name}", str(output / name))
    screens = ("settings-root", "appearance", "phone-calls", "whatsapp", "updates", "drawer")
    width, height, label = 270, 600, 36
    sheet = Image.new("RGB", (len(screens) * width, 2 * (height + label)), "#e5e5e5")
    draw = ImageDraw.Draw(sheet)
    font = ImageFont.truetype("/System/Library/Fonts/Helvetica.ttc", 16)
    for row, theme in enumerate(("light", "dark")):
        for col, screen in enumerate(screens):
            path = output / f"v2c-{screen}-{theme}.png"
            with Image.open(path) as source:
                source.thumbnail((width, height))
                x = col * width + (width - source.width) // 2
                y = row * (height + label) + label
                sheet.paste(source, (x, y))
            draw.text((col * width + 8, row * (height + label) + 8), f"{screen} · {theme}", font=font, fill="#171717")
    path = output / "v2c-preview.png"
    sheet.save(path)
    print(path)


if __name__ == "__main__":
    main()
