"""Small, dependency-free desktop notifications."""

from __future__ import annotations

import platform
import json
import subprocess
from typing import Callable

# Set by the Windows tray icon; stock Windows has no notification command.
_tray_notify: Callable[[str, str], None] | None = None


def use_tray(callback: Callable[[str, str], None] | None) -> None:
    global _tray_notify
    _tray_notify = callback


def notify(title: str, message: str) -> None:
    """Best-effort notification; recording and processing never depend on it."""

    try:
        system = platform.system()
        if system == "Darwin":
            # JSON string escaping is valid for the double-quoted AppleScript
            # literals, and the whole script is passed as one argv item.
            apple_title = json.dumps(title)
            apple_message = json.dumps(message)
            subprocess.run(
                ["osascript", "-e", f"display notification {apple_message} with title {apple_title}"],
                check=False,
                stdout=subprocess.DEVNULL,
                stderr=subprocess.DEVNULL,
            )
        elif system == "Windows" and _tray_notify:
            # Shell_NotifyIcon rejects longer text.
            _tray_notify(message[:255], title[:63])
    except Exception:
        pass
