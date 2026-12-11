#!/usr/bin/env python3
"""Verify update Settings and installer consent on emulator-5554; never confirm installation."""
import pathlib
import re
import subprocess

ROOT = pathlib.Path(__file__).resolve().parents[1]
ADB = pathlib.Path.home() / "Library/Android/sdk/platform-tools/adb"
SERIAL = "emulator-5554"
PACKAGE = "com.callscribe.app.dev"


def adb(*args):
    return subprocess.run([str(ADB), "-s", SERIAL, *args], check=True, capture_output=True, text=True).stdout


def main():
    assert adb("shell", "getprop", "ro.kernel.qemu").strip() == "1", "Emulator only"
    adb("install", "-r", str(ROOT / "app/build/outputs/apk/debug/app-debug.apk"))
    adb("install", "-r", str(ROOT / "app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk"))
    previous = adb("shell", "appops", "get", PACKAGE, "REQUEST_INSTALL_PACKAGES")
    mode = re.search(r"REQUEST_INSTALL_PACKAGES: (\w+)", previous)
    previous_mode = mode.group(1) if mode else "default"
    # Android kills the app when this permission changes. Set/restore outside instrumentation.
    adb("shell", "appops", "set", PACKAGE, "REQUEST_INSTALL_PACKAGES", "allow")
    try:
        result = adb("shell", "am", "instrument", "-w", "-r", "-e", "class", "com.callscribe.app.UpdateDeviceTest",
                     f"{PACKAGE}.test/androidx.test.runner.AndroidJUnitRunner")
    finally:
        adb("shell", "appops", "set", PACKAGE, "REQUEST_INSTALL_PACKAGES", previous_mode)
    output = ROOT / "ux-review"
    output.mkdir(exist_ok=True)
    (output / "v014-update-device.log").write_text(result)
    print(result)
    # Keep available screenshots even when a later assertion fails.
    for name in ("v014-update", "v014-update-installer"):
        source = f"/sdcard/Android/data/{PACKAGE}/files/{name}.png"
        exists = subprocess.run([str(ADB), "-s", SERIAL, "shell", "test", "-f", source], capture_output=True).returncode == 0
        if exists:
            adb("pull", source, str(output / f"{name}.png"))
    assert "OK (1 test)" in result, "See ux-review/v014-update-device.log"


if __name__ == "__main__":
    main()
