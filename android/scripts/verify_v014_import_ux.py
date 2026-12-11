#!/usr/bin/env python3
"""Exercise skipped setup, one-tap permission recovery and cold-open import on emulator-5554."""
import subprocess
import time
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
ADB = Path.home() / "Library/Android/sdk/platform-tools/adb"
SERIAL = "emulator-5554"
PACKAGE = "com.callscribe.app.dev"
FOLDER = "/sdcard/Recordings/Record/Call/"
OUTPUT = ROOT / "build/import-ux-device"


def adb(*args):
    return subprocess.run([str(ADB), "-s", SERIAL, *args], text=True, capture_output=True, check=True, timeout=120).stdout


def test(method, prefix):
    output = adb("shell", "am", "instrument", "-w", "-r", "-e", "class",
                 f"com.callscribe.app.ImportUxDeviceTest#{method}", "-e", "fixturePrefix", prefix,
                 f"{PACKAGE}.test/androidx.test.runner.AndroidJUnitRunner")
    print(output, flush=True)
    assert "OK (1 test)" in output, output


def main():
    assert adb("shell", "getprop", "ro.kernel.qemu").strip() == "1", "Emulator only"
    OUTPUT.mkdir(parents=True, exist_ok=True)
    tone = OUTPUT / "tone.m4a"
    subprocess.run(["ffmpeg", "-hide_banner", "-loglevel", "error", "-y", "-f", "lavfi", "-i",
                    "sine=frequency=440:duration=3", "-c:a", "aac", str(tone)], check=True)
    prefix = f"ImportUX-{int(time.time())}"
    adb("install", "-r", str(ROOT / "app/build/outputs/apk/debug/app-debug.apk"))
    adb("install", "-r", str(ROOT / "app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk"))
    for permission in ("RECORD_AUDIO", "POST_NOTIFICATIONS"):
        adb("shell", "pm", "grant", PACKAGE, f"android.permission.{permission}")
    adb("shell", "pm", "revoke", PACKAGE, "android.permission.READ_MEDIA_AUDIO")
    adb("shell", "pm", "clear-permission-flags", PACKAGE, "android.permission.READ_MEDIA_AUDIO", "user-set", "user-fixed")
    adb("shell", "mkdir", "-p", FOLDER)
    adb("push", str(tone), f"{FOLDER}{prefix}-recent.m4a")
    test("skippedSetupShowsPermissionFixAndGrantImportsTheLastDayImmediately", prefix)
    # Publish while the app is stopped so its observer cannot import before startup.
    adb("shell", "am", "force-stop", PACKAGE)
    path = f"{FOLDER}{prefix}-open.m4a"
    adb("push", str(tone), path)
    result = adb("shell", "content", "call", "--uri", "content://media", "--method", "scan_file", "--arg", path)
    # Android 17 parcels the result lazily instead of printing its media URI.
    assert result.startswith("Result: Bundle["), result
    test("coldOpenImportsAPublishedRecordingWithoutWaitingForThePeriodicWorker", prefix)
    for name in ("recommended", "reminder", "permission-warning", "grant-imported", "cold-open"):
        for extension in ("png", "xml"):
            filename = f"v014-import-ux-{name}.{extension}"
            adb("pull", f"/sdcard/Android/data/{PACKAGE}/files/{filename}", str(OUTPUT / filename))
    print(f"PASS: import UX on {SERIAL}; evidence: {OUTPUT}", flush=True)


if __name__ == "__main__":
    main()
