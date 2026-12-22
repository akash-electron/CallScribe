"""Optional macOS menu-bar / Windows tray integration."""

from __future__ import annotations

import os
from datetime import datetime
from importlib.resources import files
from pathlib import Path
import platform
import plistlib
import subprocess
import threading
import time
from typing import Any

from .audio import AudioRecorder
from .config import Config
from .detection import AutoDetector, auto_call_active, detected_app_id
from .app_catalog import app_label
from .callers import read_caller
from .notifications import notify, use_tray
from .logging_setup import configure_logging, shutdown_logging
from .processing import CallProcessor, InboxWatcher
from .server import make_server
from .rules import Caller, ConsentGate, DetectedCall
from .errors import friendly_error


def reveal_file(path: Path) -> None:
    if platform.system() == "Darwin":
        subprocess.run(["open", "-R", str(path)], check=True)
    elif platform.system() == "Windows":
        subprocess.run(["explorer", "/select,", str(path)], check=False)
    else:
        subprocess.run(["xdg-open", str(path.parent)], check=True)


def show_on_dock_click(app: Any) -> None:
    """Closing the window only hides it; pywebview does not handle the Dock's reopen event."""
    import objc
    from webview.platforms.cocoa import BrowserView

    def reopen(_delegate: Any, _application: Any, _visible: bool) -> bool:
        app.open_window()
        return True

    objc.classAddMethods(BrowserView.AppDelegate, [objc.selector(
        reopen, selector=b"applicationShouldHandleReopen:hasVisibleWindows:", signature=b"Z@:@Z")])


class TrayApp:
    def __init__(self, config: Config | None = None) -> None:
        self.config = config or Config.load()
        self.config.ensure_dirs()
        configure_logging(self.config.call_notes_dir)
        self.recorder = AudioRecorder(
            self.config.working_dir,
            self.config.sample_rate,
            self.config.mic_device,
            self.config.system_device,
            app_name=self.config.app_name,
            on_warning=lambda message: notify("CallScribe", message),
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
        self.last_event = "Ready for a call"
        self._last_error_notification = float("-inf")
        self.consent = ConsentGate()
        self._observed_call: DetectedCall | None = None
        self._auto_recording_key: object = None
        self._prompted_call: str | None = None

    def start_services(self, *, watch: bool = True, auto_detect: bool = True) -> None:
        if self.http_thread:
            return
        self.http_server.resume_pending()
        self.http_server.start_lan()
        self.http_thread = threading.Thread(target=self.http_server.serve_forever, name="callscribe-http", daemon=True)
        self.http_thread.start()
        if watch:
            self.watcher_thread = threading.Thread(target=self.watcher.run, name="callscribe-inbox", daemon=True)
            self.watcher_thread.start()
        if auto_detect and self.config.auto_detect:
            self.set_auto_detect(True)

    def start_recording(self, app_name: str | None = None) -> None:
        with self.http_server.mutation_lock, self._recording_lock:
            self.http_server.require_not_installing()
            if self.http_server.setup_wizard.busy:
                raise RuntimeError("Wait for the setup test or download to finish.")
            if self.recorder.is_recording:
                return
            self.recording_app = app_name or self.config.app_name
            try:
                files = self.recorder.start(self.recording_app)
            except Exception as exc:
                self.last_error = friendly_error(exc, "recording")
                raise RuntimeError(self.last_error) from exc
            self.last_error = None
            self.last_event = f"{self.recording_app} recording started {datetime.now():%H:%M}" + (", recording mic only" if files.mic_only else "")
            self.http_server.updates.refresh_menu()
            notify("CallScribe", files.warning or "Recording. Remember to tell the other person.")

    def stop_recording(self) -> None:
        with self.http_server.mutation_lock, self._recording_lock:
            stopped_key = self._auto_recording_key
            files = self.recorder.stop()
            if files:
                self.http_server.submit_recording(files, self.recording_app)
                self.last_event = f"{self.recording_app} recording saved {datetime.now():%H:%M}; creating notes"
                if self.recorder.stop_error:
                    self._detection_error("stop", self.recorder.stop_error)
            self._auto_recording_key = None
            current = self.consent.call
            current_key = (current.app_id, current.caller.key(self.config.rules.default_country_code)) if current else None
            # Stopping the old capture must not answer a new caller's prompt.
            if current and (stopped_key is None or stopped_key == current_key):
                self.consent.decision = "skip"
            self.http_server.updates.refresh_menu()

    def recording_status(self) -> dict[str, Any]:
        with self._recording_lock:
            recording = self.recorder.is_recording
            elapsed = max(0, self.recorder.clock() - self.recorder.started_at) if recording and self.recorder.started_at is not None else 0
            return {"recording": recording, "elapsed": elapsed, "app_name": self.recording_app,
                    "auto_detect": self._auto_detect_enabled, "levels": self.recorder.levels,
                    "warning": self.recorder.recording_warning if recording else None, "last_event": self.last_event,
                    "consent": self.consent.pending(self.config.rules)}

    def settings_changed(self, previous: Config) -> None:
        from .summarizer import SummaryGenerator
        from .transcription import transcriber_for_config

        if (previous.model, previous.language, previous.transcription_provider, previous.openai_base_url, previous.openai_transcription_model) != (
                self.config.model, self.config.language, self.config.transcription_provider, self.config.openai_base_url, self.config.openai_transcription_model):
            self.processor.transcriber = transcriber_for_config(self.config)
        self.processor.summarizer = SummaryGenerator(self.config)
        self.recorder.output_dir = self.config.working_dir
        self.recorder.mic_device = self.config.mic_device
        self.recorder.system_device = self.config.system_device
        self.recorder.app_name = self.config.app_name
        configure_logging(self.config.call_notes_dir)
        self.set_auto_detect(self.config.auto_detect)
        if self._icon:
            self._icon.update_menu()

    def set_auto_detect(self, enabled: bool) -> None:
        if enabled and self.detector is None:
            self.detector = AutoDetector(
                self._auto_start,
                self.stop_recording,
                self.config.poll_seconds,
                active_fn=self._observe_call,
                stop_fn=self._should_auto_stop,
                stop_on_inactive=True,
                on_error=self._detection_error,
            )
            self._auto_detect_enabled = True
            try:
                self.detector.start()
            except Exception:
                self.detector = None
                self._auto_detect_enabled = False
                raise
        elif not enabled and self.detector:
            self._auto_detect_enabled = False
            self.detector.stop()
            self.detector = None
            self._auto_detect_enabled = False
            self.consent.reset()

    def rules_changed(self) -> None:
        with self._recording_lock:
            self.consent.reset()
            self._observed_call = None
            self._prompted_call = None

    def _observe_call(self) -> bool:
        rules = self.config.rules
        active = auto_call_active(rules.apps)
        app_id = detected_app_id(rules.apps) if active else None
        caller = read_caller(app_id, rules.default_country_code) if app_id and rules.needs_caller else Caller()
        with self.http_server.mutation_lock, self._recording_lock:
            if not self._auto_detect_enabled or self._shutdown or rules != self.config.rules:
                self._observed_call = None
                self.consent.reset()
                return False
            self._observed_call = DetectedCall(app_id, caller) if app_id else None
            self.consent.observe(self._observed_call, rules)
            return self._observed_call is not None

    def _should_auto_stop(self) -> bool:
        call = self._observed_call
        current_key = (call.app_id, call.caller.key(self.config.rules.default_country_code)) if call else None
        return (not self.recorder.is_recording or current_key != self._auto_recording_key or
                self.recorder.them_silent_for(self.config.silence_seconds))

    def _auto_start(self) -> bool:
        with self.http_server.mutation_lock, self._recording_lock:
            if not self._auto_detect_enabled or self._shutdown:
                return False
            if self.recorder.is_recording:
                return False  # Manual recordings own their own stop control.
            decision = self.consent.observe(self._observed_call, self.config.rules)
            call = self._observed_call
            if call is None:
                return False
            label = app_label(call.app_id)
            if decision == "ask":
                self.last_event = f"{label}: {call.caller.label} — waiting for Record / Skip"
                if self._prompted_call != self.consent.id:
                    self._prompted_call = self.consent.id
                    notify("CallScribe", f"{label} call: open CallScribe to choose Record or Skip. Default: {self.config.rules.ask_default} after {self.config.rules.ask_seconds}s.")
                    self.open_window()
                return False
            if decision == "skip":
                self.last_event = f"{label}: {call.caller.label} — skipped by recording rules"
                return False
            self.start_recording(label)
            self._auto_recording_key = (call.app_id, call.caller.key(self.config.rules.default_country_code))
            self.last_event = f"{label} call detected {datetime.now():%H:%M}, recording" + (" mic only" if self.recorder.files.mic_only else "")
            return True

    def resolve_consent(self, call_id: str, decision: str) -> None:
        # Re-observe before consuming a UI choice; an ended or changed call
        # invalidates the old prompt even between detector polls.
        self._observe_call()
        with self.http_server.mutation_lock, self._recording_lock:
            self.consent.observe(self._observed_call, self.config.rules)
            self.consent.choose(call_id, decision)
            self.last_event = "Call choice saved; recording will follow on the next detection check."

    def _detection_error(self, operation: str, error: Exception) -> None:
        self.last_error = friendly_error(error, "recording" if operation == "start" else "operation")
        self.last_event = f"{self.last_error} ({datetime.now():%H:%M})"
        now = time.monotonic()
        if now - self._last_error_notification >= 60:
            notify("CallScribe", self.last_error)
            self._last_error_notification = now

    def toggle_auto_detect(self, _icon: Any = None, _item: Any = None) -> None:
        try:
            self.http_server.save_settings({"auto_detect": not self._auto_detect_enabled})
        except Exception as exc:
            self.last_error = friendly_error(exc)
            notify("CallScribe", self.last_error)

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

    def update_available(self) -> bool:
        update = self.http_server.updates.snapshot()
        return update["available"] and update["state"] in {"available", "error"}

    def update_from_tray(self) -> None:
        self.open_window()
        self.http_server.updates.update_now()

    def install_update(self, path: Path, tag: str) -> None:
        if platform.system() == "Windows":
            # A visible per-user installer; never request a silent installation.
            subprocess.Popen([str(path)], cwd=str(path.parent))
        elif platform.system() == "Darwin":
            mounted = subprocess.run(
                ["hdiutil", "attach", "-readonly", "-nobrowse", "-plist", str(path)],
                check=True, capture_output=True, timeout=60,
            )
            volumes = [entity["mount-point"] for entity in plistlib.loads(mounted.stdout).get("system-entities", [])
                       if entity.get("mount-point")]
            if not volumes:
                raise RuntimeError("The update disk image could not be mounted.")
            subprocess.run(["open", "-a", "Finder", volumes[0]], check=True, timeout=15)
            # A dialog stays visible after the app quits, including when system
            # notifications are disabled. No app files are copied or replaced.
            message = f"CallScribe will now quit. After it quits, drag CallScribe {tag} from the open disk image to Applications, then reopen CallScribe."
            import json
            subprocess.Popen(["osascript", "-e", f'display dialog {json.dumps(message)} with title "CallScribe update" buttons {{"OK"}} default button "OK"'])
        else:
            raise RuntimeError("Desktop updates require macOS or Windows.")
        self.quit()

    def shutdown(self) -> None:
        if self._shutdown:
            return
        self._shutdown = True
        try:
            self.http_server.updates.stop()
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
            elif self.http_server.lan_thread and self.http_server.lan_thread.is_alive():
                self.http_server.lan_server.shutdown()
            self.http_server.server_close()
            if self.watcher_thread and self.watcher_thread is not threading.current_thread():
                self.watcher_thread.join(timeout=2)
        finally:
            shutdown_logging()

    def create_icon(self) -> Any:
        try:
            import pystray
            from PIL import Image
        except ImportError as exc:
            raise RuntimeError("Install tray dependencies with: pip install 'callscribe[tray]'") from exc

        icon_type = pystray.Icon
        mac = platform.system() == "Darwin"
        if mac:
            # pystray 0.19 has no public template-image option. Mark every new
            # NSImage as a template so AppKit supplies the current menu-bar tint.
            class TemplateIcon(pystray.Icon):
                @staticmethod
                def _on_main(callback) -> None:
                    # Settings/recording callbacks run on HTTP/audio threads.
                    # Newer AppKit aborts on off-main NSStatusItem mutations.
                    if threading.current_thread() is threading.main_thread():
                        callback()
                    else:
                        from PyObjCTools import AppHelper
                        AppHelper.callAfter(callback)

                def _update_menu(self) -> None:
                    self._on_main(super()._update_menu)

                def _update_title(self) -> None:
                    self._on_main(super()._update_title)

                def _update_icon(self) -> None:
                    self._on_main(super()._update_icon)

                def _show(self) -> None:
                    self._on_main(super()._show)

                def _hide(self) -> None:
                    self._on_main(super()._hide)

                def _stop(self) -> None:
                    self._on_main(super()._stop)

                def _assert_image(self) -> None:
                    super()._assert_image()
                    self._icon_image.setTemplate_(True)

            icon_type = TemplateIcon
        asset = "tray-template.png" if mac else "tray.png"
        with files("callscribe").joinpath("icons", asset).open("rb") as source:
            with Image.open(source) as logo:
                image = logo.convert("RGBA")
        self._icon = icon_type(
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
                pystray.MenuItem(
                    lambda _item: "Update available · " + (self.http_server.updates.snapshot()["version"] or ""),
                    lambda: self.update_from_tray(), visible=lambda _item: self.update_available(),
                ),
                pystray.MenuItem("Quit", lambda icon, item: self.quit()),
            ),
        )
        if platform.system() == "Windows":
            use_tray(self._icon.notify)
        elif mac:
            show_on_dock_click(self)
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
