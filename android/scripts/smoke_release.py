#!/usr/bin/env python3
"""Install and exercise a release APK on an explicitly selected emulator only."""

import argparse
import re
import subprocess
import sys
import time
import xml.etree.ElementTree as ET
from pathlib import Path


PACKAGE = "com.callscribe.app"
COMPONENT = f"{PACKAGE}/.MainActivity"


class EmulatorSmoke:
    def __init__(self, serial: str, output: Path):
        if not re.fullmatch(r"emulator-\d+", serial):
            raise ValueError("Select an emulator serial (emulator-NNNN); physical devices are refused.")
        self.serial = serial
        self.output = output
        self.output.mkdir(parents=True, exist_ok=True)

    def adb(self, *args: str, check: bool = True, timeout: int = 30):
        return subprocess.run(
            ["adb", "-s", self.serial, *args],
            text=True, capture_output=True, timeout=timeout, check=check,
        )

    def assert_healthy(self):
        crash = self.adb("logcat", "-d", "-b", "crash", "-v", "brief").stdout
        logcat = self.adb("logcat", "-d", "-b", "all", "-v", "brief").stdout
        (self.output / "crash.log").write_text(crash, encoding="utf-8")
        (self.output / "logcat.log").write_text(logcat, encoding="utf-8")
        if re.search(r"FATAL EXCEPTION", crash) or re.search(r"FATAL EXCEPTION", logcat):
            raise RuntimeError(f"CallScribe hit a FATAL EXCEPTION; see {self.output / 'logcat.log'}")
        if re.search(r"Process: com\.callscribe\.app(?:[,:\s]|$)", crash):
            raise RuntimeError(f"CallScribe crashed; see {self.output / 'crash.log'}")
        if not self.adb("shell", "pidof", PACKAGE, check=False).stdout.strip():
            raise RuntimeError("CallScribe process is not running.")

    def window(self, name: str):
        self.adb("shell", "uiautomator", "dump", "/sdcard/callscribe-smoke.xml")
        xml = self.adb("shell", "cat", "/sdcard/callscribe-smoke.xml").stdout
        (self.output / f"{name}.xml").write_text(xml, encoding="utf-8")
        return ET.fromstring(xml)

    def tap(self, labels: tuple[str, ...], name: str):
        # Use the visible accessibility label and its current bounds instead of
        # hard-coded coordinates tied to one emulator's screen size or density.
        for attempt in range(5):
            window = self.window(name)
            for node in window.iter("node"):
                if node.get("package") != PACKAGE or node.get("text") not in labels:
                    continue
                bounds = re.fullmatch(r"\[(\d+),(\d+)\]\[(\d+),(\d+)\]", node.get("bounds", ""))
                if bounds:
                    x1, y1, x2, y2 = map(int, bounds.groups())
                    if x2 > x1 and y2 > y1:
                        self.adb("shell", "input", "tap", str((x1 + x2) // 2), str((y1 + y2) // 2))
                        time.sleep(1)
                        self.assert_healthy()
                        return
            if attempt < 4:
                self.adb("shell", "input", "swipe", "300", "900", "300", "300", "300")
        raise RuntimeError(f"Onboarding control {labels!r} was not found in {name}.")

    def run(self, apk: Path):
        if self.adb("shell", "getprop", "ro.kernel.qemu").stdout.strip() != "1":
            raise RuntimeError("Selected device did not identify itself as an emulator.")
        if not apk.is_file():
            raise FileNotFoundError(apk)
        install = self.adb("install", "-r", str(apk.resolve()), timeout=120)
        print(install.stdout.strip(), flush=True)
        # Force a cold launch without clearing application data or uninstalling.
        self.adb("shell", "am", "force-stop", PACKAGE)
        self.adb("logcat", "-c")
        launch = self.adb("shell", "am", "start", "-W", "-n", COMPONENT)
        (self.output / "launch.log").write_text(launch.stdout + launch.stderr, encoding="utf-8")
        print(launch.stdout.strip(), flush=True)
        if "Status: ok" not in launch.stdout:
            raise RuntimeError("MainActivity did not start successfully.")
        time.sleep(10)
        self.assert_healthy()
        # A fresh CI emulator must show the first-run wizard. Exercise language
        # recomposition and the next screen containing the permission launcher.
        self.tap(("English",), "language")
        self.tap(("हिन्दी",), "hindi")
        self.tap(("English",), "english")
        self.tap(("Continue",), "continue")
        permissions = self.window("permissions")
        texts = {n.get("text") for n in permissions.iter("node")}
        # Required permissions and the recommended recorder step share one checklist group.
        actions = {"Allow", "Enable automatic import"}
        if "Let's get you ready" not in texts or "RECORDING SETUP" not in texts or not (actions & texts):
            raise RuntimeError("The permissions onboarding screen did not appear.")
        self.assert_healthy()
        print(f"PASS: release launched and advanced onboarding on {self.serial}.", flush=True)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("apk", type=Path)
    parser.add_argument("--serial", required=True, help="Explicit emulator serial; physical devices are refused")
    parser.add_argument("--output-dir", type=Path, default=Path("build/release-smoke"))
    args = parser.parse_args()
    try:
        EmulatorSmoke(args.serial, args.output_dir).run(args.apk)
    except (ValueError, RuntimeError, OSError, ET.ParseError, subprocess.SubprocessError) as error:
        print(f"FAIL: {error}", file=sys.stderr)
        if isinstance(error, subprocess.CalledProcessError):
            print(error.stdout or "", error.stderr or "", file=sys.stderr)
        return 1
    return 0


if __name__ == "__main__":
    sys.exit(main())
