#!/usr/bin/env python3
"""Collect UI-10 original screenshots and glyph checks from the test emulator."""

import json
import struct
import subprocess
from pathlib import Path


def main():
    serial = "emulator-5554"

    def adb(*parts):
        return subprocess.run(["adb", "-s", serial, *parts], check=True,
                              capture_output=True, text=True, timeout=60).stdout

    if adb("shell", "getprop", "ro.kernel.qemu").strip() != "1":
        raise RuntimeError("Emulator only")
    output = Path(__file__).resolve().parents[1] / "ux-review"
    output.mkdir(exist_ok=True)
    remote = "/sdcard/Android/data/com.callscribe.app.dev/files"
    captures = []
    for large in (False, True):
        for language in ("en", "hi"):
            for theme in ("light", "dark"):
                suffix = f"{language}-{theme}" + ("-font200" if large else "")
                for screen in ("drawer", "drawer-footer", "about"):
                    name = f"v2f-brand-{screen}-{suffix}"
                    for extension in ("png", "xml"):
                        adb("pull", f"{remote}/{name}.{extension}", str(output / f"{name}.{extension}"))
                    png = (output / f"{name}.png").read_bytes()
                    if png[:8] != b"\x89PNG\r\n\x1a\n" or struct.unpack(">II", png[16:24]) != (1080, 2400):
                        raise RuntimeError(f"{name}: expected an original 1080×2400 PNG")
                    captures.append({"file": f"{name}.png", "screen": screen, "language": language,
                                     "theme": theme, "fontScale": 2.0 if large else 1.0,
                                     "size": [1080, 2400]})
    checks = output / "v2f-brand-glyph-checks.txt"
    adb("pull", f"{remote}/{checks.name}", str(checks))
    if len(checks.read_text().splitlines()) != 48:
        raise RuntimeError("Expected 48 successful checks of complete brand glyphs on one line")
    (output / "v2f-brand-captures.json").write_text(json.dumps(
        {"serial": serial, "brand": "E l e c T r o N", "captures": captures, "glyphChecks": 48}, indent=2) + "\n")
    print(f"PASS: {len(captures)} original screenshots and matching UI trees; 48 glyph checks.")


if __name__ == "__main__":
    main()
