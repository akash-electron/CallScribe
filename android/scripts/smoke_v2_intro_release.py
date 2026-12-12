#!/usr/bin/env python3
"""Run the UI-5 release smoke in its isolated AVD after other emulator checks finish."""
import os
from pathlib import Path
import subprocess
import time

ROOT = Path(__file__).resolve().parents[1]
SDK = Path.home() / "Library/Android/sdk"
ADB = SDK / "platform-tools/adb"


def main():
    # The AVD is generated locally under build/; no user AVD data is cleared.
    avds = ROOT / "build/ui5-avds"
    if not (avds / "callscribe-ui5.ini").exists():
        raise RuntimeError("Create the isolated callscribe-ui5 AVD in build/ui5-avds first")
    selected = subprocess.run([str(ADB), "-s", "emulator-5554", "shell", "getprop", "ro.kernel.qemu"],
                              capture_output=True, text=True)
    if selected.returncode == 0:
        raise RuntimeError("emulator-5554 must be stopped before isolated release smoke")
    env = dict(os.environ, ANDROID_AVD_HOME=str(avds),
               PATH=str(SDK / "platform-tools") + os.pathsep + os.environ["PATH"])
    log = (ROOT / "build/ui5-release-emulator.log").open("w")
    emulator = subprocess.Popen([str(SDK / "emulator/emulator"), "-avd", "callscribe-ui5", "-port", "5554",
                                 "-no-window", "-no-audio", "-no-boot-anim", "-no-snapshot"], env=env, stdout=log, stderr=subprocess.STDOUT)
    try:
        subprocess.run([str(ADB), "-s", "emulator-5554", "wait-for-device"], check=True, timeout=120)
        deadline = time.monotonic() + 120
        while subprocess.run([str(ADB), "-s", "emulator-5554", "shell", "getprop", "sys.boot_completed"],
                             capture_output=True, text=True, timeout=10).stdout.strip() != "1":
            if time.monotonic() > deadline:
                raise RuntimeError("Isolated emulator did not boot")
            time.sleep(2)
        subprocess.run(["python3", "scripts/smoke_release.py", "build/ui5-release-emulator.apk", "--serial", "emulator-5554",
                        "--output-dir", "build/ui5-release-smoke"], env=env, cwd=ROOT, check=True, timeout=600)
    finally:
        subprocess.run([str(ADB), "-s", "emulator-5554", "emu", "kill"], capture_output=True, timeout=15)
        emulator.wait(timeout=30)
        log.close()


if __name__ == "__main__":
    main()
