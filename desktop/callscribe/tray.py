"""Optional macOS menu-bar / Windows tray integration."""

from __future__ import annotations

import os
from pathlib import Path
import platform
import subprocess
import threading
from typing import Any

from .audio import AudioRecorder
from .config import Config
from .detection import AutoDetector
from .notifications import notify
from .processing import CallProcessor, InboxWatcher
from .server import make_server


def reveal_file(path: Path) -> None:
    if platform.system() == "Darwin":
        subprocess.run(["open", "-R", str(path)], check=True)
    elif platform.system() == "Windows":
        subprocess.run(["explorer", "/select,", str(path)], check=False)
    else:
        subprocess.run(["xdg-open", str(path.parent)], check=True)


class TrayApp:
    def __init__(self, config: Config | None = None) -> None:
        self.config = config or Config.load()
        self.config.ensure_dirs()
        self.recorder = AudioRecorder(
            self.config.working_dir,
            self.config.sample_rate,
            self.config.mic_device,
            self.config.system_device,
        )
        self.processor = CallProcessor(self.config)
        self.http_server = make_server(self.config, self.processor, controller=self)
        self.watcher = InboxWatcher(self.config, self.http_server, self.config.poll_seconds)
        self.http_thread: threading.Thread | None = None
        self.watcher_thread: threading.Thread | None = None
        self.detector: AutoDetector | None = None
        self._auto_detect_enabled = False
        self._icon: Any = None
        self.window: Any = None
        self._quitting = False
        self._shutdown = False
        self._recording_lock = threading.RLock()
        self.recording_app = self.config.app_name
        self.last_error: str | None = None

    def start_services(self, *, watch: bool = True, auto_detect: bool = True) -> None:
        if self.http_thread:
            return
        self.http_thread = threading.Thread(target=self.http_server.serve_forever, name="callscribe-http", daemon=True)
        self.http_thread.start()
        if watch:
            self.watcher_thread = threading.Thread(target=self.watcher.run, name="callscribe-inbox", daemon=True)
            self.watcher_thread.start()
        if auto_detect and self.config.auto_detect:
            self.set_auto_detect(True)

    def start_recording(self, app_name: str | None = None) -> None:
        with self.http_server.mutation_lock, self._recording_lock:
            if self.recorder.is_recording:
                return
            self.recording_app = app_name or self.config.app_name
            try:
                self.recorder.start(self.recording_app)
            except Exception as exc:
                self.last_error = str(exc)
                raise
            self.last_error = None
            notify("CallScribe", "Recording. Remember to tell the other person.")

    def stop_recording(self) -> None:
        with self.http_server.mutation_lock, self._recording_lock:
            files = self.recorder.stop()
            if files:
                self.http_server.submit_recording(files, self.recording_app)

    def recording_status(self) -> dict[str, Any]:
        recording = self.recorder.is_recording
        elapsed = max(0, self.recorder.clock() - self.recorder.started_at) if recording and self.recorder.started_at is not None else 0
        return {"recording": recording, "elapsed": elapsed, "app_name": self.recording_app,
                "auto_detect": self._auto_detect_enabled, "levels": self.recorder.levels}

    def settings_changed(self, previous: Config) -> None:
        from .summarizer import SummaryGenerator
        from .transcription import WhisperTranscriber

        if previous.model != self.config.model:
            self.processor.transcriber = WhisperTranscriber(self.config.model, self.config.fallback_model, self.config.language)
        self.processor.summarizer = SummaryGenerator(self.config)
        self.recorder.output_dir = self.config.working_dir
        self.set_auto_detect(self.config.auto_detect)
        if self._icon:
            self._icon.update_menu()

    def set_auto_detect(self, enabled: bool) -> None:
        if enabled and self.detector is None:
            self.detector = AutoDetector(
                self._auto_start,
                self.stop_recording,
                self.config.poll_seconds,
                stop_fn=lambda: self.recorder.them_silent_for(self.config.silence_seconds)
                if platform.system() == "Darwin"
                else None,
                stop_on_inactive=platform.system() != "Darwin",
            )
            self._auto_detect_enabled = True
            try:
                self.detector.start()
            except Exception:
                self.detector = None
                self._auto_detect_enabled = False
                raise
        elif not enabled and self.detector:
            self.detector.stop()
            self.detector = None
            self._auto_detect_enabled = False

    def _auto_start(self) -> None:
        from .detection import detected_app_name

        try:
            self.start_recording(detected_app_name() or self.config.app_name)
        except Exception as exc:
            self.last_error = str(exc)
            notify("CallScribe", f"Could not start recording: {exc}")
            raise

    def toggle_auto_detect(self, _icon: Any = None, _item: Any = None) -> None:
        try:
            self.http_server.save_settings({"auto_detect": not self._auto_detect_enabled})
        except Exception as exc:
            self.last_error = str(exc)
            notify("CallScribe", str(exc))

    def open_window(self) -> None:
        if self.window:
            self.window.show()
            self.window.restore()

    def open_notes(self) -> None:
        path = self.config.call_notes_dir
        if platform.system() == "Darwin":
            subprocess.run(["open", str(path)], check=False)
        elif platform.system() == "Windows":
            os.startfile(str(path))  # type: ignore[attr-defined]
        else:
            subprocess.run(["xdg-open", str(path)], check=False)

    def shutdown(self) -> None:
        if self._shutdown:
            return
        self._shutdown = True
        if self.detector:
            self.detector.stop()
            self.detector = None
        self.watcher.stop()
        if self.recorder.is_recording:
            self.stop_recording()
        # ``shutdown`` blocks until ``serve_forever`` has entered its loop;
        # unit callers may construct a TrayApp without starting the tray.
        if self.http_thread and self.http_thread.is_alive():
            self.http_server.shutdown()
        self.http_server.server_close()
        if self.watcher_thread and self.watcher_thread is not threading.current_thread():
            self.watcher_thread.join(timeout=2)

    def create_icon(self) -> Any:
        try:
            import pystray
            from PIL import Image, ImageDraw
        except ImportError as exc:
            raise RuntimeError("Install tray dependencies with: pip install 'callscribe[tray]'") from exc

        image = Image.new("RGB", (64, 64), "#202124")
        draw = ImageDraw.Draw(image)
        draw.ellipse((12, 12, 52, 52), fill="#37d67a")
        self._icon = pystray.Icon(
            "CallScribe",
            image,
            "CallScribe",
            pystray.Menu(
                pystray.MenuItem("Open CallScribe", lambda: self.open_window(), default=True),
                pystray.MenuItem("Start recording", lambda: self._manual_start()),
                pystray.MenuItem("Stop recording", lambda: self.stop_recording()),
                pystray.MenuItem(
                    "Auto-detect calls",
                    self.toggle_auto_detect,
                    checked=lambda _item: self._auto_detect_enabled,
                ),
                pystray.MenuItem("Open notes folder", lambda: self.open_notes()),
                pystray.MenuItem("Quit", lambda icon, item: self.quit()),
            ),
        )
        return self._icon

    def _manual_start(self) -> None:
        try:
            self.start_recording()
        except Exception as exc:
            notify("CallScribe", str(exc))

    def quit(self) -> None:
        self._quitting = True
        if self._icon:
            self._icon.stop()
        if self.window:
            self.window.destroy()
        self.shutdown()

    def run(self) -> None:
        # Both entry points share one native UI loop, server and recorder.
        from .app import run_app

        run_app(self.config, show=False, application=self)


def run_tray(config: Config | None = None) -> None:
    TrayApp(config).run()


__all__ = ["TrayApp", "run_tray"]
