"""Small, dependency-free desktop notifications."""

from __future__ import annotations

import platform
import json
import subprocess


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
        elif system == "Windows":
            # BurntToast is not assumed; this is a harmless fallback on a stock install.
            script = (
                "[Windows.UI.Notifications.ToastNotificationManager, Windows.UI.Notifications, "
                "ContentType = WindowsRuntime] > $null"
            )
            subprocess.run(["powershell", "-NoProfile", "-Command", script], check=False)
    except (OSError, subprocess.SubprocessError):
        pass
