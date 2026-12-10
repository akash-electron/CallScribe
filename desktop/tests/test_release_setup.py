"""Release startup isolation and model setup without downloads or capture devices."""

import io
import json
from pathlib import Path
import sys
import threading
import types

import pytest

from callscribe import app as app_module
from callscribe.cli import main
from callscribe.config import Config
from callscribe.model_downloads import DownloadProgress, OllamaPull, whisper_model_path
from callscribe.tray import TrayApp
from test_server import request as raw_request
from test_window_api import json_request, server  # noqa: F401 - shared temporary-server fixture


def test_check_without_config_never_loads_user_data(monkeypatch):
    captured = []
    monkeypatch.setattr(Config, "load", lambda *_: pytest.fail("User config was accessed"))
    monkeypatch.setattr(app_module, "run_app", lambda config, **kwargs: captured.append((config, kwargs)))
    assert main(["app", "--check"]) == 0
    config, options = captured[0]
    assert config.server_host == "127.0.0.1"
    assert config.server_port == config.ui_port == 0
    assert config.audio_retention_days == 0 and not config.auto_detect
    assert not config.call_notes_dir.exists()  # scratch data is removed on exit
    assert options["check"] is True


@pytest.mark.parametrize("loaded", ["callscribe-window-ready", "callscribe-window-error"])
def test_native_check_keeps_csp_and_always_closes_test_instance(tmp_path, monkeypatch, loaded):
    app = TrayApp(Config(call_notes_dir=tmp_path, server_host="127.0.0.1", server_port=0))
    closed = []
    page_loaded = threading.Event()
    page_loaded.set()

    class Window:
        events = types.SimpleNamespace(loaded=page_loaded, closing=types.SimpleNamespace())

        def run_js(self, script):
            assert "eval(" not in script
            return loaded

        def destroy(self):
            closed.append(True)

    class Closing:
        def __iadd__(self, _callback):
            return self

    Window.events.closing = Closing()
    icon = types.SimpleNamespace(run_detached=lambda: None, stop=lambda: None)

    def create_icon():
        app._icon = icon

    def start(callback, **_kwargs):
        assert app.watcher_thread is None and app.detector is None
        callback()

    monkeypatch.setattr(app, "create_icon", create_icon)
    monkeypatch.setitem(sys.modules, "webview", types.SimpleNamespace(create_window=lambda *_a, **_k: Window(), start=start))
    if loaded.endswith("error"):
        with pytest.raises(RuntimeError, match="bundled UI"):
            app_module.run_app(application=app, check=True)
    else:
        app_module.run_app(application=app, check=True)
    assert closed == [True]
    assert not app.http_thread.is_alive()


def test_ollama_pull_streams_progress_without_sending_any_transcript():
    seen = []
    stream = b'{"status":"pulling layer","completed":50,"total":100}\n{"status":"success"}\n'

    def opener(req, **_kwargs):
        assert req.full_url == "http://127.0.0.1:11434/api/pull"
        assert json.loads(req.data) == {"model": "qwen2.5:7b", "stream": True}
        return io.BytesIO(stream)

    pull = OllamaPull(opener)
    update = pull.progress.update
    pull.progress.update = lambda **value: (seen.append(value), update(**value))[-1]
    pull.start("http://127.0.0.1:11434", "qwen2.5:7b")
    pull._thread.join(timeout=2)
    assert not pull._thread.is_alive()
    assert any(item.get("completed") == 50 and item.get("total") == 100 for item in seen)
    assert pull.progress.snapshot()["status"] == "ready"


@pytest.mark.parametrize("stream", [b'{"error":"model unavailable"}\n', b'{"status":"pulling"}\n', b'invalid-json\n'])
def test_ollama_failed_or_interrupted_stream_is_never_ready(stream):
    pull = OllamaPull(lambda *_a, **_k: io.BytesIO(stream))
    pull.start("http://127.0.0.1:11434", "missing-model")
    pull._thread.join(timeout=2)
    assert pull.progress.snapshot()["status"] == "error"


def test_only_one_ollama_pull_at_a_time():
    waiting, finish = threading.Event(), threading.Event()

    def opener(*_args, **_kwargs):
        waiting.set()
        assert finish.wait(2)
        return io.BytesIO(b'{"status":"success"}\n')

    pull = OllamaPull(opener)
    try:
        pull.start("http://127.0.0.1:11434", "first")
        assert waiting.wait(2)
        with pytest.raises(RuntimeError, match="already running"):
            pull.start("http://127.0.0.1:11434", "second")
    finally:
        finish.set()
        pull._thread.join(timeout=2)
    assert pull.progress.snapshot()["model"] == "first"


def test_pull_api_requires_launch_secret_and_uses_saved_model(server):
    seen = []
    server.config.ollama_model = "saved-model"
    server.ollama_pull.start = lambda *args: (seen.append(args), {"status": "downloading"})[-1]
    assert raw_request(server.server_port, "POST", "/api/models/ollama/pull", b"{}", {"Content-Type": "application/json"})[0] == 401
    assert seen == []
    status, body = json_request(server, "POST", "/api/models/ollama/pull", {})
    assert status == 202 and body["status"] == "downloading"
    assert seen == [(server.config.ollama_url, "saved-model")]


@pytest.mark.parametrize("complete_cache", [False, True])
def test_whisper_cached_and_first_download_report_progress(tmp_path, monkeypatch, complete_cache):
    # Exercise the real progress adapter, but replace the HTTP/cache boundary.
    pytest.importorskip("tqdm.auto")
    calls, snapshots = [], []
    for filename in (["config.json", "model.bin", "tokenizer.json"] if complete_cache else ["config.json"]):
        (tmp_path / filename).write_text("fixture")
    progress = DownloadProgress()

    def snapshot_download(repository, **kwargs):
        calls.append(kwargs)
        assert repository == "Systran/faster-whisper-tiny"
        if kwargs.get("local_files_only"):
            return str(tmp_path)
        with kwargs["tqdm_class"](total=100, unit="B", desc="model.bin") as bar:
            bar.update(40)
            snapshots.append(progress.snapshot())
            bar.update(60)
        return str(tmp_path)

    monkeypatch.setitem(sys.modules, "faster_whisper.utils", types.SimpleNamespace(_MODELS={"tiny": "Systran/faster-whisper-tiny"}))
    monkeypatch.setitem(sys.modules, "huggingface_hub", types.SimpleNamespace(snapshot_download=snapshot_download))
    assert whisper_model_path("tiny", progress) == str(tmp_path)
    assert len(calls) == (1 if complete_cache else 2)
    if not complete_cache:
        assert snapshots[0]["status"] == "downloading"
        assert snapshots[0]["completed"] == 40 and snapshots[0]["total"] == 100
        assert snapshots[0]["unit"] == "bytes"
