#!/usr/bin/env python3
"""Generate/push harmless OEM recording fixtures and verify import on emulator-5554 only."""
import pathlib
import subprocess
import argparse

ROOT = pathlib.Path(__file__).resolve().parents[1]
ADB = pathlib.Path.home() / "Library/Android/sdk/platform-tools/adb"
SERIAL = "emulator-5554"
PACKAGE = "com.callscribe.app.dev"
FOLDER = "/sdcard/Recordings/Record/Call/"
OUTPUT = ROOT / "ux-review"


def adb(*args):
    return subprocess.run([str(ADB), "-s", SERIAL, *args], check=True, text=True, capture_output=True).stdout


def test(method):
    output = adb("shell", "am", "instrument", "-w", "-r", "-e", "class",
                 f"com.callscribe.app.BuiltInImportDeviceTest#{method}",
                 f"{PACKAGE}.test/androidx.test.runner.AndroidJUnitRunner")
    print(output)
    assert "OK (1 test)" in output, output


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--resume", action="store_true", help="Recheck an already validated import installation; preserve its cutoff")
    options = parser.parse_args()
    assert adb("shell", "getprop", "ro.kernel.qemu").strip() == "1", "Emulator only"
    OUTPUT.mkdir(exist_ok=True)
    tone = ROOT / "build/v014-tone.m4a"
    subprocess.run(["ffmpeg", "-hide_banner", "-loglevel", "error", "-y", "-f", "lavfi", "-i",
                    "sine=frequency=440:duration=3", "-c:a", "aac", str(tone)], check=True)
    adb("install", "-r", str(ROOT / "app/build/outputs/apk/debug/app-debug.apk"))
    adb("install", "-r", str(ROOT / "app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk"))
    # A separate .dev package preserves the release app. This script never clears either app.
    adb("shell", "mkdir", "-p", FOLDER)
    if not options.resume:
        adb("push", str(tone), FOLDER + "Older Contact 2026-12-10 15-00-00.m4a")
        test("prepareImport")
        adb("push", str(tone), FOLDER + "Test Contact 2026-12-11 15-00-00.m4a")
        test("verifyAutomaticImport")
    # Preserve an existing fixture: replacing via adb can create a fresh MediaStore row.
    if "exists" not in adb("shell", f"if test -f '{FOLDER}Staging Contact 2026-12-11 15-00-00.m4a'; then echo exists; fi"):
        adb("push", str(tone), FOLDER + "Staging Contact 2026-12-11 15-00-00.m4a")
    test("verifyPersistedImportAndUiStates")
    for name in ("home-on", "older-offered", "calls", "home-off", "home-light", "home-hi", "advanced"):
        adb("pull", f"/sdcard/Android/data/{PACKAGE}/files/v014-import-{name}.png", str(OUTPUT / f"v014-import-{name}.png"))


if __name__ == "__main__":
    main()
