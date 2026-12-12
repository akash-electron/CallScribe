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


class EmulatorSmoke:
    def __init__(self, serial: str, output: Path, package: str = PACKAGE):
        if not re.fullmatch(r"emulator-\d+", serial):
            raise ValueError("Select an emulator serial (emulator-NNNN); physical devices are refused.")
        if package not in (PACKAGE, f"{PACKAGE}.dev"):
            raise ValueError("Select the release or debug CallScribe package.")
        self.serial = serial
        self.package = package
        self.component = f"{package}/com.callscribe.app.MainActivity"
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
        if re.search(rf"Process: {re.escape(self.package)}(?:[,:\s]|$)", crash):
            raise RuntimeError(f"CallScribe crashed; see {self.output / 'crash.log'}")
        if not self.adb("shell", "pidof", self.package, check=False).stdout.strip():
            raise RuntimeError("CallScribe process is not running.")

    def window(self, name: str):
        self.adb("shell", "uiautomator", "dump", "/sdcard/callscribe-smoke.xml")
        xml = self.adb("shell", "cat", "/sdcard/callscribe-smoke.xml").stdout
        (self.output / f"{name}.xml").write_text(xml, encoding="utf-8")
        return ET.fromstring(xml)

    def tap(self, labels: tuple[str, ...], name: str, scroll_clear: bool = False):
        # Use the visible accessibility label and its current bounds instead of
        # hard-coded coordinates tied to one emulator's screen size or density.
        for attempt in range(10):
            window = self.window(name)
            for node in window.iter("node"):
                if (node.get("package") != self.package or node.get("enabled") == "false" or
                        not ({node.get("text"), node.get("content-desc")} & set(labels))):
                    continue
                bounds = re.fullmatch(r"\[(\d+),(\d+)\]\[(\d+),(\d+)\]", node.get("bounds", ""))
                if bounds:
                    x1, y1, x2, y2 = map(int, bounds.groups())
                    if x2 > x1 and y2 > y1:
                        _, top, _, bottom = self.app_bounds(window)
                        if scroll_clear and y2 > top + (bottom - top) * 0.85:
                            break
                        self.adb("shell", "input", "tap", str((x1 + x2) // 2), str((y1 + y2) // 2))
                        time.sleep(1)
                        self.assert_healthy()
                        return
            if attempt < 9:
                self.scroll(window)
        raise RuntimeError(f"Control {labels!r} was not found in {name}.")

    def app_bounds(self, window):
        bounds = []
        for node in window.iter("node"):
            if node.get("package") == self.package:
                match = re.fullmatch(r"\[(\d+),(\d+)\]\[(\d+),(\d+)\]", node.get("bounds", ""))
                if match:
                    bounds.append(tuple(map(int, match.groups())))
        if not bounds:
            raise RuntimeError("Cannot determine the app window size.")
        return min(b[0] for b in bounds), min(b[1] for b in bounds), max(b[2] for b in bounds), max(b[3] for b in bounds)

    def scroll(self, window):
        x1, y1, x2, y2 = self.app_bounds(window)
        self.adb("shell", "input", "swipe", str((x1 + x2) // 2), str(y1 + (y2 - y1) * 3 // 4),
                 str((x1 + x2) // 2), str(y1 + (y2 - y1) // 3), "300")

    def ensure_language(self):
        # Repeated smoke runs preserve application data. Resume a partially finished
        # wizard with Back, or reopen it through the real Settings control.
        titles = {"Choose your language", "अपनी भाषा चुनें"}
        for attempt in range(6):
            window = self.window(f"setup-entry-{attempt}")
            texts = {node.get("text") for node in window.iter("node") if node.get("package") == self.package}
            if titles & texts:
                return
            if {"Continue", "Go to Home", "आगे बढ़ें", "होम पर जाएँ"} & texts:
                self.adb("shell", "input", "keyevent", "KEYCODE_BACK")
                time.sleep(0.4)
                continue
            self.tap(("Settings", "सेटिंग्स"), "open-settings")
            self.tap(("Phone calls", "फ़ोन कॉल", "फ़ोन कॉल्स"), "phone-call-settings", scroll_clear=True)
            self.tap(("Open setup wizard", "सेटअप विज़ार्ड खोलें"), "reopen-setup")
        raise RuntimeError("Could not reopen the Language page without clearing application data.")

    def skip_intro(self, launch_started: float):
        # Capped frame progress has a 4s first / 2.5s repeat hard deadline from first draw.
        # Tap its accessible
        # control if it is still present; a completed/reduced-motion intro is fine.
        window = self.window("intro")
        labels = {"Tap anywhere to skip", "Skip intro", "छोड़ने के लिए कहीं भी टैप करें", "इंट्रो छोड़ें"}
        for node in window.iter("node"):
            if node.get("package") != self.package:
                continue
            if node.get("text") not in labels and node.get("content-desc") not in labels:
                continue
            # uiautomator dump waits for idle. Its label can already be stale by
            # the time it returns: tapping then could hit the wizard underneath.
            # Only tap before even the short intro can finish.
            if time.monotonic() - launch_started >= 0.7:
                break
            bounds = re.fullmatch(r"\[(\d+),(\d+)\]\[(\d+),(\d+)\]", node.get("bounds", ""))
            if bounds:
                x1, y1, x2, y2 = map(int, bounds.groups())
                self.adb("shell", "input", "tap", str((x1 + x2) // 2), str((y1 + y2) // 2))
                break
        time.sleep(max(0, 4.5 - (time.monotonic() - launch_started)))

    def run(self, apk: Path):
        if self.adb("shell", "getprop", "ro.kernel.qemu").stdout.strip() != "1":
            raise RuntimeError("Selected device did not identify itself as an emulator.")
        if not apk.is_file():
            raise FileNotFoundError(apk)
        install = self.adb("install", "-r", str(apk.resolve()), timeout=120)
        print(install.stdout.strip(), flush=True)
        # Force a cold launch without clearing application data or uninstalling.
        self.adb("shell", "am", "force-stop", self.package)
        self.adb("logcat", "-c")
        launch_started = time.monotonic()
        launch = self.adb("shell", "am", "start", "-W", "-n", self.component)
        (self.output / "launch.log").write_text(launch.stdout + launch.stderr, encoding="utf-8")
        print(launch.stdout.strip(), flush=True)
        if "Status: ok" not in launch.stdout:
            raise RuntimeError("MainActivity did not start successfully.")
        self.skip_intro(launch_started)
        self.assert_healthy()
        self.ensure_language()
        # A fresh CI emulator must show the first-run wizard. Exercise language
        # recomposition and the next screen containing the permission launcher.
        self.tap(("English",), "language")
        self.tap(("हिन्दी",), "hindi")
        if "अपनी भाषा चुनें" not in {n.get("text") for n in self.window("hindi-applied").iter("node")}:
            raise RuntimeError("Hindi did not apply immediately.")
        self.tap(("English",), "english")
        if "Choose your language" not in {n.get("text") for n in self.window("english-applied").iter("node")}:
            raise RuntimeError("English did not apply immediately.")
        self.tap(("Continue",), "language-continue")
        welcome = self.window("welcome")
        if "Welcome to CallScribe" not in {n.get("text") for n in welcome.iter("node")}:
            raise RuntimeError("The welcome page did not appear.")
        self.tap(("Continue",), "welcome-continue")
        permissions = self.window("permissions")
        texts = {n.get("text") for n in permissions.iter("node")}
        if "Permissions, your choice" not in texts or not ({"Microphone", "MICROPHONE"} & texts) or "Later" not in texts:
            raise RuntimeError("The permissions onboarding screen did not appear.")
        # Denied/skipped permissions must never disable progression.
        self.tap(("Later",), "permissions-later")
        running = self.window("keep-running")
        if "Keep CallScribe running" not in {n.get("text") for n in running.iter("node")}:
            raise RuntimeError("The background guide did not appear.")
        self.tap(("Later",), "background-later")
        whatsapp = self.window("whatsapp")
        if "WhatsApp recording (optional)" not in {n.get("text") for n in whatsapp.iter("node")}:
            raise RuntimeError("The optional Accessibility guide did not appear.")
        self.tap(("Later",), "whatsapp-later")
        self.tap(("Go to Home",), "done")
        self.tap(("Calls",), "calls")
        calls = self.window("calls-sections")
        if not {"Phone calls", "WhatsApp", "Search name or number"} <= {n.get("text") for n in calls.iter("node")}:
            raise RuntimeError("Calls sections/search did not appear.")
        self.tap(("WhatsApp",), "voip-section")
        self.settings_navigation()
        self.assert_healthy()
        print(f"PASS: release launched, optional setup, Calls, settings pages and right drawer on {self.serial}.", flush=True)

    def settings_navigation(self):
        self.tap(("Settings",), "settings-root")
        root = self.window("settings-list")
        if any(n.get("class") in {"android.widget.Switch", "android.widget.RadioButton", "android.widget.EditText"} for n in root.iter("node")):
            raise RuntimeError("Settings root unexpectedly contains inline setting controls.")
        self.tap(("Appearance",), "appearance-row")
        appearance = self.window("appearance-page")
        if not {"System", "Light", "Dark"} <= {n.get("text") for n in appearance.iter("node")}:
            raise RuntimeError("Appearance did not open its own screen.")
        self.tap(("Back",), "appearance-back")
        self.tap(("Phone calls",), "phone-row")
        self.tap(("Back",), "phone-back")
        self.tap(("WhatsApp recording",), "whatsapp-row")
        self.tap(("Back",), "whatsapp-back")
        self.tap(("Open profile and menu",), "open-right-drawer")
        drawer = self.window("right-drawer")
        if not {"E l e c T r o N", "Follow", "CallScribe"} <= {n.get("text") for n in drawer.iter("node")}:
            raise RuntimeError("The profile drawer did not appear.")
        self.tap(("Appearance",), "drawer-appearance")
        if "Close menu" in {n.get("content-desc") for n in self.window("drawer-closed").iter("node")}:
            raise RuntimeError("Drawer did not close before opening Appearance.")
        self.tap(("Back",), "drawer-route-back")
        restored = self.window("drawer-restored")
        if "Close menu" not in {n.get("content-desc") for n in restored.iter("node")}:
            raise RuntimeError("Back from a drawer destination did not restore the open drawer.")
        self.adb("shell", "input", "keyevent", "KEYCODE_BACK")
        time.sleep(0.4)
        if "Close menu" in {n.get("content-desc") for n in self.window("drawer-dismissed").iter("node")}:
            raise RuntimeError("Back did not dismiss the restored drawer.")


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("apk", type=Path)
    parser.add_argument("--serial", required=True, help="Explicit emulator serial; physical devices are refused")
    parser.add_argument("--output-dir", type=Path, default=Path("build/release-smoke"))
    parser.add_argument("--package", choices=(PACKAGE, f"{PACKAGE}.dev"), default=PACKAGE,
                        help="Release by default; debug is available for local flow diagnostics")
    args = parser.parse_args()
    try:
        EmulatorSmoke(args.serial, args.output_dir, args.package).run(args.apk)
    except (ValueError, RuntimeError, OSError, ET.ParseError, subprocess.SubprocessError) as error:
        print(f"FAIL: {error}", file=sys.stderr)
        if isinstance(error, subprocess.CalledProcessError):
            print(error.stdout or "", error.stderr or "", file=sys.stderr)
        return 1
    return 0


if __name__ == "__main__":
    sys.exit(main())
