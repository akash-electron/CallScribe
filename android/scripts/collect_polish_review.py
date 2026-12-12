#!/usr/bin/env python3
"""Collect emulator-only UI-8 captures and make three complete contact sheets."""
import argparse
import json
import math
import re
import subprocess
from pathlib import Path

from PIL import Image, ImageDraw, ImageFont


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--serial", required=True, action="append", help="Explicit emulator; repeat to combine independent language runs")
    parser.add_argument("--require-complete", action="store_true", help="Fail unless every route has all four locale/theme captures")
    args = parser.parse_args()
    if any(not re.fullmatch(r"emulator-\d+", serial) for serial in args.serial):
        parser.error("An explicit emulator serial is required")

    output = Path(__file__).resolve().parents[1] / "ux-review"
    remote = "/sdcard/Android/data/com.callscribe.app.dev/files"
    names = set()
    for serial in args.serial:
        def adb(*parts):
            return subprocess.run(["adb", "-s", serial, *parts], check=True, capture_output=True, text=True, timeout=60).stdout
        if adb("shell", "getprop", "ro.kernel.qemu").strip() != "1":
            raise RuntimeError("Emulator only")
        found = sorted(name for name in adb("shell", "ls", remote).splitlines()
                       if re.fullmatch(r"v2d-[\w-]+\.(png|xml)", name))
        for name in found:
            adb("pull", f"{remote}/{name}", str(output / name))
        names.update(found)
    if args.require_complete:
        routes = ("intro", "setup-language", "setup-welcome", "setup-permissions", "setup-background-needed",
                  "setup-background-allowed", "setup-whatsapp", "setup-done", "home", "calls-phone", "calls-whatsapp",
                  "detail", "player", "settings", "appearance", "language", "phone-calls", "whatsapp", "test-audio",
                  "audio-matrix", "detection-log", "recording-rules", "notifications", "updates", "privacy",
                  "summary-sync", "about", "news", "lab", "self-adb", "shizuku-setup", "drawer")
        missing = [f"v2d-{route}-{language}-{theme}.png" for route in routes
                   for language in ("en", "hi") for theme in ("light", "dark")
                   if f"v2d-{route}-{language}-{theme}.png" not in names]
        large_routes = ("home", "appearance", "language", "phone-calls", "whatsapp", "recording-rules", "notifications",
                        "updates", "summary-sync", "about", "news", "settings", "drawer", "calls-phone", "calls-whatsapp",
                        "detail", "player", "test-audio", "audio-matrix", "detection-log", "privacy", "privacy-landscape-bottom",
                        "lab", "self-adb", "shizuku-sheet", "shizuku-setup", "setup-language", "setup-welcome",
                        "setup-permissions", "setup-background", "setup-whatsapp", "setup-done")
        missing += [f"v2d-{route}-{language}-{theme}-font200.png" for route in large_routes
                    for language in ("en", "hi") for theme in ("light", "dark")
                    if f"v2d-{route}-{language}-{theme}-font200.png" not in names]
        if missing:
            raise RuntimeError("Missing screen captures: " + ", ".join(missing))
    screens = [output / name for name in sorted(names) if name.endswith(".png") and "failure" not in name]
    # Keep each route's four language/theme combinations beside one another.
    groups = [[], [], []]
    for path in screens:
        route = re.sub(r"-(en|hi)-(light|dark)(-font200)?$", "", path.stem.removeprefix("v2d-"))
        index = 0 if route.startswith(("setup-", "intro", "home", "calls-")) else 1 if route in {
            "settings", "appearance", "language", "phone-calls", "whatsapp", "whatsapp-payments", "whatsapp-options",
            "notifications", "updates", "privacy", "privacy-landscape", "summary-sync", "drawer",
        } else 2
        groups[index].append(path)
    width, height, label, columns = 180, 400, 40, 8
    font = ImageFont.truetype("/System/Library/Fonts/Helvetica.ttc", 11)
    for number, paths in enumerate(groups, 1):
        sheet = Image.new("RGB", (columns * width, math.ceil(len(paths) / columns) * (height + label)), "#dddcd7")
        draw = ImageDraw.Draw(sheet)
        for index, path in enumerate(paths):
            x, y = index % columns * width, index // columns * (height + label)
            title = path.stem.removeprefix("v2d-")
            # Keep both the route and the language/theme legible in the contact sheet.
            draw.text((x + 4, y + 4), title[:26] + "\n" + title[26:], fill="#171717", font=font)
            with Image.open(path) as image:
                image.thumbnail((width, height))
                sheet.paste(image, (x + (width - image.width) // 2, y + label))
        sheet.save(output / f"v2d-preview-{number}.png")
    (output / "v2d-captures.json").write_text(json.dumps({"serials": args.serial, "screenshots": [p.name for p in screens]}, indent=2) + "\n")
    print(f"Collected {len(screens)} screenshots; created v2d-preview-1.png, v2d-preview-2.png, v2d-preview-3.png")


if __name__ == "__main__":
    main()
