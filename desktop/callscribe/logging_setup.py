"""Small rotating diagnostic log for unattended detection failures."""

import logging
from logging.handlers import RotatingFileHandler
import os
from pathlib import Path


class PrivateRotatingFileHandler(RotatingFileHandler):
    def _open(self):
        descriptor = os.open(self.baseFilename, os.O_WRONLY | os.O_APPEND | os.O_CREAT | getattr(os, "O_NOFOLLOW", 0), 0o600)
        if hasattr(os, "fchmod"):
            os.fchmod(descriptor, 0o600)
        else:
            os.chmod(self.baseFilename, 0o600)
        return os.fdopen(descriptor, "a", encoding=self.encoding, errors=self.errors)


def configure_logging(directory: Path) -> None:
    directory.mkdir(parents=True, exist_ok=True)
    target = (directory / "callscribe.log").absolute()
    if target.is_symlink():
        raise ValueError("The CallScribe log must not be a symbolic link.")
    logger = logging.getLogger("callscribe")
    logger.setLevel(logging.INFO)
    for handler in list(logger.handlers):
        if isinstance(handler, RotatingFileHandler):
            if Path(handler.baseFilename) == target:
                return
            logger.removeHandler(handler)
            handler.close()
    handler = PrivateRotatingFileHandler(target, maxBytes=512 * 1024, backupCount=2, encoding="utf-8")
    target.chmod(0o600)
    handler.setFormatter(logging.Formatter("%(asctime)s %(levelname)s %(name)s: %(message)s"))
    logger.addHandler(handler)


def shutdown_logging() -> None:
    """Release our log files before Windows removes temporary check data."""
    logger = logging.getLogger("callscribe")
    for handler in list(logger.handlers):
        if isinstance(handler, PrivateRotatingFileHandler):
            logger.removeHandler(handler)
            handler.close()
