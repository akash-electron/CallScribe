"""Opt-out release checks and explicit, checksum-verified desktop updates."""

from __future__ import annotations

from dataclasses import dataclass
import hashlib
import hmac
import json
import logging
from pathlib import Path
import platform
import re
import shutil
import ssl
import tempfile
import threading
import time
from typing import Any, Callable
from urllib.error import HTTPError, URLError
from urllib.parse import quote, urlparse
from urllib.request import HTTPRedirectHandler, HTTPSHandler, Request, build_opener

from . import __version__
from .config import Config

logger = logging.getLogger(__name__)
REPOSITORY = "https://github.com/akash-electron/CallScribe-releases"
LATEST_URL = "https://api.github.com/repos/akash-electron/CallScribe-releases/releases/latest"
HTTP_TIMEOUT = 15
DAY = 24 * 60 * 60
_SEMVER = re.compile(
    r"v?(0|[1-9][0-9]*)\.(0|[1-9][0-9]*)\.(0|[1-9][0-9]*)"
    r"(?:-([0-9A-Za-z-]+(?:\.[0-9A-Za-z-]+)*))?"
    r"(?:\+([0-9A-Za-z-]+(?:\.[0-9A-Za-z-]+)*))?"
)


def version_key(version: str) -> tuple:
    """SemVer 2 precedence: numeric prereleases, stable last, metadata ignored."""
    match = _SEMVER.fullmatch(version)
    if not match:
        raise ValueError("Invalid semantic version.")
    major, minor, patch, prerelease, _metadata = match.groups()
    identifiers = []
    for part in prerelease.split(".") if prerelease else []:
        numeric = part.isascii() and part.isdigit()
        if numeric and len(part) > 1 and part.startswith("0"):
            raise ValueError("Invalid semantic version.")
        identifiers.append((0, int(part)) if numeric else (1, part))
    return int(major), int(minor), int(patch), prerelease is None, tuple(identifiers)


def asset_name(system: str | None = None, arch: str | None = None) -> str:
    system = system if system is not None else platform.system()
    arch = (arch if arch is not None else platform.machine()).lower()
    if system == "Windows":
        return "CallScribe-Windows-Setup.exe"
    if system == "Darwin":
        arch = {"aarch64": "arm64", "amd64": "x86_64"}.get(arch, arch)
        if arch in {"arm64", "x86_64"}:
            return f"CallScribe-macOS-{arch}.dmg"
    raise ValueError("No desktop update is available for this platform.")


class HTTPSRedirects(HTTPRedirectHandler):
    def redirect_request(self, req, fp, code, msg, headers, newurl):
        if urlparse(newurl).scheme != "https":
            raise ValueError("Update downloads require HTTPS.")
        return super().redirect_request(req, fp, code, msg, headers, newurl)


def open_https(request: Request, *, timeout: int):
    # Frozen apps do not necessarily have access to the OS certificate store.
    import certifi

    context = ssl.create_default_context(cafile=certifi.where())
    return build_opener(HTTPSRedirects(), HTTPSHandler(context=context)).open(request, timeout=timeout)


@dataclass(frozen=True)
class Release:
    tag: str
    notes: str
    asset: str
    asset_url: str
    checksum_url: str
    size: int


def newer_release(data: dict[str, Any], current: str, system: str | None = None,
                  arch: str | None = None) -> Release | None:
    if data.get("draft") or data.get("prerelease"):
        return None
    tag = data.get("tag_name", "")
    candidate = version_key(tag)
    if not tag.startswith("v") or not candidate[3] or candidate <= version_key(current):
        return None
    name = asset_name(system, arch)
    prefix = f"{REPOSITORY}/releases/download/{quote(tag, safe='')}/"
    assets = {asset["name"]: asset for asset in data.get("assets", []) if isinstance(asset, dict) and "name" in asset}
    if name not in assets or "SHA256SUMS.txt" not in assets:
        return None  # A partially uploaded release must never be offered.
    for filename in (name, "SHA256SUMS.txt"):
        if assets[filename].get("browser_download_url") != prefix + filename:
            raise ValueError("Update assets must belong to the same GitHub release.")
    size = assets[name].get("size", 0)
    if type(size) is not int or not 0 <= size <= 4 * 1024**3:
        raise ValueError("Invalid update download size.")
    return Release(tag, str(data.get("body") or "")[:65536], name, prefix + name,
                   prefix + "SHA256SUMS.txt", size)


def expected_sha256(manifest: str, filename: str) -> str:
    matches = []
    for line in manifest.splitlines():
        match = re.fullmatch(r"([0-9a-fA-F]{64}) [ *](.+)", line)
        if match and match[2] in {filename, "./" + filename}:
            matches.append(match[1].lower())
    if len(matches) != 1:
        raise ValueError("The release has no unique SHA-256 checksum for this download.")
    return matches[0]


class UpdateChecker:
    """One scheduler/worker, sharing the server's lock with activity mutations.

    Construction is inert. Only the normal desktop launch calls start(); smoke
    checks and tests never schedule outgoing requests. All HTTP is injectable.
    """

    def __init__(self, config: Config, *, busy: Callable[[], bool], lock: Any,
                 install: Callable[[Path, str], None], changed: Callable[[], None] = lambda: None,
                 opener: Callable | None = None, clock: Callable[[], float] = time.time,
                 current: str = __version__, system: str | None = None, arch: str | None = None) -> None:
        self.config, self.busy, self.lock = config, busy, lock
        self.install, self.changed, self.opener, self.clock = install, changed, opener or open_https, clock
        self.current, self.system, self.arch = current, system, arch
        self.release: Release | None = None
        self.installing = False
        self._state = "idle"
        self._error: str | None = None
        self._completed = self._total = 0
        self._check_pending = self._install_pending = False
        self._next_check = clock() + 10
        self._stop = threading.Event()
        self._scheduler: threading.Thread | None = None
        self._worker: threading.Thread | None = None
        self._directory: Path | None = None
        self._verified: Path | None = None
        self._was_busy = False

    def snapshot(self) -> dict[str, Any]:
        with self.lock:
            busy = self.busy()
            release = self.release if not busy else None
            return {"current_version": self.current, "automatic": self.config.auto_update_check,
                    "last_checked": self.config.update_last_checked or None,
                    "state": "deferred" if busy and (self.release or self._check_pending) else self._state,
                    "available": release is not None and not self.installing,
                    "version": release.tag if release else None, "notes": release.notes if release else "",
                    "completed": self._completed, "total": self._total,
                    "error": self._error if not busy else None, "busy": busy}

    def refresh_menu(self) -> None:
        try:
            self.changed()
        except Exception:
            logger.info("Could not refresh the update menu")

    def start(self) -> None:
        with self.lock:
            if self._scheduler or self._stop.is_set():
                return
            self._scheduler = threading.Thread(target=self._run, name="callscribe-updates", daemon=True)
            self._scheduler.start()

    def _run(self) -> None:
        while not self._stop.wait(1):
            self.tick()

    def tick(self) -> None:
        with self.lock:
            if self._stop.is_set():
                return
            busy = self.busy()
            if busy != self._was_busy:
                self._was_busy = busy
                self.refresh_menu()
            if busy or self.installing or (self._worker and self._worker.is_alive()):
                return
            if self._install_pending and self.release:
                task = self._handoff if self._verified else self._download
                self._state = "verifying" if self._verified else "downloading"
            elif self._check_pending or (self.config.auto_update_check and self.clock() >= self._next_check):
                self._check_pending = False
                self._next_check = self.clock() + DAY
                self._state = "checking"
                task = self._check
            else:
                return
            self._error = None
            self._worker = threading.Thread(target=task, name="callscribe-update-worker", daemon=True)
            self._worker.start()
        self.refresh_menu()

    def check_now(self) -> dict[str, Any]:
        with self.lock:
            if self._state != "checking":
                self._check_pending = True
        self.tick()
        return self.snapshot()

    def update_now(self) -> dict[str, Any]:
        with self.lock:
            if not self.release:
                raise RuntimeError("Check for an available update first.")
            if not self.installing:
                self._install_pending = True
        self.tick()
        return self.snapshot()

    def _request(self, url: str):
        if urlparse(url).scheme != "https":
            raise ValueError("Update downloads require HTTPS.")
        request = Request(url, headers={"User-Agent": "CallScribe-Updater", "Accept": "application/vnd.github+json" if url == LATEST_URL else "application/octet-stream"})
        return self.opener(request, timeout=HTTP_TIMEOUT)

    def _read(self, url: str, limit: int) -> bytes:
        with self._request(url) as response:
            value = response.read(limit + 1)
        if len(value) > limit:
            raise ValueError("Update response is too large.")
        return value

    def _check(self) -> None:
        attempted = False
        try:
            with self.lock:
                if self.busy() or self._stop.is_set():
                    self._check_pending = True
                    self._state = "deferred"
                    return
                attempted = True
            data = json.loads(self._read(LATEST_URL, 2 * 1024**2))
            if not isinstance(data, dict):
                raise ValueError("Invalid release response.")
            release = newer_release(data, self.current, self.system, self.arch)
            with self.lock:
                if not self._stop.is_set():
                    if release != self.release:
                        self._cleanup()
                    self.release = release
                    self._state = "available" if release else "idle"
        except Exception as exc:
            # Offline, GitHub rate limits and malformed releases never interrupt
            # a call or show an error dialog, including for a manual check.
            logger.info("Update check skipped (%s)", type(exc).__name__)
            with self.lock:
                self._state = "available" if self.release else "idle"
        finally:
            with self.lock:
                if attempted and not self._stop.is_set():
                    self.config.update_last_checked = self.clock()
                    try:
                        self.config.save()
                    except OSError:
                        logger.info("Could not save the last update check time")
            self.refresh_menu()

    def _download(self) -> None:
        try:
            with self.lock:
                if self.busy() or self._stop.is_set():
                    self._state = "deferred"
                    return
            release = self.release
            assert release is not None
            expected = expected_sha256(self._read(release.checksum_url, 1024**2).decode("utf-8"), release.asset)
            with self.lock:
                if self._stop.is_set():
                    return
                if self.busy():
                    self._state = "deferred"
                    return
                self._directory = Path(tempfile.mkdtemp(prefix="callscribe-update-"))
                destination = self._directory / release.asset
                self._completed, self._total = 0, release.size
            digest = hashlib.sha256()
            with self._request(release.asset_url) as response, destination.open("xb") as output:
                while chunk := response.read(256 * 1024):
                    if self._stop.is_set():
                        return
                    output.write(chunk)
                    digest.update(chunk)
                    with self.lock:
                        self._completed += len(chunk)
                        if self._completed > (release.size or 4 * 1024**3):
                            raise ValueError("The update download has an unexpected size.")
            with self.lock:
                self._state = "verifying"
            if not hmac.compare_digest(digest.hexdigest(), expected):
                raise ValueError("SHA-256 mismatch. The update was refused. Check again and retry.")
            if release.size and self._completed != release.size:
                raise ValueError("The update download is incomplete. Try again.")
            with self.lock:
                if self._stop.is_set():
                    return
                self._verified = destination
            self._handoff()
        except (HTTPError, URLError, TimeoutError, ConnectionError) as exc:
            logger.info("Update download skipped (%s)", type(exc).__name__)
            with self.lock:
                self._state, self._install_pending = "available", False
        except Exception as exc:
            logger.info("Update refused (%s)", type(exc).__name__)
            with self.lock:
                self._state, self._install_pending = "error", False
                self._error = str(exc) if isinstance(exc, ValueError) else "Could not download the update. Check free disk space and try again."
        finally:
            with self.lock:
                if not self._verified or (self._stop.is_set() and not self.installing):
                    self._cleanup()
            self.refresh_menu()

    def _handoff(self) -> None:
        with self.lock:
            if self._stop.is_set():
                if not self.installing:
                    self._cleanup()
                return
            if self.busy():
                self._state = "deferred"
                return
            # Reserve shutdown under the same lock as recording/job submission.
            # The native installer runs outside it so server shutdown can finish.
            self.installing = True
            self._install_pending = False
            self._state = "installing"
            path, release = self._verified, self.release
        self.refresh_menu()
        try:
            assert path is not None and release is not None
            self.install(path, release.tag)
        except Exception:
            logger.info("Could not open the verified update installer")
            with self.lock:
                self.installing, self._state = False, "error"
                self._error = "Could not open the installer. Try Update again."
            self.refresh_menu()

    def _cleanup(self) -> None:
        if self._directory:
            shutil.rmtree(self._directory, ignore_errors=True)
            self._directory = self._verified = None

    def stop(self) -> None:
        self._stop.set()
        if self._scheduler and self._scheduler is not threading.current_thread():
            self._scheduler.join(timeout=2)
        # The installer/DMG must outlive this process. Other temporary downloads
        # can be discarded after a worker has closed its file handles.
        worker = self._worker
        if worker and worker is not threading.current_thread():
            worker.join(timeout=0.1)
        with self.lock:
            if not self.installing and not (worker and worker.is_alive()):
                self._cleanup()
