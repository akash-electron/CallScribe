"""Portable first-run defaults, without probing audio, the network or models."""

from __future__ import annotations

import ctypes
import locale
import os
from pathlib import Path
import platform


def documents_folder() -> Path:
    # Respect Windows' redirected/OneDrive Documents known folder.
    try:
        import uuid

        guid = (ctypes.c_ubyte * 16).from_buffer_copy(uuid.UUID("fdd39ad0-238f-46af-adb4-6c85480369c7").bytes_le)
        result = ctypes.c_wchar_p()
        if ctypes.windll.shell32.SHGetKnownFolderPath(ctypes.byref(guid), 0, None, ctypes.byref(result)) == 0:
            try:
                return Path(result.value)
            finally:
                ctypes.windll.ole32.CoTaskMemFree(result)
    except (AttributeError, OSError, TypeError, ValueError):
        pass
    return Path.home() / "Documents"


def default_notes_folder(system: str | None = None) -> Path:
    return (documents_folder() if (system or platform.system()) == "Windows" else Path.home()) / "CallNotes"


def default_config_path() -> Path:
    legacy = Path.home() / "CallNotes"
    # Early versions could create notes before saving a configuration.
    if (legacy / "config.toml").is_file() or (legacy.is_dir() and any(legacy.glob("*.md"))):
        return legacy / "config.toml"
    return default_notes_folder() / "config.toml"


def default_ui_language() -> str:
    try:
        language = os_language() or locale.getlocale()[0] or os.environ.get("LC_ALL") or os.environ.get("LANG", "en")
    except (ValueError, TypeError):
        language = "en"
    return "hi" if language.lower().replace("-", "_").startswith("hi") else "en"


def os_language() -> str | None:
    try:
        if platform.system() == "Windows":
            return "hi" if ctypes.windll.kernel32.GetUserDefaultUILanguage() & 0x3ff == 0x39 else "en"
        if platform.system() == "Darwin":
            # Finder launches often have no LANG. Read macOS preferred languages
            # without launching a command or importing a GUI framework.
            core = ctypes.CDLL("/System/Library/Frameworks/CoreFoundation.framework/CoreFoundation")
            core.CFLocaleCopyPreferredLanguages.restype = ctypes.c_void_p
            core.CFArrayGetCount.argtypes = [ctypes.c_void_p]
            core.CFArrayGetCount.restype = ctypes.c_long
            core.CFArrayGetValueAtIndex.argtypes = [ctypes.c_void_p, ctypes.c_long]
            core.CFArrayGetValueAtIndex.restype = ctypes.c_void_p
            core.CFStringGetCString.argtypes = [ctypes.c_void_p, ctypes.c_char_p, ctypes.c_long, ctypes.c_uint32]
            core.CFStringGetCString.restype = ctypes.c_bool
            core.CFRelease.argtypes = [ctypes.c_void_p]
            languages = core.CFLocaleCopyPreferredLanguages()
            if languages:
                try:
                    if core.CFArrayGetCount(languages):
                        buffer = ctypes.create_string_buffer(128)
                        if core.CFStringGetCString(core.CFArrayGetValueAtIndex(languages, 0), buffer, len(buffer), 0x08000100):
                            return buffer.value.decode("utf-8")
                finally:
                    core.CFRelease(languages)
    except (AttributeError, OSError, ValueError):
        pass
    return None


def memory_gb() -> float:
    try:
        if platform.system() == "Darwin":
            size = ctypes.c_size_t(ctypes.sizeof(ctypes.c_uint64))
            value = ctypes.c_uint64()
            libc = ctypes.CDLL(None)
            if libc.sysctlbyname(b"hw.memsize", ctypes.byref(value), ctypes.byref(size), None, 0) == 0:
                return value.value / 1024 ** 3
        elif platform.system() == "Windows":
            class MemoryStatus(ctypes.Structure):
                _fields_ = [("length", ctypes.c_uint32), ("load", ctypes.c_uint32),
                            *[(name, ctypes.c_uint64) for name in ("total", "available", "page_total", "page_available", "virtual_total", "virtual_available", "extended")]]

            status = MemoryStatus()
            status.length = ctypes.sizeof(status)
            if ctypes.windll.kernel32.GlobalMemoryStatusEx(ctypes.byref(status)):
                return status.total / 1024 ** 3
        else:
            return os.sysconf("SC_PHYS_PAGES") * os.sysconf("SC_PAGE_SIZE") / 1024 ** 3
    except (AttributeError, OSError, TypeError, ValueError):
        # Native loaders can raise TypeError for an unsupported or mocked OS,
        # for example CDLL(None) on Windows. RAM detection is best effort.
        pass
    return 0.0  # Unknown memory uses the conservative recommendation.


def recommended_model(ram_gb: float | None = None) -> str:
    return "large-v3-turbo" if (memory_gb() if ram_gb is None else ram_gb) >= 16 else "small"
