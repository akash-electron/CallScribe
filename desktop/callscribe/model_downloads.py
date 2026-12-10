"""Per-app model download progress. No downloads start until requested."""

from __future__ import annotations

import io
import json
from pathlib import Path
import threading
from typing import Any
from urllib import request


class DownloadProgress:
    def __init__(self) -> None:
        self._lock = threading.Lock()
        self._value: dict[str, Any] = {"status": "idle", "model": "", "message": "", "completed": 0, "total": None, "unit": "bytes"}

    def update(self, **values: Any) -> None:
        with self._lock:
            self._value.update(values)

    def snapshot(self) -> dict[str, Any]:
        with self._lock:
            return self._value.copy()

    def start(self, model: str) -> None:
        self.update(status="checking", model=model, message="Checking the model cache…", completed=0, total=None, unit="bytes")


def whisper_model_path(name: str, progress: DownloadProgress) -> str:
    """Use faster-whisper's cache/layout, with Hugging Face's progress callback.

    Its stock downloader disables tqdm. Supplying our own per-download class
    avoids changing global progress handlers in concurrent library users.
    """
    if Path(name).is_dir():
        return name
    from faster_whisper.utils import _MODELS
    from huggingface_hub import snapshot_download
    from tqdm.auto import tqdm

    repository = _MODELS.get(name, name if "/" in name else None)
    if repository is None:
        raise ValueError("Unknown Whisper model. Choose one of the suggested models or a Hugging Face repository.")
    patterns = ["config.json", "preprocessor_config.json", "model.bin", "tokenizer.json", "vocabulary.*"]
    try:
        cached = snapshot_download(repository, allow_patterns=patterns, local_files_only=True)
        if all((Path(cached) / filename).is_file() for filename in ("config.json", "model.bin", "tokenizer.json")):
            return cached
    except OSError:
        pass

    class WindowProgress(tqdm):
        def __init__(self, *args: Any, **kwargs: Any) -> None:
            kwargs.update(disable=False, file=io.StringIO(), leave=False)
            super().__init__(*args, **kwargs)
            self.publish()

        def display(self, *args: Any, **kwargs: Any) -> None:
            pass

        def publish(self) -> None:
            unit = "bytes" if self.unit in {"B", "bytes"} else "files"
            progress.update(status="downloading", completed=int(self.n), total=int(self.total) if self.total else None,
                            unit=unit, message=f"Downloading Whisper {name} — {self.desc or 'model files'}")

        def update(self, n: float = 1) -> bool | None:
            result = super().update(n)
            self.publish()
            return result

        def close(self) -> None:
            if hasattr(self, "n"):
                self.publish()
            super().close()

    progress.update(status="downloading", message=f"Downloading Whisper {name} on first use…")
    return snapshot_download(repository, allow_patterns=patterns, tqdm_class=WindowProgress)


class OllamaPull:
    def __init__(self, opener: Any = None) -> None:
        self.progress = DownloadProgress()
        self._lock = threading.Lock()
        self._thread: threading.Thread | None = None
        self._opener = opener or request.urlopen

    def start(self, base_url: str, model: str) -> dict[str, Any]:
        with self._lock:
            if self._thread and self._thread.is_alive():
                raise RuntimeError("An Ollama model download is already running.")
            self.progress.start(model)
            self._thread = threading.Thread(target=self._pull, args=(base_url, model), name="callscribe-ollama-pull", daemon=True)
            self._thread.start()
        return self.progress.snapshot()

    def _pull(self, base_url: str, model: str) -> None:
        req = request.Request(base_url.rstrip("/") + "/api/pull", method="POST",
                              data=json.dumps({"model": model, "stream": True}).encode(),
                              headers={"Content-Type": "application/json"})
        self.progress.update(status="downloading", message=f"Requesting Ollama model {model}…")
        try:
            with self._opener(req, timeout=60) as response:
                while True:
                    line = response.readline(1024 * 1024)
                    if not line:
                        break
                    if len(line) >= 1024 * 1024:
                        raise ValueError("Oversized Ollama progress response.")
                    data = json.loads(line)
                    if data.get("error"):
                        raise ValueError("Ollama could not download this model. Check its name and available disk space.")
                    message = str(data.get("status", "Downloading…"))[:500]
                    if message == "success":
                        self.progress.update(status="ready", message=f"{model} is ready for local summaries.")
                        return
                    self.progress.update(message=message, completed=int(data.get("completed", 0)),
                                         total=int(data["total"]) if data.get("total") else None, unit="bytes")
            raise ValueError("Ollama stopped before the model download finished. Try again.")
        except (OSError, ValueError, TypeError, AttributeError):
            self.progress.update(status="error", message=
                                 "Could not download the Ollama model. Check that Ollama is running, the model name, your connection and free disk space, then retry.")
