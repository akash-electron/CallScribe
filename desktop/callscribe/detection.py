"""Best-effort call auto-detection for Windows and macOS."""

from __future__ import annotations

import ctypes
import logging
import platform
import subprocess
import threading
import time
from typing import Any, Callable

from .app_catalog import APPS, DEFAULT_APPS, CallApp, app_for_process

logger = logging.getLogger(__name__)


CALL_APPS_WINDOWS = tuple(alias for app in APPS for alias in app.windows)
CALL_APPS_MAC = tuple(alias for app in APPS for alias in app.mac)


def _windows_active_apps(selected: tuple[str, ...] = DEFAULT_APPS) -> set[str]:
    if platform.system() != "Windows":
        return set()
    try:
        import winreg
    except ImportError:
        return set()
    path = r"Software\Microsoft\Windows\CurrentVersion\CapabilityAccessManager\ConsentStore\microphone"
    try:
        with winreg.OpenKey(winreg.HKEY_CURRENT_USER, path) as root:
            # Store apps may be direct children of microphone; classic apps
            # live below NonPackaged. Traverse both shapes from the root.
            return _registry_active_apps(root, winreg, selected)
    except OSError:
        return set()


def _registry_active_apps(key: Any, winreg: Any, selected: tuple[str, ...] = DEFAULT_APPS) -> set[str]:
    active = set()
    try:
        count = winreg.QueryInfoKey(key)[0]
    except OSError:
        return active
    for index in range(count):
        try:
            name = winreg.EnumKey(key, index)
            with winreg.OpenKey(key, name) as child:
                try:
                    stopped, _ = winreg.QueryValueEx(child, "LastUsedTimeStop")
                except OSError:
                    stopped = None
                app = app_for_process(name, "Windows")
                if stopped == 0 and app and app.id in selected:
                    active.add(app.id)
                active.update(_registry_active_apps(child, winreg, selected))
        except OSError:
            continue
    return active


def _registry_tree_has_call(key: Any, winreg: Any, selected: tuple[str, ...] = DEFAULT_APPS) -> bool:
    return bool(_registry_active_apps(key, winreg, selected))


def _windows_registry_call_active(selected: tuple[str, ...] = DEFAULT_APPS) -> bool:
    return bool(_windows_active_apps(selected))


def _mac_running_apps() -> set[str]:
    if platform.system() != "Darwin":
        return set()
    try:
        result = subprocess.run(
            ["osascript", "-e", "tell application \"System Events\" to get name of every process whose background only is false"],
            capture_output=True,
            text=True,
            check=False,
            timeout=3,
        )
    except (OSError, subprocess.TimeoutExpired):
        return set()
    return {item.strip() for item in result.stdout.split(",") if item.strip()}


def mac_default_input_running() -> bool:
    """Check the default input and every input device via CoreAudio.

    The AudioObject API is intentionally wrapped defensively: macOS versions
    and Python architectures expose slightly different CoreAudio symbols.  A
    failure returns false rather than blocking normal manual recording.
    """

    if platform.system() != "Darwin":
        return False
    try:
        core = ctypes.CDLL("/System/Library/Frameworks/CoreAudio.framework/CoreAudio")
        get_data = core.AudioObjectGetPropertyData
        get_data.restype = ctypes.c_int32
        get_size = core.AudioObjectGetPropertyDataSize
        get_size.restype = ctypes.c_int32
        class AudioObjectPropertyAddress(ctypes.Structure):
            _fields_ = [
                ("mSelector", ctypes.c_uint32),
                ("mScope", ctypes.c_uint32),
                ("mElement", ctypes.c_uint32),
            ]

        fourcc = lambda value: int.from_bytes(value.encode("ascii"), "big")
        global_scope = fourcc("glob")
        address = AudioObjectPropertyAddress(fourcc("dIn "), global_scope, 0)
        device = ctypes.c_uint32()
        size = ctypes.c_uint32(ctypes.sizeof(device))
        candidates = []
        if get_data(1, ctypes.byref(address), 0, None, ctypes.byref(size), ctypes.byref(device)) == 0 and device.value:
            candidates.append(device.value)
        address = AudioObjectPropertyAddress(fourcc("dev#"), global_scope, 0)
        size = ctypes.c_uint32()
        if get_size(1, ctypes.byref(address), 0, None, ctypes.byref(size)) == 0 and 0 < size.value <= 65536:
            devices = (ctypes.c_uint32 * (size.value // 4))()
            if get_data(1, ctypes.byref(address), 0, None, ctypes.byref(size), devices) == 0:
                candidates.extend(devices)
        for device_id in dict.fromkeys(candidates):
            streams = AudioObjectPropertyAddress(fourcc("stm#"), fourcc("inpt"), 0)
            size = ctypes.c_uint32()
            if get_size(device_id, ctypes.byref(streams), 0, None, ctypes.byref(size)) != 0 or size.value == 0:
                continue
            running_address = AudioObjectPropertyAddress(fourcc("gone"), global_scope, 0)
            running = ctypes.c_uint32()
            size = ctypes.c_uint32(ctypes.sizeof(running))
            if get_data(device_id, ctypes.byref(running_address), 0, None, ctypes.byref(size), ctypes.byref(running)) == 0 and running.value:
                return True
        return False
    except (AttributeError, OSError, TypeError):
        return False


def auto_call_active(selected: tuple[str, ...] = DEFAULT_APPS) -> bool:
    if platform.system() == "Windows":
        return _windows_registry_call_active(selected)
    if platform.system() == "Darwin":
        attributed = _mac_active_input_apps()
        if attributed is not None:
            return bool(attributed & set(selected))
        return mac_default_input_running() and detected_app_id(selected) is not None
    return False


def detected_app_id(selected: tuple[str, ...] = DEFAULT_APPS) -> str | None:
    if platform.system() == "Darwin":
        attributed = _mac_active_input_apps()
        if attributed is not None:
            return next((app.id for app in APPS if app.id in selected and app.id in attributed), None)
        running = _mac_running_apps()
        return next((app.id for app in APPS if app.id in selected and any(name in running for name in app.mac)), None)
    if platform.system() == "Windows":
        active = _windows_active_apps(selected)
        return next((app.id for app in APPS if app.id in active), None)
    return None


def _mac_active_input_apps() -> set[str] | None:
    """On recent macOS, attribute input activity to the calling process.

    This prevents our own capture from keeping a mic-only call alive forever,
    and prevents an unselected app's microphone from triggering a selected app.
    Older macOS versions fall back to device activity plus running apps.
    """
    try:
        core = ctypes.CDLL("/System/Library/Frameworks/CoreAudio.framework/CoreAudio")
        proc = ctypes.CDLL("/usr/lib/libproc.dylib")
        proc.proc_pidpath.argtypes = [ctypes.c_int, ctypes.c_void_p, ctypes.c_uint32]
        proc.proc_pidpath.restype = ctypes.c_int
        fourcc = lambda value: int.from_bytes(value.encode(), "big")

        class Address(ctypes.Structure):
            _fields_ = [("selector", ctypes.c_uint32), ("scope", ctypes.c_uint32), ("element", ctypes.c_uint32)]

        def read_uint(device: int, selector: str) -> int | None:
            address = Address(fourcc(selector), fourcc("glob"), 0)
            value, size = ctypes.c_uint32(), ctypes.c_uint32(4)
            status = core.AudioObjectGetPropertyData(device, ctypes.byref(address), 0, None, ctypes.byref(size), ctypes.byref(value))
            return value.value if status == 0 else None

        try:
            responsible = ctypes.CDLL(None).responsibility_get_pid_responsible_for_pid
            responsible.argtypes, responsible.restype = [ctypes.c_int], ctypes.c_int
        except AttributeError:
            responsible = lambda _pid: 0

        def app_for_pid(pid: int) -> CallApp | None:
            path = ctypes.create_string_buffer(4096)
            if pid <= 0 or proc.proc_pidpath(pid, path, len(path)) <= 0:
                return None
            parts = path.value.decode("utf-8", "replace").split("/")
            names = [part[:-4] for part in parts if part.endswith(".app")] + parts[-1:]
            return next((app for name in names if (app := app_for_process(name, "Darwin"))), None)

        address = Address(fourcc("prs#"), fourcc("glob"), 0)
        size = ctypes.c_uint32()
        if core.AudioObjectGetPropertyDataSize(1, ctypes.byref(address), 0, None, ctypes.byref(size)) != 0 or size.value > 65536:
            return None
        processes = (ctypes.c_uint32 * (size.value // 4))()
        if core.AudioObjectGetPropertyData(1, ctypes.byref(address), 0, None, ctypes.byref(size), processes) != 0:
            return None
        active = set()
        for process in processes:
            if not read_uint(process, "piri"):
                continue
            pid = read_uint(process, "ppid")
            if not pid:
                continue
            # Safari records in a shared WebKit process that belongs to no app
            # bundle; ask macOS which app that helper works for.
            app = app_for_pid(pid) or app_for_pid(responsible(pid))
            if app:
                active.add(app.id)
        return active
    except (AttributeError, OSError, TypeError):
        return None


def detected_app_name(selected: tuple[str, ...] = DEFAULT_APPS) -> str | None:
    app_id = detected_app_id(selected)
    return next((app.label for app in APPS if app.id == app_id), None)


class AutoDetector:
    """Call ``on_start`` and ``on_stop`` as an app call appears/disappears."""

    def __init__(
        self,
        on_start: Callable[[], bool | None],
        on_stop: Callable[[], None],
        poll_seconds: float = 3.0,
        active_fn: Callable[[], bool] = auto_call_active,
        stop_fn: Callable[[], bool] | None = None,
        stop_on_inactive: bool = True,
        on_error: Callable[[str, Exception], None] | None = None,
    ) -> None:
        self.on_start = on_start
        self.on_stop = on_stop
        self.poll_seconds = poll_seconds
        self.active_fn = active_fn
        self.stop_fn = stop_fn
        self.stop_on_inactive = stop_on_inactive
        self.on_error = on_error
        self._running = False
        self._stop = threading.Event()
        self.thread: threading.Thread | None = None

    def tick(self) -> bool:
        try:
            return self._tick()
        except Exception as exc:
            operation = "stop" if self._running else "start"
            self._report_error(operation, exc)
            return self._running

    def _report_error(self, operation: str, exc: Exception) -> None:
        logger.error("Auto-detect %s failed: %s", operation, exc, exc_info=True)
        if self.on_error:
            try:
                self.on_error(operation, exc)
            except Exception:
                logger.exception("Auto-detect error reporting failed")

    def _tick(self) -> bool:
        active = bool(self.active_fn())
        if active and not self._running:
            self._running = self.on_start() is not False
        elif self._running and (
            (self.stop_fn and self.stop_fn()) or (self.stop_on_inactive and not active)
        ):
            self.on_stop()
            self._running = False
        return self._running

    def run(self) -> None:
        while not self._stop.is_set():
            self.tick()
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
            try:
                self.on_stop()
                self._running = False
            except Exception as exc:
                self._report_error("stop", exc)


__all__ = ["AutoDetector", "auto_call_active", "mac_default_input_running"]
