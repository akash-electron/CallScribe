#!/usr/bin/env python3
"""Capture a release cold start on emulator-5554 without clearing app data."""
import argparse
import json
from pathlib import Path
import subprocess
import time


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("apk", type=Path)
    parser.add_argument("--label", required=True)
    parser.add_argument("--record", action="store_true")
    parser.add_argument("--user", default=0, type=int, help="Existing emulator user/profile (default 0)")
    args = parser.parse_args()
    if not args.label.replace("-", "").isalnum():
        parser.error("Use an alphanumeric label")
    output = Path("ux-review")
    output.mkdir(exist_ok=True)

    def adb(*command, timeout=30, check=True):
        return subprocess.run(["adb", "-s", "emulator-5554", *command],
                              capture_output=True, text=True, check=check, timeout=timeout)

    assert adb("shell", "getprop", "ro.kernel.qemu").stdout.strip() == "1", "Emulator only"
    adb("install", "-r", str(args.apk.resolve()), timeout=120)
    adb("shell", "am", "force-stop", "--user", str(args.user), "com.callscribe.app")
    adb("shell", "dumpsys", "gfxinfo", "com.callscribe.app", "reset")
    adb("logcat", "-c")
    recording = None
    remote = f"/sdcard/callscribe-intro-{args.label}.mp4"
    if args.record:
        recording = subprocess.Popen(["adb", "-s", "emulator-5554", "shell", "screenrecord",
                                      "--size", "540x1200", "--bit-rate", "4000000",
                                      "--time-limit", "12", remote], stdout=subprocess.PIPE, stderr=subprocess.PIPE)
        time.sleep(0.5)
    try:
        launch = adb("shell", "am", "start", "--user", str(args.user), "-W", "-n", "com.callscribe.app/.MainActivity")
        (output / f"intro-{args.label}-launch.txt").write_text(launch.stdout + launch.stderr)
        assert "Status: ok" in launch.stdout, launch.stdout
        time.sleep(7)
        gfx = adb("shell", "dumpsys", "gfxinfo", "com.callscribe.app").stdout
        (output / f"intro-{args.label}-gfxinfo.txt").write_text(gfx)
        crash = adb("logcat", "-d", "-b", "crash", "-v", "brief").stdout
        (output / f"intro-{args.label}-crash.txt").write_text(crash)
        assert "FATAL EXCEPTION" not in crash, "See crash capture"
        # Only startup timing/work tags; no call identities or private settings.
        logs = adb("logcat", "-d", "-v", "time", "Choreographer:I", "WM-WorkerWrapper:I",
                   "ActivityTaskManager:I", "ProfileInstaller:D", "*:S").stdout
        (output / f"intro-{args.label}-startup.txt").write_text(logs)
        print(launch.stdout.strip(), flush=True)
        print("\n".join(line.strip() for line in gfx.splitlines() if any(
            key in line for key in ("Total frames", "Janky frames", "percentile"))), flush=True)
    finally:
        if recording is not None:
            for pid in adb("shell", "pidof", "screenrecord", check=False).stdout.split():
                adb("shell", "kill", "-2", pid, check=False)
            _, error = recording.communicate(timeout=20)
            if recording.returncode:
                raise RuntimeError(error.decode())
            adb("pull", remote, str(output / f"intro-{args.label}.mp4"))
    metadata = {key: adb("shell", "getprop", key).stdout.strip() for key in
                ("ro.build.version.sdk", "ro.product.model", "ro.hardware.egl")}
    (output / f"intro-{args.label}-device.json").write_text(json.dumps(metadata, indent=2) + "\n")


if __name__ == "__main__":
    main()
