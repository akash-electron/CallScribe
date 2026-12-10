"""Read call window titles only when contact rules need caller identity."""

import ctypes
import logging
import platform
import re

from .app_catalog import app_for_process
from .rules import Caller, normalize_number

logger = logging.getLogger(__name__)


def screen_recording_permission(*, request: bool = False) -> bool:
    if platform.system() != "Darwin":
        return True
    import Quartz

    if Quartz.CGPreflightScreenCaptureAccess():
        return True
    return bool(Quartz.CGRequestScreenCaptureAccess()) if request else False


def window_titles(app_id: str) -> list[str]:
    if platform.system() == "Darwin":
        if not screen_recording_permission():
            return []
        import Quartz

        windows = Quartz.CGWindowListCopyWindowInfo(
            Quartz.kCGWindowListOptionOnScreenOnly | Quartz.kCGWindowListExcludeDesktopElements, Quartz.kCGNullWindowID) or []
        return [str(window.get(Quartz.kCGWindowName, "")) for window in windows
                if (app := app_for_process(str(window.get(Quartz.kCGWindowOwnerName, "")), "Darwin"))
                and app.id == app_id and window.get(Quartz.kCGWindowLayer, 0) == 0]
    if platform.system() == "Windows":
        from ctypes import wintypes

        user32, kernel32 = ctypes.windll.user32, ctypes.windll.kernel32
        kernel32.OpenProcess.argtypes = [wintypes.DWORD, wintypes.BOOL, wintypes.DWORD]
        kernel32.OpenProcess.restype = wintypes.HANDLE
        kernel32.CloseHandle.argtypes = [wintypes.HANDLE]
        kernel32.QueryFullProcessImageNameW.argtypes = [wintypes.HANDLE, wintypes.DWORD, wintypes.LPWSTR, ctypes.POINTER(wintypes.DWORD)]
        titles = []
        callback_type = ctypes.WINFUNCTYPE(wintypes.BOOL, wintypes.HWND, wintypes.LPARAM)

        def collect(hwnd, _):
            if not user32.IsWindowVisible(hwnd):
                return True
            pid = wintypes.DWORD()
            user32.GetWindowThreadProcessId(hwnd, ctypes.byref(pid))
            process = kernel32.OpenProcess(0x1000, False, pid.value)
            if process:
                try:
                    size = wintypes.DWORD(32768)
                    executable = ctypes.create_unicode_buffer(size.value)
                    if kernel32.QueryFullProcessImageNameW(process, 0, executable, ctypes.byref(size)):
                        app = app_for_process(executable.value, "Windows")
                        if app and app.id == app_id:
                            length = user32.GetWindowTextLengthW(hwnd)
                            title = ctypes.create_unicode_buffer(min(length, 4096) + 1)
                            user32.GetWindowTextW(hwnd, title, len(title))
                            titles.append(title.value)
                finally:
                    kernel32.CloseHandle(process)
            return True

        callback = callback_type(collect)
        user32.EnumWindows(callback, 0)
        return titles
    return []


def caller_from_title(title: str, app_id: str, country: str = "+91") -> Caller:
    value = title.strip()[:500]
    brands = {"whatsapp": r"WhatsApp(?: Desktop)?", "zoom": r"Zoom(?: Meeting)?", "teams": r"(?:Microsoft )?Teams",
              "facetime": "FaceTime", "slack": "Slack", "telegram": r"Telegram(?: Desktop)?", "discord": "Discord",
              "meet": r"(?:Google )?Meet"}
    brand = brands.get(app_id, re.escape(app_id))
    value = re.sub(rf"^(?:{brand})\s*[:—–|\-]\s*|\s*[:—–|\-]\s*(?:{brand})$", "", value, flags=re.I).strip()
    value = re.sub(r"^(?:(?:incoming |outgoing )?(?:voice |video )?call(?:ing)?(?: from| with| to)?|meeting with)\s*[:—–\-]?\s+", "", value, flags=re.I)
    value = re.sub(r"\s*[-—–|]\s*(?:(?:voice |video )?call|meeting)$", "", value, flags=re.I).strip()
    if not value or re.fullmatch(rf"(?:{brand}|(?:incoming |outgoing )?(?:voice |video )?call|calling|meeting|home|chat|chats)", value, re.I):
        return Caller()
    # A general browser tab is not reliable caller identity.
    if app_id == "meet":
        return Caller()
    number = normalize_number(value, country)
    return Caller(number=number) if number else Caller(name=value)


def read_caller(app_id: str, country: str = "+91") -> Caller:
    try:
        for title in window_titles(app_id):
            caller = caller_from_title(title, app_id, country)
            if caller.key(country) != (None, None):
                return caller
    except Exception:
        logger.exception("Caller window title could not be read")
    return Caller()
