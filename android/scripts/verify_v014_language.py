#!/usr/bin/env python3
"""Verify both language pickers, system sync and cold restart on emulator-5554 only."""
import os
import re
import subprocess
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
ADB = Path(os.environ.get("ANDROID_HOME", Path.home() / "Library/Android/sdk")) / "platform-tools/adb"
SERIAL = "emulator-5554"
PACKAGE = "com.callscribe.app.dev"


def adb(*args):
    return subprocess.run([str(ADB), "-s", SERIAL, *args], text=True, capture_output=True,
                          check=True, timeout=180).stdout


def test(method, output):
    result = adb("shell", "am", "instrument", "-w", "-r", "-e", "class",
                 f"com.callscribe.app.AppLanguageDeviceTest#{method}",
                 f"{PACKAGE}.test/androidx.test.runner.AndroidJUnitRunner")
    (output / f"{method}.txt").write_text(result, encoding="utf-8")
    assert "OK (1 test)" in result, result
    print(f"PASS: {method}", flush=True)


def main():
    assert adb("shell", "getprop", "ro.kernel.qemu").strip() == "1", "Emulator only"
    api = adb("shell", "getprop", "ro.build.version.sdk").strip()
    output = ROOT / f"build/language-device-api{api}"
    output.mkdir(parents=True, exist_ok=True)
    adb("install", "-r", str(ROOT / "app/build/outputs/apk/debug/app-debug.apk"))
    adb("install", "-r", str(ROOT / "app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk"))
    current = adb("shell", "cmd", "locale", "get-app-locales", PACKAGE)
    match = re.search(r"are \[(.*?)\]", current)
    assert match, current
    locales = match.group(1)
    # Instrumentation preserves the wizard keys; all recording data stays in place.
    try:
        test("setupPickerShowsSelectionImmediatelyAndSurvivesActivityRecreation", output)
        test("settingsPickerAndSystemAppLanguagesStayInSyncIncludingDefault", output)
        test("prepareHindiForColdRestart", output)
        adb("shell", "am", "force-stop", PACKAGE)
        assert "[hi]" in adb("shell", "cmd", "locale", "get-app-locales", PACKAGE)
        test("coldRestartRetainsHindiAndTheSelectedRadio", output)
        for name in ("setup-hindi", "setup-english", "settings-hindi", "system-english", "cold-restart"):
            for extension in ("png", "xml"):
                filename = f"v014-language-{name}.{extension}"
                adb("pull", f"/sdcard/Android/data/{PACKAGE}/files/{filename}", str(output / filename))
        print(f"PASS: language selection, system sync and cold restart on {SERIAL} (API {api}); {output}", flush=True)
    finally:
        try:
            test("restoreWizardAfterColdRestart", output)
        finally:
            adb("shell", "cmd", "locale", "set-app-locales", PACKAGE, *(["--locales", locales] if locales else []))


if __name__ == "__main__":
    main()
