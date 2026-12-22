"""Let a second Windows launch show the running app instead of starting another recorder.

macOS LaunchServices already keeps one instance of the bundled app.
"""

from __future__ import annotations

import ctypes
import hashlib
from pathlib import Path
import sys
import threading
from typing import Any, Callable

ERROR_ALREADY_EXISTS = 183


class SingleInstance:
    def __init__(self, config_path: Path, kernel: Any = None, last_error: Callable[[], int] | None = None) -> None:
        self._kernel = kernel
        self._last_error = last_error or (lambda: ctypes.get_last_error())
        if self._kernel is None and sys.platform == "win32":
            self._kernel = ctypes.WinDLL("kernel32", use_last_error=True)
            self._kernel.CreateEventW.argtypes = [ctypes.c_void_p, ctypes.c_int, ctypes.c_int, ctypes.c_wchar_p]
            self._kernel.CreateEventW.restype = ctypes.c_void_p
            for name in ("SetEvent", "CloseHandle"):
                getattr(self._kernel, name).argtypes = [ctypes.c_void_p]
            self._kernel.WaitForSingleObject.argtypes = [ctypes.c_void_p, ctypes.c_uint32]
            self._kernel.WaitForSingleObject.restype = ctypes.c_uint32
        self._handle: Any = None
        # Separate configurations are separate apps; one per Windows session otherwise.
        key = hashlib.sha256(str(config_path.expanduser().resolve()).casefold().encode()).hexdigest()[:32]
        self._name = f"Local\\CallScribe.Show.{key}"

    def acquire(self) -> bool:
        """Return False after asking an already running app to show its window."""
        if self._kernel is None:
            return True
        self._handle = self._kernel.CreateEventW(None, False, False, self._name)
        if self._handle and self._last_error() == ERROR_ALREADY_EXISTS:
            self._kernel.SetEvent(self._handle)
            self._kernel.CloseHandle(self._handle)
            self._handle = None
            return False
        return True

    def listen(self, show: Callable[[], None]) -> None:
        if not self._handle:
            return

        def wait() -> None:
            while self._kernel.WaitForSingleObject(self._handle, 0xFFFFFFFF) == 0:
                show()

        threading.Thread(target=wait, name="callscribe-instance", daemon=True).start()


__all__ = ["SingleInstance"]
