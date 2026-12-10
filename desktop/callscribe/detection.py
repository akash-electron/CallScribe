"""Best-effort call auto-detection for Windows and macOS."""

from __future__ import annotations

import ctypes
import platform
import subprocess
import threading
import time
from typing import Any, Callable


CALL_APPS_WINDOWS = ("whatsapp", "chrome", "msedge", "zoom", "teams")
CALL_APPS_MAC = ("WhatsApp", "zoom.us", "Google Chrome", "Microsoft Teams", "FaceTime")


def _windows_registry_call_active() -> bool:
    if platform.system() != "Windows":
        return False
    try:
        import winreg
    except ImportError:
        return False
    path = r"Software\Microsoft\Windows\CurrentVersion\CapabilityAccessManager\ConsentStore\microphone"
    try:
        with winreg.OpenKey(winreg.HKEY_CURRENT_USER, path) as root:
            for scope in ("NonPackaged", "Packaged"):
                try:
                    with winreg.OpenKey(root, scope) as group:
                        if _registry_tree_has_call(group, winreg):
                            return True
                except OSError:
                    continue
    except OSError:
        return False
    return False


def _registry_tree_has_call(key: Any, winreg: Any) -> bool:
    try:
        count = winreg.QueryInfoKey(key)[0]
    except OSError:
        return False
    for index in range(count):
        try:
            name = winreg.EnumKey(key, index)
            with winreg.OpenKey(key, name) as child:
                try:
                    stopped, _ = winreg.QueryValueEx(child, "LastUsedTimeStop")
                except OSError:
                    stopped = None
                if stopped == 0 and any(app in name.lower() for app in CALL_APPS_WINDOWS):
                    return True
                if _registry_tree_has_call(child, winreg):
                    return True
        except OSError:
            continue
    return False


def _mac_running_apps() -> set[str]:
    if platform.system() != "Darwin":
        return set()
    try:
        result = subprocess.run(
            ["osascript", "-e", "tell application \"System Events\" to get name of every process whose background only is false"],
            capture_output=True,
            text=True,
            check=False,
        )
    except OSError:
        return set()
    return {item.strip() for item in result.stdout.split(",") if item.strip()}


def mac_default_input_running() -> bool:
    """Query CoreAudio's ``DeviceIsRunningSomewhere`` when available.

    The AudioObject API is intentionally wrapped defensively: macOS versions
    and Python architectures expose slightly different CoreAudio symbols.  A
    failure returns false rather than blocking normal manual recording.
    """

    if platform.system() != "Darwin":
        return False
    try:
        core = ctypes.CDLL("/System/Library/Frameworks/CoreAudio.framework/CoreAudio")
        get_default = core.AudioObjectGetPropertyData
        get_default.restype = ctypes.c_int32
        class AudioObjectPropertyAddress(ctypes.Structure):
            _fields_ = [
                ("mSelector", ctypes.c_uint32),
                ("mScope", ctypes.c_uint32),
                ("mElement", ctypes.c_uint32),
            ]

        # kAudioObjectSystemObject=1, kAudioHardwarePropertyDefaultInputDevice=87
        address = AudioObjectPropertyAddress(87, 0, 0)
        device = ctypes.c_uint32()
        size = ctypes.c_uint32(ctypes.sizeof(device))
        status = get_default(1, ctypes.byref(address), 0, None, ctypes.byref(size), ctypes.byref(device))
        if status != 0:
            return False
        # kAudioDevicePropertyDeviceIsRunningSomewhere=2003, global scope=0
        running_address = AudioObjectPropertyAddress(2003, 0, 0)
        running = ctypes.c_uint32()
        size = ctypes.c_uint32(ctypes.sizeof(running))
        status = get_default(device, ctypes.byref(running_address), 0, None, ctypes.byref(size), ctypes.byref(running))
        return status == 0 and bool(running.value)
    except (AttributeError, OSError, TypeError):
        return False


def auto_call_active() -> bool:
    if platform.system() == "Windows":
        return _windows_registry_call_active()
    if platform.system() == "Darwin":
        return mac_default_input_running() and bool(_mac_running_apps() & set(CALL_APPS_MAC))
    return False


def detected_app_name() -> str | None:
    if platform.system() == "Darwin":
        names = {"WhatsApp": "WhatsApp", "zoom.us": "Zoom", "Google Chrome": "Meet",
                 "Microsoft Teams": "Teams", "FaceTime": "FaceTime"}
        running = _mac_running_apps()
        return next((label for name, label in names.items() if name in running), None)
    if platform.system() == "Windows":
        return "Call"
    return None


class AutoDetector:
    """Call ``on_start`` and ``on_stop`` as an app call appears/disappears."""

    def __init__(
        self,
        on_start: Callable[[], None],
        on_stop: Callable[[], None],
        poll_seconds: float = 3.0,
        active_fn: Callable[[], bool] = auto_call_active,
        stop_fn: Callable[[], bool] | None = None,
        stop_on_inactive: bool = True,
    ) -> None:
        self.on_start = on_start
        self.on_stop = on_stop
        self.poll_seconds = poll_seconds
        self.active_fn = active_fn
        self.stop_fn = stop_fn
        self.stop_on_inactive = stop_on_inactive
        self._running = False
        self._stop = threading.Event()
        self.thread: threading.Thread | None = None

    def tick(self) -> bool:
        active = bool(self.active_fn())
        if active and not self._running:
            self.on_start()
            self._running = True
        elif self._running and (
            (self.stop_fn and self.stop_fn()) or (self.stop_on_inactive and not active)
        ):
            self.on_stop()
            self._running = False
        return self._running

    def run(self) -> None:
        while not self._stop.is_set():
            try:
                self.tick()
            except Exception:
                # A device may be unavailable during setup. Retry on the next
                # poll instead of losing the detection thread permanently.
                pass
            self._stop.wait(self.poll_seconds)

    def start(self) -> None:
        if self.thread and self.thread.is_alive():
            return
        self._stop.clear()
        self.thread = threading.Thread(target=self.run, name="callscribe-auto-detect", daemon=True)
        self.thread.start()

    def stop(self) -> None:
        self._stop.set()
        if self.thread:
            self.thread.join(timeout=max(1.0, self.poll_seconds + 1))
        if self._running:
            self.on_stop()
            self._running = False


__all__ = ["AutoDetector", "auto_call_active", "mac_default_input_running"]
