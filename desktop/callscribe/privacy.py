"""Owner-only storage and opt-in audio retention."""

from __future__ import annotations

import logging
import os
from pathlib import Path
import shutil
import stat
import time
from typing import BinaryIO, Iterable

logger = logging.getLogger(__name__)


def private_dir(path: Path) -> None:
    if path.is_symlink():
        raise ValueError("CallScribe storage folders must not be symbolic links.")
    path.mkdir(mode=0o700, parents=True, exist_ok=True)
    path.chmod(0o700)


def private_file(path: Path) -> BinaryIO:
    flags = os.O_WRONLY | os.O_CREAT | os.O_TRUNC | getattr(os, "O_NOFOLLOW", 0)
    descriptor = os.open(path, flags, 0o600)
    if hasattr(os, "fchmod"):
        os.fchmod(descriptor, 0o600)
    else:
        path.chmod(0o600)
    return os.fdopen(descriptor, "wb")


def private_copy(source: Path, destination: Path) -> None:
    with source.open("rb") as src, private_file(destination) as dst:
        shutil.copyfileobj(src, dst, 64 * 1024)


def secure_tree(root: Path) -> None:
    """Repair existing permissions without following any symbolic links."""
    private_dir(root)
    for directory, dirs, filenames in os.walk(root, followlinks=False):
        base = Path(directory)
        dirs[:] = [name for name in dirs if not (base / name).is_symlink()]
        for name in dirs:
            (base / name).chmod(0o700)
        for name in filenames:
            path = base / name
            if not path.is_symlink() and stat.S_ISREG(path.stat().st_mode):
                path.chmod(0o600)


def retain_audio(root: Path, days: int, *, protected: Iterable[Path] = (), now: float | None = None) -> int:
    """Delete expired managed audio only; Markdown and sidecars always survive."""
    if days <= 0:
        return 0
    from .audio import AUDIO_EXTENSIONS

    cutoff = (time.time() if now is None else now) - days * 86400
    excluded = {path.resolve() for path in protected}
    deleted = 0
    for directory, dirs, filenames in os.walk(root, followlinks=False):
        base = Path(directory)
        dirs[:] = [name for name in dirs if not (base / name).is_symlink()]
        for name in filenames:
            path = base / name
            if path.suffix.lower() not in AUDIO_EXTENSIONS or path.is_symlink() or path.resolve() in excluded:
                continue
            try:
                if path.is_file() and path.stat().st_mtime <= cutoff:
                    path.unlink()
                    deleted += 1
            except FileNotFoundError:
                continue
            except OSError:
                logger.exception("Audio retention could not remove an expired recording")
    return deleted
