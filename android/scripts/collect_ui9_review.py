#!/usr/bin/env python3
"""Collect full-size UI-9 evidence from emulator-5554, without contact sheets."""

import argparse
import json
import struct
import subprocess
from pathlib import Path


SCREENS = (
    "drawer-open", "drawer-footer", "appearance", "back-from-appearance",
    "calls-empty-phone", "calls-empty-whatsapp", "calls-items-phone", "calls-items-whatsapp",
)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--serial", choices=("emulator-5554",), default="emulator-5554")
    args = parser.parse_args()

    def adb(*parts):
        return subprocess.run(["adb", "-s", args.serial, *parts], check=True,
                              capture_output=True, text=True, timeout=60).stdout

    if adb("shell", "getprop", "ro.kernel.qemu").strip() != "1":
        raise RuntimeError("Emulator only")
    output = Path(__file__).resolve().parents[1] / "ux-review"
    output.mkdir(exist_ok=True)
    remote = "/sdcard/Android/data/com.callscribe.app.dev/files"
    captures = []
    for screen in SCREENS:
        for theme in ("light", "dark"):
            name = f"v2e-{screen}-{theme}"
            for extension in ("png", "xml"):
                adb("pull", f"{remote}/{name}.{extension}", str(output / f"{name}.{extension}"))
            png = (output / f"{name}.png").read_bytes()
            if png[:8] != b"\x89PNG\r\n\x1a\n" or struct.unpack(">II", png[16:24]) != (1080, 2400):
                raise RuntimeError(f"{name}: expected an original 1080×2400 PNG")
            captures.append({"screen": screen, "theme": theme, "file": f"{name}.png", "size": [1080, 2400]})
    extras = []
    for theme in ("light", "dark"):
        for screen in ("calls-phone", "calls-whatsapp", "drawer-footer", "calls-whatsapp-landscape"):
            landscape = screen.endswith("-landscape")
            name = (f"v2e-calls-whatsapp-{theme}-font200-landscape" if landscape else f"v2e-{screen}-{theme}-font200")
            for extension in ("png", "xml"):
                adb("pull", f"{remote}/{name}.{extension}", str(output / f"{name}.{extension}"))
            expected = (2400, 1080) if landscape else (1080, 2400)
            png = (output / f"{name}.png").read_bytes()
            if struct.unpack(">II", png[16:24]) != expected:
                raise RuntimeError(f"{name}: unexpected accessibility capture size")
            extras.append({"file": f"{name}.png", "size": list(expected), "fontScale": 2.0, "portraitWidthDp": 375})
    (output / "v2e-captures.json").write_text(json.dumps({"serial": args.serial, "captures": captures, "accessibility": extras}, indent=2) + "\n")
    print(f"PASS: {len(captures)} original 1080×2400 captures, {len(extras)} accessibility captures and matching trees from {args.serial}.")


if __name__ == "__main__":
    main()
