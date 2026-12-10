"""Phone upload API and the loopback-only desktop UI, on one HTTP server."""

from __future__ import annotations

from dataclasses import dataclass, fields, replace
from datetime import datetime
from email.parser import BytesParser
from email.policy import default
from http import HTTPStatus
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from importlib.resources import files
import ipaddress
import json
from pathlib import Path
import threading
from typing import Any, Callable
from urllib.parse import parse_qs, unquote, urlparse
import uuid

from .audio import AUDIO_EXTENSIONS, RecordingFiles
from .config import Config, SettingsValidationError
from . import diagnostics
from .notes import NotesRepository
from .processing import CallProcessor, ProcessResult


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
    allow_reuse_address = True

    def __init__(self, server_address: tuple[str, int], config: Config,
                 processor: CallProcessor | None = None, controller: Any = None) -> None:
        self.config = config
        self.config.ensure_dirs()
        self.processor = processor or CallProcessor(config)
        self.controller = controller
        self.notes = NotesRepository(config)
        self.jobs = JobStore()
        self._processing_lock = threading.Lock()
        self.mutation_lock = threading.RLock()
        self._active_job: str | None = None
        if isinstance(self.processor, CallProcessor):
            self.processor.on_stage = self._stage_changed
        super().__init__(server_address, CallScribeRequestHandler)

    def _stage_changed(self, stage: str, _app_name: str) -> None:
        if self._active_job:
            self.jobs.update(self._active_job, stage=stage)

    def _execute(self, job: UploadJob, process: Callable[[], ProcessResult]) -> ProcessResult | None:
        # Whisper and its model cache are shared by uploads, the watcher and
        # recordings. Only one background task uses them at a time.
        with self._processing_lock:
            self._active_job = job.id
            try:
                result = process()
                self.jobs.update(job.id, status="ready", result=result)
                return result
            except Exception as exc:
                self.jobs.update(job.id, status="error", error=str(exc))
                return None
            finally:
                self._active_job = None

    def submit_file(self, path: Path, *, app_name: str = "Phone", note_id: str | None = None,
                    background: bool = True) -> UploadJob:
        with self.mutation_lock:
            job = UploadJob(note_id or uuid.uuid4().hex, path, app_name=app_name)
            self.jobs.add(job)
        process = lambda: self.processor.process_file(path, app_name=app_name, note_id=job.id, notify_when_ready=False)
        if background:
            threading.Thread(target=self._execute, args=(job, process), name=f"callscribe-process-{job.id}", daemon=True).start()
        else:
            self._execute(job, process)
        return self.jobs.get(job.id) or job

    def process_file(self, source: Path) -> ProcessResult:
        """The watcher uses the same tracked processing queue as the window."""
        job = self.submit_file(source, app_name=source.stem, background=False)
        if job.result is None:
            raise RuntimeError(job.error or "Processing failed.")
        return job.result

    def submit_recording(self, recording: RecordingFiles, app_name: str) -> UploadJob:
        with self.mutation_lock:
            job = UploadJob(uuid.uuid4().hex, recording.mixed, app_name=app_name)
            self.jobs.add(job)
        process = lambda: self.processor.process_channels(recording, app_name=app_name, note_id=job.id)
        threading.Thread(target=self._execute, args=(job, process), name="callscribe-process-recording", daemon=True).start()
        return job

    def resummarize(self, note_id: str) -> UploadJob:
        with self.mutation_lock:
            previous = self.jobs.get(note_id)
            if previous and previous.status == "processing":
                raise RuntimeError("This call is still processing.")
            path = self.notes.find(note_id)
            call = self.notes.read(path)
            job = UploadJob(note_id, path, app_name=call["app_name"], stage="summarizing", created_at=call["created_at"])
            self.jobs.add(job)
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
        return {**state, "text": text, "processing_count": len(jobs), "whisper_model": self.config.model,
                "error": getattr(self.controller, "last_error", None)}

    def save_settings(self, values: dict[str, Any]) -> dict[str, Any]:
        with self.mutation_lock:
            if self.status()["recording"] or any(job.status == "processing" for job in self.jobs.all()):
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
                from .transcription import WhisperTranscriber

                self.processor.config = self.config
                if isinstance(self.processor, CallProcessor):
                    if old.model != self.config.model:
                        self.processor.transcriber = WhisperTranscriber(self.config.model, self.config.fallback_model, self.config.language)
                    self.processor.summarizer = SummaryGenerator(self.config)
            return {"settings": self.config.settings(), "restart_required": self.config.server_port != self.server_port,
                    "active_port": self.server_port}


class CallScribeRequestHandler(BaseHTTPRequestHandler):
    server: CallScribeHTTPServer
    protocol_version = "HTTP/1.1"

    def log_message(self, format: str, *args: object) -> None:
        return

    def _send(self, status: int, body: bytes, content_type: str = "application/json") -> None:
        self.send_response(status)
        self.send_header("Content-Type", content_type)
        self.send_header("Content-Length", str(len(body)))
        self.send_header("Cache-Control", "no-store")
        self.send_header("X-Content-Type-Options", "nosniff")
        self.send_header("Referrer-Policy", "no-referrer")
        self.send_header("Content-Security-Policy", "default-src 'self'; script-src 'self'; style-src 'self'; img-src 'self' data:; media-src 'self'; connect-src 'self'; object-src 'none'; frame-ancestors 'none'")
        self.end_headers()
        try:
            self.wfile.write(body)
        except (BrokenPipeError, ConnectionResetError):
            pass

    def _json(self, status: int, value: object) -> None:
        self._send(status, json.dumps(value, ensure_ascii=False).encode("utf-8"))

    def _authorized(self) -> bool:
        expected = self.server.config.upload_token
        return not expected or self.headers.get("X-CallScribe-Token") == expected

    def _local(self) -> bool:
        host = urlparse("http://" + self.headers.get("Host", "")).hostname
        origin = self.headers.get("Origin")
        allowed = {"127.0.0.1", "localhost", "::1"}
        try:
            local = ipaddress.ip_address(self.client_address[0]).is_loopback and host in allowed
            if origin:
                parsed = urlparse(origin)
                local = local and parsed.scheme == "http" and parsed.hostname in allowed and parsed.port == self.server.server_port
        except ValueError:
            local = False
        if not local:
            self._json(HTTPStatus.FORBIDDEN, {"error": "Desktop controls are available only on this computer."})
        return local

    def _body_json(self) -> dict[str, Any]:
        if self.headers.get_content_type() != "application/json":
            raise ValueError("application/json is required.")
        length = int(self.headers.get("Content-Length", "0"))
        if not 0 < length <= 64 * 1024:
            raise ValueError("Invalid settings request size.")
        value = json.loads(self.rfile.read(length))
        if not isinstance(value, dict):
            raise ValueError("A JSON object is required.")
        return value

    def _error(self, exc: Exception) -> None:
        if isinstance(exc, SettingsValidationError):
            self._json(HTTPStatus.BAD_REQUEST, {"error": str(exc), "errors": exc.errors})
        elif isinstance(exc, FileNotFoundError):
            self._json(HTTPStatus.NOT_FOUND, {"error": "Unknown call or missing audio."})
        elif isinstance(exc, (ValueError, UnicodeError)):
            self._json(HTTPStatus.BAD_REQUEST, {"error": str(exc)})
        elif isinstance(exc, RuntimeError):
            self._json(HTTPStatus.CONFLICT, {"error": str(exc)})
        else:
            self._json(HTTPStatus.INTERNAL_SERVER_ERROR, {"error": str(exc) or "The operation could not be completed."})

    def do_GET(self) -> None:  # noqa: N802
        parsed = urlparse(self.path)
        path = parsed.path.rstrip("/") or "/"
        if path == "/health":
            self._json(HTTPStatus.OK, {"status": "ok"})
            return
        if path.startswith("/notes/"):
            self._legacy_note(unquote(path[len("/notes/"):]))
            return
        if path.startswith("/api/"):
            if not self._local():
                return
            try:
                self._api_get(path, parse_qs(parsed.query))
            except Exception as exc:
                self._error(exc)
            return
        static = {"/": ("index.html", "text/html; charset=utf-8"),
                  "/app.js": ("app.js", "text/javascript; charset=utf-8"),
                  "/styles.css": ("styles.css", "text/css; charset=utf-8")}
        if path in static:
            if self._local():
                filename, content_type = static[path]
                self._send(200, files("callscribe").joinpath("web", filename).read_bytes(), content_type)
            return
        self._json(404, {"error": "not found"})

    def _legacy_note(self, note_id: str) -> None:
        job = self.server.jobs.get(note_id)
        if job is None:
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
            self._json(200, {"calls": self.server.calls(query.get("q", query.get("search", [""]))[0])})
        elif path == "/api/settings":
            self._json(200, {"settings": self.server.config.settings(), "active_port": self.server.server_port,
                             "restart_required": self.server.config.server_port != self.server.server_port})
        elif path == "/api/status":
            self._json(200, self.server.status())
        elif path == "/api/diagnostics":
            self._json(200, {"ollama": diagnostics.ollama_status(self.server.config),
                             "loopback": diagnostics.loopback_status(self.server.config)})
        elif path in {"/api/pairing", "/api/pairing/qr"}:
            pairing = diagnostics.pairing_info(self.server.config, self.server.server_port)
            if path.endswith("/qr"):
                self._send(200, diagnostics.pairing_qr(pairing["qr_payload"]), "image/svg+xml")
            else:
                self._json(200, pairing)
        else:
            parts = path.split("/")
            if len(parts) in {4, 5} and parts[1:3] == ["api", "calls"]:
                note_id = unquote(parts[3])
                if len(parts) == 4:
                    self._json(200, self.server.call(note_id))
                elif parts[4] == "audio":
                    note = self.server.notes.find(note_id)
                    audio = self.server.notes.audio_files(note)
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
            if not self._authorized():
                self._json(401, {"error": "invalid token"})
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
        if not path.startswith("/api/"):
            self._json(404, {"error": "not found"})
            return
        if not self._local():
            return
        try:
            if path == "/api/import" and self.command == "POST":
                self._upload(desktop=True)
            elif path == "/api/settings" and self.command in {"PUT", "PATCH", "POST"}:
                self._json(200, self.server.save_settings(self._body_json()))
            elif path in {"/api/recording/start", "/api/recording/stop"} and self.command == "POST":
                if self.server.controller is None:
                    raise RuntimeError("Start callscribe app to use recording controls.")
                with self.server.mutation_lock:
                    if path.endswith("/start"):
                        values = self._body_json()
                        app_name = values.get("app_name", self.server.config.app_name)
                        if not isinstance(app_name, str) or not app_name.strip() or len(app_name) > 100:
                            raise ValueError("Enter a call app name.")
                        self.server.controller.start_recording(app_name.strip())
                    else:
                        self.server.controller.stop_recording()
                self._json(200, self.server.status())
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
            self.server.resummarize(note_id)
            self._json(202, self.server.call(note_id))
        elif not action and self.command == "DELETE":
            if self._body_json().get("confirmed") is not True:
                raise ValueError("Confirm moving this call to Trash first.")
            with self.server.mutation_lock:
                job = self.server.jobs.get(note_id)
                if job and job.status == "processing":
                    raise RuntimeError("Wait for this call to finish processing before deleting it.")
                self.server.notes.trash(note_id)
                self.server.jobs.remove(note_id)
            self._json(200, {"id": note_id, "status": "trashed"})
        elif action == "actions" and self.command in {"PATCH", "POST"}:
            values = self._body_json()
            with self.server.mutation_lock:
                job = self.server.jobs.get(note_id)
                if job and job.status == "processing":
                    raise RuntimeError("Wait for the summary to finish before editing action items.")
                self._json(200, self.server.notes.set_action(note_id, values.get("index"), values.get("checked")))
        elif action == "reveal" and self.command == "POST":
            from .tray import reveal_file

            reveal_file(self.server.notes.find(note_id))
            self._json(200, {"status": "opened"})
        else:
            self._json(404, {"error": "not found"})

    def _upload(self, desktop: bool = False) -> None:
        content_type = self.headers.get("Content-Type", "")
        if not content_type.lower().startswith("multipart/form-data"):
            raise ValueError("multipart/form-data is required")
        length = int(self.headers.get("Content-Length", "0"))
        if length <= 0 or length > 512 * 1024 * 1024:
            raise ValueError("invalid upload size")
        body = self.rfile.read(length)
        if len(body) != length:
            raise ValueError("The audio upload was interrupted.")
        message = BytesParser(policy=default).parsebytes(
            f"Content-Type: {content_type}\r\nMIME-Version: 1.0\r\n\r\n".encode() + body
        )
        parts = message.get_payload()
        if not isinstance(parts, list):
            raise ValueError("file field is required")
        upload = next((part for part in parts if part.get_param("name", header="content-disposition") == "file" and part.get_filename()), None)
        if upload is None:
            raise ValueError("file field is required")
        filename = Path(str(upload.get_filename()).replace("\\", "/")).name
        suffix = Path(filename).suffix.lower()
        if suffix not in AUDIO_EXTENSIONS:
            raise ValueError("unsupported audio type")
        content = upload.get_payload(decode=True) or b""
        if not content:
            raise ValueError("The audio file is empty.")
        with self.server.mutation_lock:
            note_id = uuid.uuid4().hex
            upload_dir = self.server.config.working_dir / "uploads"
            upload_dir.mkdir(parents=True, exist_ok=True)
            destination = upload_dir / f"{note_id}{suffix}"
            destination.write_bytes(content)
            self.server.submit_file(destination, app_name=Path(filename).stem if desktop else "Phone", note_id=note_id)
        self._json(200, {"id": note_id})


def make_server(config: Config | None = None, processor: CallProcessor | None = None,
                controller: Any = None) -> CallScribeHTTPServer:
    config = config or Config.load()
    return CallScribeHTTPServer((config.server_host, config.server_port), config, processor, controller)


def serve(config: Config | None = None, processor: CallProcessor | None = None) -> None:
    server = make_server(config, processor)
    try:
        server.serve_forever()
    finally:
        server.server_close()


__all__ = ["CallScribeHTTPServer", "CallScribeRequestHandler", "JobStore", "make_server", "serve"]
