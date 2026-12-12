#!/usr/bin/env python3
"""Record UI-6 cold starts and navigation on emulator-5554, preserving existing app data."""
import argparse
import json
from pathlib import Path
import shutil
import subprocess
import time

ROOT = Path(__file__).resolve().parents[1]
PACKAGE = "com.callscribe.app.dev"
TEST = f"{PACKAGE}.test/androidx.test.runner.AndroidJUnitRunner"


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--serial", required=True, choices=("emulator-5554",))
    args = parser.parse_args()
    adb_path = shutil.which("adb") or str(Path.home() / "Library/Android/sdk/platform-tools/adb")
    output = ROOT / "ux-review"
    output.mkdir(exist_ok=True)

    def adb(*command, timeout=60):
        return subprocess.run([adb_path, "-s", args.serial, *command], text=True, capture_output=True, check=True, timeout=timeout)

    def test(method, **arguments):
        command = ["shell", "am", "instrument", "-w", "-r", "-e", "class", f"com.callscribe.app.IntroMotionDeviceTest#{method}"]
        for key, value in arguments.items():
            command += ["-e", key, str(value)]
        result = adb(*command, TEST, timeout=120)
        (output / f"v2b-{method}.log").write_text(result.stdout + result.stderr)
        if "OK (1 test)" not in result.stdout:
            raise RuntimeError(result.stdout + result.stderr)

    def record(name, action):
        remote = f"/sdcard/{name}.mp4"
        process = subprocess.Popen([adb_path, "-s", args.serial, "shell", "screenrecord", "--size", "540x1200",
                                    "--bit-rate", "4000000", "--time-limit", "30", remote], stdout=subprocess.PIPE, stderr=subprocess.PIPE)
        try:
            time.sleep(0.5)
            action()
        finally:
            pids = adb("shell", "pidof", "screenrecord").stdout.split()
            for pid in pids:
                adb("shell", "kill", "-2", pid)
            stdout, stderr = process.communicate(timeout=15)
            if process.returncode:
                raise RuntimeError(f"screenrecord failed: {stdout!r} {stderr!r}")
            adb("pull", remote, str(output / f"{name}.mp4"))
        print(f"Recorded {name}", flush=True)

    assert adb("shell", "getprop", "ro.kernel.qemu").stdout.strip() == "1", "Emulator only"
    for apk in ("app/build/outputs/apk/debug/app-debug.apk", "app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk"):
        adb("install", "-r", str(ROOT / apk), timeout=120)
    keys = ("animator_duration_scale", "transition_animation_scale", "window_animation_scale")
    globals_before = {key: adb("shell", "settings", "get", "global", key).stdout.strip() for key in keys}
    night_before = adb("shell", "cmd", "uimode", "night").stdout.split(":")[-1].strip()
    evidence = {}
    adb("logcat", "-c")
    try:
        for key in keys:
            adb("shell", "settings", "put", "global", key, "1")
        for theme in ("light", "dark"):
            # Explicit app preferences must win even when the OS is the opposite theme.
            adb("shell", "cmd", "uimode", "night", "yes" if theme == "light" else "no")
            for variant in ("first", "repeat"):
                test("prepareCapture", theme=theme.upper(), first=str(variant == "first").lower())
                adb("shell", "am", "force-stop", PACKAGE)
                name = f"v2b-intro-{theme}-{variant}"
                def launch():
                    started = time.monotonic()
                    result = adb("shell", "am", "start", "-W", "-n", f"{PACKAGE}/com.callscribe.app.MainActivity")
                    (output / f"{name}-launch.log").write_text(result.stdout)
                    time.sleep(5.5 if variant == "first" else 4)
                    evidence[name] = {"theme": theme, "variant": variant, "recorded_after_launch_seconds": round(time.monotonic() - started, 3)}
                record(name, launch)
                # Locate the Compose skip hint: native splash time is variable on emulated GPUs.
                raw = subprocess.run(["ffmpeg", "-v", "error", "-i", str(output / f"{name}.mp4"),
                                      "-vf", "fps=40,scale=180:400", "-f", "rawvideo", "-pix_fmt", "rgb24", "-"],
                                     capture_output=True, check=True).stdout
                frame_size = 180 * 400 * 3
                intro_start = None
                for index in range(len(raw) // frame_size):
                    frame = raw[index * frame_size:(index + 1) * frame_size]
                    def pixel(x, y):
                        start = (y * 180 + x) * 3
                        return frame[start:start + 3]
                    background = pixel(8, 380)
                    contrast = max(abs(pixel(x, y)[c] - background[c]) for y in range(374, 388)
                                   for x in range(36, 144) for c in range(3))
                    if contrast > 40:
                        # Reject launcher/dialog frames: the intro's entire left edge is uniform.
                        if abs(sum(pixel(8, 100)) - sum(pixel(8, 300))) < 15:
                            intro_start = index / 40
                            break
                if intro_start is None:
                    raise RuntimeError(f"Intro skip hint was not captured in {name}")
                evidence[name]["compose_intro_start_seconds"] = intro_start
                # Include the full spiral, E formation and circle-to-rectangle expansion.
                fps = 6 if variant == "first" else 13
                # Select from the very same decoded frames as the hint detector. Seeking
                # into a variable-rate screenrecord can otherwise include stale splash frames.
                indices = [min(round((intro_start + 0.05 + index / fps) * 40), len(raw) // frame_size - 1)
                           for index in range(16)]
                sheet = b"".join(raw[index * frame_size:(index + 1) * frame_size] for index in indices)
                subprocess.run(["ffmpeg", "-y", "-v", "error", "-f", "rawvideo", "-pixel_format", "rgb24",
                                "-video_size", "180x400", "-framerate", "1", "-i", "-", "-vf", "tile=4x4",
                                "-frames:v", "1", str(output / f"{name}-frames.png")], input=sheet, check=True)
        test("prepareCapture", theme="DARK", first="false")
        for key in keys:
            adb("shell", "settings", "put", "global", key, "0")
        adb("shell", "am", "force-stop", PACKAGE)
        def reduced():
            adb("shell", "am", "start", "-W", "-n", f"{PACKAGE}/com.callscribe.app.MainActivity")
            time.sleep(1.5)
        record("v2b-intro-reduced-motion", reduced)
        for key in keys:
            adb("shell", "settings", "put", "global", key, "1")
        test("prepareCapture", theme="DARK", first="true")
        adb("shell", "am", "force-stop", PACKAGE)
        def skip():
            adb("shell", "am", "start", "-W", "-n", f"{PACKAGE}/com.callscribe.app.MainActivity")
            time.sleep(0.35)
            adb("shell", "input", "tap", "270", "600")
            time.sleep(0.6)
        record("v2b-intro-skip", skip)
        test("prepareCapture", theme="DARK", first="false")
        record("v2b-nav", lambda: test("navigateCapture"))
        crash = adb("logcat", "-d", "-b", "crash", "-v", "brief").stdout
        (output / "v2b-crash.log").write_text(crash)
        if "FATAL EXCEPTION" in crash:
            raise RuntimeError("Emulator crash: see v2b-crash.log")
        (output / "v2b-captures.json").write_text(json.dumps(evidence, indent=2) + "\n")
    finally:
        test("restoreCapture")
        for key, value in globals_before.items():
            if value == "null":
                adb("shell", "settings", "delete", "global", key)
            else:
                adb("shell", "settings", "put", "global", key, value)
        adb("shell", "cmd", "uimode", "night", night_before)


if __name__ == "__main__":
    main()
