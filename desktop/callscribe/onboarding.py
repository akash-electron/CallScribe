"""Persisted setup navigation and single-flight, opt-in setup tasks."""

from __future__ import annotations

from dataclasses import replace
from pathlib import Path
import platform
import tempfile
import threading
import time
from typing import Any

from .config import Config
from .audio import mac_capture_modes
from .errors import friendly_error
from .platform_defaults import memory_gb, recommended_model

STEPS = ("language", "microphone", "system", "whisper", "ollama", "test")


class SetupWizard:
    def __init__(self, config: Config) -> None:
        self.config = config
        self._lock = threading.RLock()
        self.cancel = threading.Event()
        self.thread: threading.Thread | None = None
        self.task: dict[str, Any] = {"kind": "", "status": "idle", "message": "", "transcript": ""}

    @property
    def busy(self) -> bool:
        return bool(self.thread and self.thread.is_alive())

    def snapshot(self) -> dict[str, Any]:
        with self._lock:
            step = self.config.setup_step if self.config.setup_step in STEPS else STEPS[0]
            task = self.task.copy()
            if task.get("status") == "recording":
                task["remaining"] = max(0, 10 - (time.monotonic() - task.get("started", time.monotonic())))
            return {"step": step, "index": STEPS.index(step), "steps": STEPS, "complete": self.config.setup_complete,
                     "language": self.config.ui_language, "skipped": list(self.config.setup_skipped),
                    "verified": list(self.config.setup_verified),
                    "system": platform.system(), "ram_gb": round(memory_gb(), 1), "recommended_model": recommended_model(),
                     "model": self.config.model, "ollama_model": self.config.ollama_model,
                    "speech_language": self.config.language or "", "summary_provider": self.config.summary_provider,
                    "openai_base_url": self.config.openai_base_url, "openai_model": self.config.openai_model,
                    "native_system_audio": bool(mac_capture_modes()) if platform.system() == "Darwin" else False,
                    "task": task, "busy": self.busy}

    def navigate(self, action: str, language: str | None = None) -> dict[str, Any]:
        with self._lock:
            if self.busy:
                raise RuntimeError("Wait for the setup test or download to finish.")
            step = self.config.setup_step if self.config.setup_step in STEPS else STEPS[0]
            index = STEPS.index(step)
            changes: dict[str, Any] = {}
            if language is not None:
                if language not in {"en", "hi"}:
                    raise ValueError("Choose English or Hindi.")
                changes["ui_language"] = language
                # Hindi/Hinglish is also a useful first-run speech default. A
                # later Settings choice can return the transcription language
                # to Auto by clearing it.
                if not self.config.setup_complete and step == "language" and self.config.language is None:
                    changes["language"] = "hi" if language == "hi" else None
            if action == "reopen":
                changes.update(setup_step=STEPS[0], setup_complete=False)
            elif action == "back":
                changes["setup_step"] = STEPS[max(0, index - 1)]
            elif action in {"next", "skip"}:
                if action == "skip":
                    if step == "language":
                        raise ValueError("Choose a language to continue.")
                    changes["setup_skipped"] = list(dict.fromkeys([*self.config.setup_skipped, step]))
                elif step == "test" and not (self.task.get("kind") == "test" and self.task.get("status") == "ready"):
                    raise RuntimeError("Run the 10-second recording test, or choose Set up later.")
                else:
                    changes["setup_skipped"] = [value for value in self.config.setup_skipped if value != step]
                changes.update(setup_step=STEPS[min(len(STEPS) - 1, index + 1)], setup_complete=index == len(STEPS) - 1)
            elif action != "language":
                raise ValueError("Choose a setup action.")
            updated = replace(self.config, **changes)
            updated.save()
            for key in changes:
                setattr(self.config, key, getattr(updated, key))
            return self.snapshot()

    def verify(self, kind: str, ready: bool = True) -> None:
        """Persist successful checks; navigation alone never verifies a device."""
        with self._lock:
            verified = [step for step in self.config.setup_verified if step != kind]
            if ready:
                verified.append(kind)
            if verified == self.config.setup_verified:
                return
            updated = replace(self.config, setup_verified=verified)
            updated.save()
            self.config.setup_verified = verified

    def start(self, kind: str, server: Any) -> dict[str, Any]:
        if kind not in {"microphone", "system", "whisper", "test"}:
            raise ValueError("Choose a setup test.")
        with self._lock:
            if self.busy:
                raise RuntimeError("A setup task is already running.")
            self.verify(kind, False)
            self.cancel.clear()
            self.task = {"kind": kind, "status": "running", "message": "", "transcript": ""}
            config = replace(self.config)
            self.thread = threading.Thread(target=self._run, args=(kind, config, server), name="callscribe-setup", daemon=True)
            self.thread.start()
        return self.snapshot()

    def _run(self, kind: str, config: Config, server: Any) -> None:
        from .audio import AudioRecorder
        from . import setup_audio
        from .transcription import merge_transcripts

        result: dict[str, Any] = {"status": "ready"}
        try:
            with tempfile.TemporaryDirectory(prefix="setup-", dir=config.working_dir) as directory:
                if kind == "microphone":
                    def update_level(level: float) -> None:
                        with self._lock:
                            self.task["level"] = round(level, 4)
                    setup_audio.request_microphone(config, self.cancel, on_level=update_level)
                    result["level"] = 0
                elif kind == "system":
                    if not setup_audio.test_system_audio(config, Path(directory), self.cancel):
                        result = {"status": "error", "message": friendly_error(RuntimeError(), "system")}
                else:
                    # Share Whisper's existing lock with phone uploads/imports.
                    with server._processing_lock:
                        transcriber = server.processor.transcriber
                        if kind == "whisper":
                            if not hasattr(transcriber, "_load"):
                                raise RuntimeError("Local Whisper downloads are not needed for cloud transcription.")
                            transcriber._model = transcriber._load(config.model)
                            transcriber.loaded_model_name = config.model
                        else:
                            if hasattr(transcriber, "_get_model"):
                                transcriber._get_model()
                            recorder = AudioRecorder(directory, config.sample_rate, config.mic_device, config.system_device)
                            try:
                                recorder.start("Setup")
                                with self._lock:
                                    self.task.update(status="recording", started=time.monotonic())
                                self.cancel.wait(10)
                            finally:
                                files = recorder.stop()
                            if not self.cancel.is_set() and files:
                                with self._lock:
                                    self.task["status"] = "transcribing"
                                segments = transcriber.transcribe_channels(files.you, None if files.mic_only else files.them)
                                result["transcript"] = merge_transcripts(segments)
                                result["mic_only"] = files.mic_only
                                result["speech_detected"] = bool(result["transcript"].strip())
            if self.cancel.is_set():
                result = {"status": "idle", "transcript": ""}
        except Exception as exc:
            result = {"status": "error", "message": friendly_error(exc, "recording" if kind == "microphone" else kind)}
        with self._lock:
            try:
                if result["status"] == "ready":
                    self.verify(kind)
            except OSError as exc:
                result = {"status": "error", "message": friendly_error(exc, kind)}
            self.task.update(result)

    def close(self) -> None:
        self.cancel.set()
        if self.thread and self.thread is not threading.current_thread():
            self.thread.join(timeout=2)
