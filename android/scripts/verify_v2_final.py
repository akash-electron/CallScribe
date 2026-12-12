#!/usr/bin/env python3
"""Capture UI-v2 main screens and verify flows on emulator-5554, preserving app data."""

import argparse
from pathlib import Path
import subprocess


ROOT = Path(__file__).resolve().parents[1]
PACKAGE = "com.callscribe.app.dev"


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--serial", required=True, choices=("emulator-5554",))
    parser.add_argument("--class", dest="test_class", default="FinalScreensDeviceTest",
                        choices=("FinalScreensDeviceTest", "FlowCallsDeviceTest", "RulesAboutDeviceTest"))
    args = parser.parse_args()

    def adb(*command, timeout=60):
        return subprocess.run(["adb", "-s", args.serial, *command], capture_output=True,
                              text=True, check=True, timeout=timeout)

    if adb("shell", "getprop", "ro.kernel.qemu").stdout.strip() != "1":
        raise RuntimeError("Emulator only")
    for apk in (ROOT / "app/build/outputs/apk/debug/app-debug.apk",
                ROOT / "app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk"):
        print(adb("install", "-r", str(apk), timeout=120).stdout, flush=True)
    adb("logcat", "-c")
    output = ROOT / "ux-review"
    output.mkdir(exist_ok=True)
    try:
        result = adb("shell", "am", "instrument", "-w", "-r", "-e", "class",
                     f"com.callscribe.app.{args.test_class}",
                     f"{PACKAGE}.test/androidx.test.runner.AndroidJUnitRunner", timeout=1200)
        (output / f"v2-final-{args.test_class}.log").write_text(result.stdout + result.stderr)
        print(result.stdout, flush=True)
        if "FAILURES" in result.stdout or "INSTRUMENTATION_FAILED" in result.stdout or "OK (" not in result.stdout:
            raise RuntimeError("Device verification failed; see its log and failure screenshot.")
    finally:
        prefixes = {"FinalScreensDeviceTest": ("v2-final-",), "FlowCallsDeviceTest": ("v2-flow-",),
                    "RulesAboutDeviceTest": ("v2-rules-", "v2-about")}[args.test_class]
        remote = f"/sdcard/Android/data/{PACKAGE}/files"
        for name in adb("shell", "ls", remote).stdout.splitlines():
            if name.startswith(prefixes) and name.endswith((".png", ".xml")):
                adb("pull", f"{remote}/{name}", str(output / name))
        crash = adb("logcat", "-d", "-b", "crash", "-v", "brief").stdout
        (output / f"v2-final-{args.test_class}-crash.log").write_text(crash)
        if "FATAL EXCEPTION" in crash:
            raise RuntimeError("Emulator reported a crash; see the saved crash log.")


if __name__ == "__main__":
    main()
