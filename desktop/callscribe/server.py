"""Certificate-pinned HTTPS for phones and a separate secret-protected local UI."""

from __future__ import annotations

from dataclasses import dataclass, fields, replace
from datetime import datetime
import hmac
from http import HTTPStatus
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from importlib.resources import files
import ipaddress
import json
import logging
import os
from pathlib import Path
import secrets
from socketserver import TCPServer
import ssl
import threading
import time
from typing import Any, Callable
from urllib.parse import parse_qs, unquote, urlparse
import uuid

from .audio import RecordingFiles
from .config import Config, SettingsValidationError
from . import diagnostics
from .notes import NotesRepository
from .pending import PendingCalls
from .processing import CallProcessor, ProcessResult
from .privacy import retain_audio
from .rules import RecordingRules
from .tls import ensure_identity
from .uploads import UploadLimiter, UploadTooLarge, receive_audio
from .model_downloads import OllamaPull
from .onboarding import SetupWizard
from .errors import friendly_error
from .updates import UpdateChecker

logger = logging.getLogger(__name__)


@dataclass(slots=True)
class UploadJob:
    id: str
    path: Path
    status: str = "processing"
    result: ProcessResult | None = None
    error: str | None = None
    app_name: str = "Phone"
    stage: str = "transcribing"
    created_at: str = ""

    def __post_init__(self) -> None:
        if not self.created_at:
            self.created_at = datetime.now().isoformat()


class JobStore:
    def __init__(self) -> None:
        self._jobs: dict[str, UploadJob] = {}
        self._lock = threading.Lock()

    def add(self, job: UploadJob) -> None:
        with self._lock:
            self._jobs[job.id] = job

    def get(self, note_id: str) -> UploadJob | None:
        with self._lock:
            job = self._jobs.get(note_id)
            return replace(job) if job else None

    def all(self) -> list[UploadJob]:
        with self._lock:
            return [replace(job) for job in self._jobs.values()]

    def remove(self, note_id: str) -> None:
        with self._lock:
            self._jobs.pop(note_id, None)

    def update(self, note_id: str, **changes: object) -> None:
        with self._lock:
            job = self._jobs[note_id]
            for key, value in changes.items():
                setattr(job, key, value)


class CallScribeHTTPServer(ThreadingHTTPServer):
    daemon_threads = True
    # On Windows this option lets two processes share the port, unlike on Unix.
    allow_reuse_address = os.name != "nt"
    block_on_close = False

    def __init__(self, server_address: tuple[str, int], config: Config,
                 processor: CallProcessor | None = None, controller: Any = None, *,
                 lan: bool = False, service: CallScribeHTTPServer | None = None,
                 tls_context: ssl.SSLContext | None = None) -> None:
        if tls_context is None and server_address[0] not in {"127.0.0.1", "localhost", "::1"}:
            raise ValueError("Plain HTTP may listen only on loopback. Use make_server for LAN HTTPS.")
        if lan and tls_context is None:
            raise ValueError("The phone listener requires HTTPS.")
        self.config = config
        self.config.ensure_dirs()
        if not config.config_path.exists():
            config.save()
        self.lan = lan
        self.service = service or self
        self.ui_secret = secrets.token_urlsafe(32)
        self.lan_server: CallScribeHTTPServer | None = None
        self.lan_thread: threading.Thread | None = None
        self.upload_limiter = UploadLimiter()
        self._last_retention = float("-inf")
        self.processor = processor or CallProcessor(config)
        self.controller = controller
        self.notes = NotesRepository(config)
        self.jobs = JobStore()
        self.pending = PendingCalls(config)
        self._closing = False
        self._processing_lock = threading.Lock()
        self.mutation_lock = threading.RLock()
        self._active_job: str | None = None
        self.ollama_pull = OllamaPull()
        self.setup_wizard = SetupWizard(config)
        self._tested_cloud: tuple[str, str] | None = None
        self.updates = service.updates if service else UpdateChecker(
            config, busy=self.update_busy, lock=self.mutation_lock,
            install=self._install_update, changed=self._update_menu,
        )
        if service is None and isinstance(self.processor, CallProcessor):
            self.processor.on_stage = self._stage_changed
        super().__init__(server_address, CallScribeRequestHandler)
        if tls_context:
            self.socket = tls_context.wrap_socket(self.socket, server_side=True, do_handshake_on_connect=False)

    def server_bind(self) -> None:
        # HTTPServer.server_bind performs reverse DNS, which can stall offline
        # startup. These listeners need only their actual bind address and port.
        TCPServer.server_bind(self)
        self.server_name, self.server_port = self.server_address[:2]

    @property
    def phone_port(self) -> int:
        return self.lan_server.server_port if self.lan_server else self.server_port

    def start_lan(self) -> None:
        if self.lan_server and not self.lan_thread:
            self.lan_thread = threading.Thread(target=self.lan_server.serve_forever, name="callscribe-https", daemon=True)
            self.lan_thread.start()

    def shutdown(self) -> None:
        if self.lan_thread and self.lan_thread.is_alive():
            self.lan_server.shutdown()
            self.lan_thread.join(timeout=2)
        super().shutdown()

    def server_close(self) -> None:
        self._closing = True
        if self.service is self:
            self.updates.stop()
        self.setup_wizard.close()
        if self.lan_server:
            self.lan_server.server_close()
        super().server_close()

    def service_actions(self) -> None:
        if self.service is not self or time.monotonic() - self._last_retention < 3600:
            return
        self._last_retention = time.monotonic()
        with self.mutation_lock:
            protected = [job.path for job in self.jobs.all() if job.status == "processing"]
            protected.extend(Path(str(entry[key])) for entry in self.pending.all().values()
                             for key in ("you", "them", "mixed") if key in entry)
            recorder = getattr(self.controller, "recorder", None)
            if recorder and recorder.is_recording and recorder.files:
                protected.extend((recorder.files.you, recorder.files.them, recorder.files.mixed))
            retain_audio(self.config.call_notes_dir, self.config.audio_retention_days, protected=protected)

    def _stage_changed(self, stage: str, _app_name: str) -> None:
        if self._active_job:
            self.jobs.update(self._active_job, stage=stage)

    def update_busy(self) -> bool:
        recording = self.controller.recording_status()["recording"] if self.controller else False
        return recording or self.setup_wizard.busy or any(job.status == "processing" for job in self.jobs.all())

    def _update_menu(self) -> None:
        icon = getattr(self.controller, "_icon", None)
        if icon:
            icon.update_menu()

    def _install_update(self, path: Path, tag: str) -> None:
        if self.controller is None:
            raise RuntimeError("Open the desktop app to install updates.")
        self.controller.install_update(path, tag)

    def require_not_installing(self) -> None:
        if self.updates.installing:
            raise RuntimeError("CallScribe is quitting to install an update. Reopen it after installation.")

    def _execute(self, job: UploadJob, process: Callable[[], ProcessResult]) -> ProcessResult | None:
        # Whisper and its model cache are shared by uploads, the watcher and
        # recordings. Only one background task uses them at a time.
        with self._processing_lock:
            self._active_job = job.id
            try:
                result = process()
                self.jobs.update(job.id, status="ready", result=result)
                self.pending.remove(job.id)
                return result
            except Exception as exc:
                if not self._closing:  # Quitting can break a call midway; resume it at the next launch.
                    self.pending.remove(job.id)
                logger.exception("Call processing failed")
                self.jobs.update(job.id, status="error", error=friendly_error(exc, "processing"))
                return None
            finally:
                self._active_job = None
                self.updates.refresh_menu()

    def submit_file(self, path: Path, *, app_name: str = "Phone", note_id: str | None = None,
                    background: bool = True, created_at: datetime | None = None, resume: bool = False) -> UploadJob:
        with self.mutation_lock:
            self.require_not_installing()
            created_at = created_at or datetime.now()
            job = UploadJob(note_id or uuid.uuid4().hex, path, app_name=app_name, created_at=created_at.isoformat())
            self.jobs.add(job)
            if background:  # The watcher finds its own unfinished files again.
                self.pending.add(job.id, {"path": str(path), "app_name": app_name, "created_at": job.created_at})
            self.updates.refresh_menu()
        process = lambda: self.processor.process_file(path, app_name=app_name, note_id=job.id, notify_when_ready=False, created_at=created_at)
        if resume:
            process = self._resuming(job.id, process)
        if background:
            threading.Thread(target=self._execute, args=(job, process), name=f"callscribe-process-{job.id}", daemon=True).start()
        else:
            self._execute(job, process)
        return self.jobs.get(job.id) or job

    def process_file(self, source: Path) -> ProcessResult:
        """The watcher uses the same tracked processing queue as the window."""
        stat = source.stat()
        # Retries of the same file update one call instead of adding a failed call each time.
        note_id = uuid.uuid5(uuid.NAMESPACE_URL, f"{source.resolve()}:{stat.st_mtime_ns}:{stat.st_size}").hex
        job = self.submit_file(source, app_name=source.stem, note_id=note_id, background=False,
                               created_at=datetime.fromtimestamp(stat.st_mtime), resume=True)
        if job.result is None:
            raise RuntimeError(job.error or "Processing failed.")
        return job.result

    def _resuming(self, note_id: str, process: Callable[[], ProcessResult]) -> Callable[[], ProcessResult]:
        """A call interrupted while summarizing already has its transcript; do not write a second note."""
        def run() -> ProcessResult:
            try:
                path = self.notes.find(note_id)
            except FileNotFoundError:
                return process()
            return self.processor.resummarize(path)
        return run

    def resume_pending(self) -> None:
        """Continue calls that were still processing when CallScribe last closed."""
        for note_id, entry in self.pending.all().items():
            try:
                app_name, created_at = str(entry["app_name"]), datetime.fromisoformat(entry["created_at"])
                if "you" in entry:
                    recording = RecordingFiles(Path(entry["you"]), Path(entry["them"]), Path(entry["mixed"]),
                                               bool(entry.get("mic_only")), entry.get("warning"), created_at)
                    available = recording.you.is_file()
                else:
                    recording, path = None, Path(entry["path"])
                    available = path.is_file()
            except (KeyError, TypeError, ValueError):
                available = False
            if not available:
                self.pending.remove(note_id)
            elif recording:
                self.submit_recording(recording, app_name, note_id=note_id, resume=True)
            else:
                self.submit_file(path, app_name=app_name, note_id=note_id, created_at=created_at, resume=True)

    def submit_recording(self, recording: RecordingFiles, app_name: str, *, note_id: str | None = None,
                         resume: bool = False) -> UploadJob:
        with self.mutation_lock:
            self.require_not_installing()
            created_at = recording.created_at or datetime.now()
            job = UploadJob(note_id or uuid.uuid4().hex, recording.mixed, app_name=app_name, created_at=created_at.isoformat())
            self.jobs.add(job)
            self.pending.add(job.id, {"you": str(recording.you), "them": str(recording.them), "mixed": str(recording.mixed),
                                      "mic_only": recording.mic_only, "warning": recording.warning,
                                      "app_name": app_name, "created_at": job.created_at})
            self.updates.refresh_menu()
        process = lambda: self.processor.process_channels(recording, app_name=app_name, note_id=job.id)
        if resume:
            process = self._resuming(job.id, process)
        threading.Thread(target=self._execute, args=(job, process), name="callscribe-process-recording", daemon=True).start()
        return job

    def resummarize(self, note_id: str) -> UploadJob:
        with self.mutation_lock:
            self.require_not_installing()
            previous = self.jobs.get(note_id)
            if previous and previous.status == "processing":
                raise RuntimeError("This call is still processing.")
            path = self.notes.find(note_id)
            call = self.notes.read(path)
            job = UploadJob(note_id, path, app_name=call["app_name"], stage="summarizing", created_at=call["created_at"])
            self.jobs.add(job)
            self.updates.refresh_menu()
            threading.Thread(target=self._execute, args=(job, lambda: self.processor.resummarize(path)),
                             name="callscribe-resummarize", daemon=True).start()
            return job

    @staticmethod
    def job_call(job: UploadJob) -> dict[str, Any]:
        return {"id": job.id, "title": f"{job.app_name} call", "app_name": job.app_name,
                "created_at": job.created_at, "date": job.created_at[:10], "time": job.created_at[11:16],
                "duration": 0, "status": job.status, "stage": job.stage,
                "summary_preview": job.error or ("Summarizing transcript…" if job.stage == "summarizing" else "Transcribing audio…"),
                "error": job.error, "summary": "", "sections": [], "transcript": "", "segments": [], "audio_url": None}

    def calls(self, query: str = "") -> list[dict[str, Any]]:
        calls = {call["id"]: call for call in self.notes.list(query)}
        for job in self.jobs.all():
            if job.status == "ready":
                continue
            if job.id in calls:
                calls[job.id].update(status=job.status, stage=job.stage, error=job.error)
            else:
                call = self.job_call(job)
                if all(term in (call["title"] + " " + call["summary_preview"]).casefold() for term in query.casefold().split()):
                    calls[job.id] = call
        return sorted(calls.values(), key=lambda call: (call["created_at"], call["id"]), reverse=True)

    def call(self, note_id: str) -> dict[str, Any]:
        job = self.jobs.get(note_id)
        try:
            call = self.notes.get(note_id)
        except FileNotFoundError:
            if job and job.status != "ready":
                return self.job_call(job)
            raise
        if job and job.status != "ready":
            call.update(status=job.status, stage=job.stage, error=job.error)
        return call

    def status(self) -> dict[str, Any]:
        state = self.controller.recording_status() if self.controller else {
            "recording": False, "elapsed": 0, "app_name": self.config.app_name,
            "levels": {"you": 0, "them": 0}, "auto_detect": self.config.auto_detect,
        }
        jobs = [job for job in self.jobs.all() if job.status == "processing"]
        active = next((job for job in jobs if job.id == self._active_job), jobs[0] if jobs else None)
        if state["recording"]:
            text = f"Recording {state['app_name']} call"
        elif active:
            text = "Summarizing" if active.stage == "summarizing" else "Transcribing"
        else:
            text = "Idle"
        download = getattr(getattr(self.processor, "transcriber", None), "download", None)
        return {**state, "text": text, "processing_count": len(jobs), "whisper_model": self.config.model,
                "downloads": {"whisper": download.snapshot() if download else None,
                              "ollama": self.ollama_pull.progress.snapshot()},
                "updates": self.updates.snapshot(),
                "error": getattr(self.controller, "last_error", None)}

    def save_settings(self, values: dict[str, Any]) -> dict[str, Any]:
        with self.mutation_lock:
            self.require_not_installing()
            if self.setup_wizard.busy or self.status()["recording"] or any(job.status == "processing" for job in self.jobs.all()):
                raise RuntimeError("Stop recording and wait for processing before changing settings.")
            updated = self.config.with_settings(values)
            updated.ensure_dirs()
            updated.save()
            old = replace(self.config)
            for field in fields(Config):
                setattr(self.config, field.name, getattr(updated, field.name))
            if self.controller:
                self.controller.settings_changed(old)
            else:
                from .summarizer import SummaryGenerator
                from .transcription import transcriber_for_config

                self.processor.config = self.config
                if isinstance(self.processor, CallProcessor):
                    if (old.model, old.language, old.transcription_provider, old.openai_base_url, old.openai_transcription_model) != (
                            self.config.model, self.config.language, self.config.transcription_provider, self.config.openai_base_url, self.config.openai_transcription_model):
                        self.processor.transcriber = transcriber_for_config(self.config)
                    self.processor.summarizer = SummaryGenerator(self.config)
            settings = self.config.settings()
            return {"settings": settings, "restart_required": self.config.server_port not in {0, self.phone_port},
                    "active_port": self.phone_port}

    def cloud_test(self, values: dict[str, Any]) -> dict[str, Any]:
        from .cloud import OpenAICompatibleClient
        from .credentials import save_key, validate_base_url

        base_url = validate_base_url(str(values.get("base_url") or self.config.openai_base_url))
        model = str(values.get("model") or self.config.openai_model)
        supplied_key = values.get("api_key")
        if supplied_key is not None and (not isinstance(supplied_key, str) or not supplied_key.strip()):
            supplied_key = None
        client = OpenAICompatibleClient(base_url, model, api_key=supplied_key)
        result = client.test_connection(transcription_model=str(values.get("transcription_model") or self.config.openai_transcription_model))
        if supplied_key:
            save_key(base_url, supplied_key)
        self._tested_cloud = (base_url, model)
        return {"ok": True, "models": result.get("models", []), "saved": bool(supplied_key),
                "transcription_supported": result.get("transcription_supported", False)}

    def cloud_remove_key(self, values: dict[str, Any]) -> dict[str, Any]:
        from .credentials import remove_key, validate_base_url

        base_url = validate_base_url(str(values.get("base_url") or self.config.openai_base_url))
        remove_key(base_url)
        with self.mutation_lock:
            if self._tested_cloud and self._tested_cloud[0] == base_url:
                self._tested_cloud = None
            if self.config.summary_provider == "openai_compatible" and self.config.openai_base_url == base_url:
                self.setup_wizard.verify("ollama", False)
        return {"removed": True}

    def setup_action(self, values: dict[str, Any]) -> dict[str, Any]:
        with self.mutation_lock:
            self.require_not_installing()
            if self.status()["recording"] or any(job.status == "processing" for job in self.jobs.all()):
                raise RuntimeError("Stop recording and wait for processing before running setup.")
            action = values.get("action")
            if action == "task":
                if "mic_device" in values:
                    self.save_settings({"mic_device": values["mic_device"]})
                return self.setup_wizard.start(values.get("kind"), self)
            if action == "models":
                self.save_settings({key: values[key] for key in ("model", "ollama_model") if key in values})
                return self.setup_wizard.snapshot()
            if action == "summary":
                self.save_settings({key: values[key] for key in ("summary_provider", "openai_base_url", "openai_model", "ollama_model") if key in values})
                if self.config.summary_provider == "none":
                    self.setup_wizard.verify("ollama")
                elif self.config.summary_provider == "openai_compatible" and self._tested_cloud == (self.config.openai_base_url, self.config.openai_model):
                    self.setup_wizard.verify("ollama")
                elif self.config.summary_provider == "ollama":
                    check = diagnostics.ollama_status(self.config)
                    if check.get("status") == "running" and check.get("model_available"):
                        self.setup_wizard.verify("ollama")
                return self.setup_wizard.snapshot()
            if action == "speech":
                self.save_settings({"language": values.get("speech_language", "")})
                return self.setup_wizard.snapshot()
            if action == "skip" and self.config.setup_step == "ollama":
                self.save_settings({"summary_provider": "none"})
            return self.setup_wizard.navigate(action, values.get("language"))

    def save_rules(self, value: dict[str, Any]) -> dict[str, Any]:
        rules = RecordingRules.from_dict(value)
        with self.mutation_lock:
            if self.status()["recording"]:
                raise RuntimeError("Stop recording before changing recording rules.")
            updated = replace(self.config, rules=rules)
            updated.save()
            self.config.rules = rules
            if self.controller:
                self.controller.rules_changed()
            return rules.as_dict()


class CallScribeRequestHandler(BaseHTTPRequestHandler):
    server: CallScribeHTTPServer
    protocol_version = "HTTP/1.1"
    server_version = "CallScribe"
    sys_version = ""

    @property
    def app(self) -> CallScribeHTTPServer:
        return self.server.service

    def setup(self) -> None:
        self.request.settimeout(20)
        super().setup()

    def handle_one_request(self) -> None:
        self._upload_checked = False
        super().handle_one_request()

    def log_message(self, format: str, *args: object) -> None:
        return

    def _send(self, status: int, body: bytes, content_type: str = "application/json") -> None:
        self.send_response(status)
        self.send_header("Content-Type", content_type)
        self.send_header("Content-Length", str(len(body)))
        self.send_header("Cache-Control", "no-store")
        self.send_header("X-Content-Type-Options", "nosniff")
        self.send_header("Referrer-Policy", "no-referrer")
        self.send_header("Content-Security-Policy", "default-src 'self'; script-src 'self'; style-src 'self'; img-src 'self' data: blob:; media-src 'self' blob:; connect-src 'self'; object-src 'none'; frame-ancestors 'none'")
        if status >= 400:
            self.close_connection = True
            self.send_header("Connection", "close")
        if status == 429:
            self.send_header("Retry-After", "60")
        self.end_headers()
        try:
            self.wfile.write(body)
        except (BrokenPipeError, ConnectionResetError):
            pass

    def _json(self, status: int, value: object) -> None:
        self._send(status, json.dumps(value, ensure_ascii=False).encode("utf-8"))

    def _authorized(self) -> bool:
        expected = self.app.config.upload_token
        supplied = self.headers.get("X-CallScribe-Token", "")
        return bool(expected and supplied and hmac.compare_digest(supplied.encode(), expected.encode()))

    def _require_token(self) -> bool:
        if self._authorized():
            return True
        self._json(401, {"error": "invalid token"})
        return False

    def _local(self) -> bool:
        try:
            host = urlparse("http://" + self.headers.get("Host", "")).hostname
            origin = self.headers.get("Origin")
            allowed = {"127.0.0.1", "localhost", "::1"}
            local = not self.server.lan and ipaddress.ip_address(self.client_address[0]).is_loopback and host in allowed
            if origin:
                parsed = urlparse(origin)
                local = local and parsed.scheme == "http" and parsed.hostname in allowed and parsed.port == self.server.server_port
        except ValueError:
            local = False
        if not local:
            self._json(HTTPStatus.FORBIDDEN, {"error": "Desktop controls are available only on this computer."})
        return local

    def _ui(self) -> bool:
        if not self._local():
            return False
        supplied = self.headers.get("X-CallScribe-UI", "")
        if not hmac.compare_digest(supplied.encode(), self.app.ui_secret.encode()):
            self._json(401, {"error": "Open CallScribe from its desktop window to access these controls."})
            return False
        return True

    def _content_length(self) -> int:
        lengths = self.headers.get_all("Content-Length", [])
        if self.headers.get("Transfer-Encoding") or len(lengths) != 1:
            raise ValueError("One Content-Length header is required; chunked requests are not supported.")
        length = int(lengths[0])
        if length <= 0:
            raise ValueError("A non-empty request body is required.")
        return length

    def _body_json(self) -> dict[str, Any]:
        if self.headers.get_content_type() != "application/json":
            raise ValueError("application/json is required.")
        length = self._content_length()
        if not 0 < length <= 64 * 1024:
            raise ValueError("Invalid settings request size.")
        value = json.loads(self.rfile.read(length))
        if not isinstance(value, dict):
            raise ValueError("A JSON object is required.")
        return value

    def _error(self, exc: Exception) -> None:
        if isinstance(exc, SettingsValidationError):
            self._json(HTTPStatus.BAD_REQUEST, {"error": str(exc), "errors": exc.errors})
        elif isinstance(exc, UploadTooLarge):
            self._json(HTTPStatus.REQUEST_ENTITY_TOO_LARGE, {"error": str(exc)})
        elif isinstance(exc, FileNotFoundError):
            self._json(HTTPStatus.NOT_FOUND, {"error": "Unknown call or missing audio."})
        elif isinstance(exc, (ValueError, UnicodeError)):
            self._json(HTTPStatus.BAD_REQUEST, {"error": str(exc)})
        elif isinstance(exc, RuntimeError):
            self._json(HTTPStatus.CONFLICT, {"error": str(exc)})
        else:
            self._json(HTTPStatus.INTERNAL_SERVER_ERROR, {"error": friendly_error(exc)})

    def do_GET(self) -> None:  # noqa: N802
        parsed = urlparse(self.path)
        path = parsed.path.rstrip("/") or "/"
        if path == "/health":
            self._json(HTTPStatus.OK, {"status": "ok"})
            return
        if path.startswith("/notes/"):
            if self._require_token():
                self._legacy_note(unquote(path[len("/notes/"):]))
            return
        if path.startswith("/sync/"):
            if self._require_token():
                if path == "/sync/rules":
                    self._json(200, {"rules": self.app.config.rules.as_dict()})
                else:
                    self._json(404, {"error": "not found"})
            return
        if path.startswith("/api/"):
            if not self._ui():
                return
            try:
                self._api_get(path, parse_qs(parsed.query))
            except Exception as exc:
                self._error(exc)
            return
        static = {"/": ("index.html", "text/html; charset=utf-8"),
                  "/app.js": ("app.js", "text/javascript; charset=utf-8"),
                  "/styles.css": ("styles.css", "text/css; charset=utf-8"),
                  "/i18n.js": ("i18n.js", "text/javascript; charset=utf-8"),
                  "/setup.js": ("setup.js", "text/javascript; charset=utf-8"),
                  "/logo.png": ("logo.png", "image/png"),
                  "/favicon.ico": ("favicon.ico", "image/x-icon")}
        if path in static:
            if self._local():
                filename, content_type = static[path]
                self._send(200, files("callscribe").joinpath("web", filename).read_bytes(), content_type)
            return
        self._json(404, {"error": "not found"})

    def _legacy_note(self, note_id: str) -> None:
        if not note_id or Path(note_id).name != note_id or note_id in {".", ".."} or "\\" in note_id:
            self._json(404, {"error": "unknown note"})
            return
        job = self.app.jobs.get(note_id)
        if job is None:
            try:
                self._send(200, self.app.notes.find(note_id).read_bytes(), "text/markdown; charset=utf-8")
            except FileNotFoundError:
                self._json(404, {"error": "unknown note"})
        elif job.status == "processing":
            self._json(202, {"id": note_id, "status": "processing"})
        elif job.status == "error":
            self._json(500, {"id": note_id, "error": job.error or "processing failed"})
        else:
            assert job.result is not None
            try:
                self._send(200, job.result.markdown_path.read_bytes(), "text/markdown; charset=utf-8")
            except FileNotFoundError:
                self._json(404, {"error": "unknown note"})

    def _api_get(self, path: str, query: dict[str, list[str]]) -> None:
        if path == "/api/calls":
            self._json(200, {"calls": self.app.calls(query.get("q", query.get("search", [""]))[0])})
        elif path == "/api/settings":
            self._json(200, {"settings": self.app.config.settings(), "active_port": self.app.phone_port,
                             "restart_required": self.app.config.server_port not in {0, self.app.phone_port}})
        elif path == "/api/rules":
            from .app_catalog import APPS
            self._json(200, {"rules": self.app.config.rules.as_dict(),
                             "apps": [{"id": app.id, "label": app.label} for app in APPS]})
        elif path == "/api/status":
            self._json(200, self.app.status())
        elif path == "/api/updates":
            self._json(200, self.app.updates.snapshot())
        elif path == "/api/diagnostics":
            self._json(200, {"ollama": diagnostics.ollama_status(self.app.config),
                             "loopback": diagnostics.loopback_status(self.app.config)})
        elif path == "/api/audio/devices":
            from .audio import list_input_devices
            self._json(200, {"devices": list_input_devices(), "selected": self.app.config.mic_device})
        elif path == "/api/diagnostics/copy":
            self._json(200, {"text": diagnostics.safe_diagnostics(self.app)})
        elif path == "/api/setup":
            self._json(200, self.app.setup_wizard.snapshot())
        elif path in {"/api/pairing", "/api/pairing/qr"}:
            pairing = diagnostics.pairing_info(self.app.config, self.app.phone_port)
            if path.endswith("/qr"):
                self._send(200, diagnostics.pairing_qr(pairing["qr_payload"]), "image/svg+xml")
            else:
                self._json(200, pairing)
        else:
            parts = path.split("/")
            if len(parts) in {4, 5} and parts[1:3] == ["api", "calls"]:
                note_id = unquote(parts[3])
                if len(parts) == 4:
                    self._json(200, self.app.call(note_id))
                elif parts[4] == "audio":
                    note = self.app.notes.find(note_id)
                    audio = self.app.notes.audio_files(note)
                    if not audio:
                        raise FileNotFoundError()
                    self._audio(audio[0])
                else:
                    self._json(404, {"error": "not found"})
            else:
                self._json(404, {"error": "not found"})

    def _audio(self, path: Path) -> None:
        size = path.stat().st_size
        start, end, partial = 0, size - 1, False
        header = self.headers.get("Range")
        if header:
            try:
                unit, value = header.split("=", 1)
                left, right = value.split("-", 1)
                if unit != "bytes" or "," in value:
                    raise ValueError()
                if not left:
                    count = int(right)
                    if count <= 0:
                        raise ValueError()
                    start = max(0, size - count)
                else:
                    start = int(left)
                    end = min(size - 1, int(right)) if right else size - 1
                if not 0 <= start <= end < size:
                    raise ValueError()
                partial = True
            except ValueError:
                self.send_response(416)
                self.send_header("Content-Range", f"bytes */{size}")
                self.send_header("Content-Length", "0")
                self.end_headers()
                return
        types = {".wav": "audio/wav", ".mp3": "audio/mpeg", ".m4a": "audio/mp4", ".ogg": "audio/ogg", ".aac": "audio/aac", ".amr": "audio/amr"}
        with path.open("rb") as audio:
            self.send_response(206 if partial else 200)
            self.send_header("Content-Type", types.get(path.suffix.lower(), "application/octet-stream"))
            self.send_header("Content-Length", str(max(0, end - start + 1)))
            self.send_header("Accept-Ranges", "bytes")
            self.send_header("Cache-Control", "no-store")
            if partial:
                self.send_header("Content-Range", f"bytes {start}-{end}/{size}")
            self.end_headers()
            audio.seek(start)
            remaining = end - start + 1
            try:
                while remaining > 0:
                    chunk = audio.read(min(64 * 1024, remaining))
                    if not chunk:
                        break
                    self.wfile.write(chunk)
                    remaining -= len(chunk)
            except (BrokenPipeError, ConnectionResetError):
                pass

    def do_POST(self) -> None:  # noqa: N802
        path = urlparse(self.path).path.rstrip("/")
        if path == "/upload":
            if not self._require_token():
                return
            try:
                self._upload()
            except Exception as exc:
                self._error(exc)
            return
        self._mutation(path)

    def do_PUT(self) -> None:  # noqa: N802
        self._mutation(urlparse(self.path).path.rstrip("/"))

    def do_PATCH(self) -> None:  # noqa: N802
        self._mutation(urlparse(self.path).path.rstrip("/"))

    def do_DELETE(self) -> None:  # noqa: N802
        self._mutation(urlparse(self.path).path.rstrip("/"))

    def _mutation(self, path: str) -> None:
        if path.startswith("/sync/"):
            if not self._require_token():
                return
            try:
                if path == "/sync/rules" and self.command == "PUT":
                    value = self._body_json()
                    self._json(200, {"rules": self.app.save_rules(value.get("rules", value))})
                else:
                    self._json(404, {"error": "not found"})
            except Exception as exc:
                self._error(exc)
            return
        if not path.startswith("/api/"):
            self._json(404, {"error": "not found"})
            return
        if not self._ui():
            return
        try:
            if path == "/api/import" and self.command == "POST":
                self._upload(desktop=True)
            elif path == "/api/setup" and self.command == "POST":
                self._json(200, self.app.setup_action(self._body_json()))
            elif path in {"/api/updates/check", "/api/updates/install"} and self.command == "POST":
                self._body_json()
                action = self.app.updates.check_now if path.endswith("/check") else self.app.updates.update_now
                self._json(202, action())
            elif path == "/api/settings" and self.command in {"PUT", "PATCH", "POST"}:
                self._json(200, self.app.save_settings(self._body_json()))
            elif path == "/api/settings/token/regenerate" and self.command == "POST":
                self._json(200, self.app.save_settings({"upload_token": secrets.token_urlsafe(32)}))
            elif path == "/api/cloud/test" and self.command == "POST":
                self._json(200, self.app.cloud_test(self._body_json()))
            elif path == "/api/cloud/key" and self.command in {"DELETE", "POST"}:
                if self.command == "DELETE":
                    self._json(200, self.app.cloud_remove_key(self._body_json()))
                else:
                    self._json(200, self.app.cloud_test(self._body_json()))
            elif path == "/api/models/ollama/pull" and self.command == "POST":
                self._body_json()
                self._json(202, self.app.ollama_pull.start(self.app.config.ollama_url, self.app.config.ollama_model))
            elif path == "/api/rules" and self.command in {"PUT", "PATCH"}:
                value = self._body_json()
                if self.command == "PATCH":
                    value = {**self.app.config.rules.as_dict(), **value}
                self._json(200, {"rules": self.app.save_rules(value.get("rules", value))})
            elif path == "/api/permissions/screen-recording" and self.command == "POST":
                from .callers import screen_recording_permission
                self._json(200, {"granted": screen_recording_permission(request=True)})
            elif path == "/api/consent" and self.command == "POST":
                if self.app.controller is None:
                    raise RuntimeError("Open the desktop app to answer call prompts.")
                values = self._body_json()
                self.app.controller.resolve_consent(values.get("id"), values.get("decision"))
                self._json(200, self.app.status())
            elif path in {"/api/recording/start", "/api/recording/stop"} and self.command == "POST":
                if self.app.controller is None:
                    raise RuntimeError("Start callscribe app to use recording controls.")
                with self.app.mutation_lock:
                    if path.endswith("/start"):
                        self.app.require_not_installing()
                        if self.app.setup_wizard.busy:
                            raise RuntimeError("Wait for the setup test or download to finish.")
                        values = self._body_json()
                        app_name = values.get("app_name", self.app.config.app_name)
                        if not isinstance(app_name, str) or not app_name.strip() or len(app_name) > 100:
                            raise ValueError("Enter a call app name.")
                        self.app.controller.start_recording(app_name.strip())
                    else:
                        self.app.controller.stop_recording()
                self._json(200, self.app.status())
            else:
                self._call_mutation(path)
        except Exception as exc:
            self._error(exc)

    def _call_mutation(self, path: str) -> None:
        parts = path.split("/")
        if len(parts) not in {4, 5} or parts[1:3] != ["api", "calls"]:
            self._json(404, {"error": "not found"})
            return
        note_id = unquote(parts[3])
        action = parts[4] if len(parts) == 5 else ""
        if action in {"resummarize", "resummarise"} and self.command == "POST":
            self.app.resummarize(note_id)
            self._json(202, self.app.call(note_id))
        elif not action and self.command == "DELETE":
            if self._body_json().get("confirmed") is not True:
                raise ValueError("Confirm moving this call to Trash first.")
            with self.app.mutation_lock:
                job = self.app.jobs.get(note_id)
                if job and job.status == "processing":
                    raise RuntimeError("Wait for this call to finish processing before deleting it.")
                self.app.notes.trash(note_id)
                self.app.jobs.remove(note_id)
            self._json(200, {"id": note_id, "status": "trashed"})
        elif action == "actions" and self.command in {"PATCH", "POST"}:
            values = self._body_json()
            with self.app.mutation_lock:
                job = self.app.jobs.get(note_id)
                if job and job.status == "processing":
                    raise RuntimeError("Wait for the summary to finish before editing action items.")
                self._json(200, self.app.notes.set_action(note_id, values.get("index"), values.get("checked")))
        elif action == "reveal" and self.command == "POST":
            from .tray import reveal_file

            reveal_file(self.app.notes.find(note_id))
            self._json(200, {"status": "opened"})
        else:
            self._json(404, {"error": "not found"})

    def _upload(self, desktop: bool = False) -> None:
        if not getattr(self, "_upload_checked", False) and not self._upload_preflight():
            return
        destination, filename = receive_audio(self.rfile, self._content_length(), self.headers.get("Content-Type", ""),
            self.app.config.working_dir / "uploads", self.app.config.upload_max_mb * 1024 * 1024)
        with self.app.mutation_lock:
            note_id = uuid.uuid4().hex
            self.app.submit_file(destination, app_name=Path(filename).stem if desktop else "Phone", note_id=note_id,
                                 created_at=self._call_time())
        self._json(200, {"id": note_id})

    def _call_time(self) -> datetime | None:
        """When the phone recorded the call (Unix ms); older apps do not send it."""
        try:
            value = int(self.headers.get("X-CallScribe-Created-At", "")) / 1000
            return datetime.fromtimestamp(value) if 0 < value <= time.time() + 86400 else None
        except (ValueError, OverflowError, OSError):
            return None

    def _upload_preflight(self) -> bool:
        try:
            length = self._content_length()
            if length > self.app.config.upload_max_mb * 1024 * 1024 + 64 * 1024:
                raise UploadTooLarge(f"Upload limit is {self.app.config.upload_max_mb} MB.")
            if not self.app.upload_limiter.allow(self.client_address[0], self.app.config.upload_rate_per_minute):
                self._json(429, {"error": "Too many uploads. Try again in a minute."})
                return False
            self._upload_checked = True
            return True
        except Exception as exc:
            self._error(exc)
            return False

    def handle_expect_100(self) -> bool:
        path = urlparse(self.path).path.rstrip("/")
        if path == "/upload":
            if not self._require_token() or not self._upload_preflight():
                return False
        elif path.startswith("/api/"):
            if not self._ui():
                return False
            if path == "/api/import" and not self._upload_preflight():
                return False
        elif path.startswith("/sync/") and not self._require_token():
            return False
        return super().handle_expect_100()


def make_server(config: Config | None = None, processor: CallProcessor | None = None,
                controller: Any = None) -> CallScribeHTTPServer:
    config = config or Config.load()
    config.ensure_dirs()
    # The config location stays stable when the notes folder changes, so the
    # paired certificate must stay there too.
    identity = ensure_identity(config.config_path.parent)
    ui = CallScribeHTTPServer(("127.0.0.1", config.ui_port), config, processor, controller)
    try:
        ui.lan_server = CallScribeHTTPServer((config.server_host, config.server_port), config, ui.processor, controller,
                                            lan=True, service=ui, tls_context=identity.context())
    except Exception:
        ui.server_close()
        raise
    return ui


def serve(config: Config | None = None, processor: CallProcessor | None = None) -> None:
    server = make_server(config, processor)
    server.resume_pending()
    server.start_lan()
    try:
        server.serve_forever()
    finally:
        if server.lan_thread and server.lan_thread.is_alive():
            server.lan_server.shutdown()
        server.server_close()


__all__ = ["CallScribeHTTPServer", "CallScribeRequestHandler", "JobStore", "make_server", "serve"]
