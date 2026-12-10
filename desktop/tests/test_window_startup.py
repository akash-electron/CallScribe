import json
import logging
import os
from pathlib import Path
import subprocess
import sys
import types

import pytest

from callscribe.app import run_app
from callscribe.cli import main
from callscribe.config import Config
from callscribe.logging_setup import PrivateRotatingFileHandler
from callscribe.tray import TrayApp
from test_server import request


def test_headless_app_command_starts_server_without_optional_ui_or_audio(tmp_path, monkeypatch, capsys):
    config = Config(call_notes_dir=tmp_path, server_host="127.0.0.1", server_port=0,
                    auto_detect=True, watch_folders=[tmp_path / "inbox"])
    path = config.save()
    # --check must not import optional native dependencies, start detection,
    # process a watched folder or access any capture hardware.
    monkeypatch.setitem(sys.modules, "webview", None)
    monkeypatch.setattr(TrayApp, "create_icon", lambda _: (_ for _ in ()).throw(AssertionError("native UI used")))
    monkeypatch.setattr(TrayApp, "set_auto_detect", lambda *_: (_ for _ in ()).throw(AssertionError("detection used")))
    start_services = TrayApp.start_services

    def start_check_services(app, *, watch, auto_detect):
        assert watch is False and auto_detect is False
        start_services(app, watch=watch, auto_detect=auto_detect)

    def forbidden(*_args, **_kwargs):
        raise AssertionError("Headless check used audio, a model or an outgoing connection")

    monkeypatch.setattr(TrayApp, "start_services", start_check_services)
    monkeypatch.setattr("callscribe.audio.AudioRecorder.start", forbidden)
    monkeypatch.setattr("callscribe.transcription.WhisperTranscriber._get_model", forbidden)
    monkeypatch.setattr("callscribe.summarizer.SummaryGenerator.generate", forbidden)
    monkeypatch.setattr("callscribe.model_downloads.OllamaPull.start", forbidden)
    monkeypatch.setattr("socket.socket.connect", forbidden)
    assert main(["app", "--headless", "--check", "--config", str(path)]) == 0
    assert "CallScribe app server ready: http://127.0.0.1:" in capsys.readouterr().out


@pytest.mark.parametrize("fail_startup", [False, True])
def test_isolated_headless_check_closes_log_handlers(monkeypatch, fail_startup):
    logger = logging.getLogger("callscribe")
    handlers = []
    streams = []
    start_services = TrayApp.start_services

    def start_check_services(app, **kwargs):
        handlers.extend(handler for handler in logger.handlers if isinstance(handler, PrivateRotatingFileHandler))
        streams.extend(handler.stream for handler in handlers)
        assert streams and all(stream is not None and not stream.closed for stream in streams)
        if fail_startup:
            raise RuntimeError("Startup failed")
        start_services(app, **kwargs)

    monkeypatch.setattr(TrayApp, "start_services", start_check_services)
    try:
        assert main(["app", "--headless", "--check"]) == (1 if fail_startup else 0)
        assert all(stream.closed for stream in streams)
        assert all(handler.stream is None and handler not in logger.handlers for handler in handlers)
        logger.info("Logging after shutdown must not reopen the temporary log")
        assert all(not Path(handler.baseFilename).parent.exists() for handler in handlers)
    finally:
        # Release handles even when the regression fails on Windows.
        for handler in handlers:
            logger.removeHandler(handler)
            handler.close()


def test_window_lifecycle_hides_to_tray_reopens_and_shuts_down(tmp_path, monkeypatch):
    app = TrayApp(Config(call_notes_dir=tmp_path, server_host="127.0.0.1", server_port=0))
    events = []

    class Event:
        def __iadd__(self, callback):
            self.callback = callback
            return self

    class Window:
        def __init__(self):
            self.events = types.SimpleNamespace(closing=Event())
        def hide(self): events.append("hide")
        def show(self): events.append("show")
        def restore(self): events.append("restore")
        def destroy(self): events.append("destroy")

    class Icon:
        def run_detached(self): events.append("tray")
        def stop(self): events.append("tray-stop")

    def create_icon():
        app._icon = Icon()
        return app._icon

    def create_window(title, url, **kwargs):
        assert title == "CallScribe"
        assert url == f"http://127.0.0.1:{app.http_server.server_port}#ui={app.http_server.ui_secret}"
        assert kwargs["hidden"] is False
        return Window()

    def start(**kwargs):
        status, body, _ = request(app.http_server.server_port, "GET", "/api/status", headers={"X-CallScribe-UI": app.http_server.ui_secret})
        assert status == 200 and json.loads(body)["text"] == "Idle"
        assert request(app.http_server.server_port, "GET", "/")[0] == 200
        assert app.window.events.closing.callback() is False
        app.open_window()
        app._quitting = True
        assert app.window.events.closing.callback() is True

    monkeypatch.setattr(app, "create_icon", create_icon)
    monkeypatch.setitem(sys.modules, "webview", types.SimpleNamespace(create_window=create_window, start=start))
    run_app(application=app)
    assert events[:4] == ["tray", "hide", "show", "restore"]
    assert "tray-stop" in events
    assert not app.http_thread.is_alive()


def test_module_cli_headless_startup_in_real_subprocess(tmp_path):
    # sitecustomize applies the guards before the real module entry point imports
    # CallScribe. An accidental GUI/model import or network wait must fail here.
    (tmp_path / "sitecustomize.py").write_text('''
import sys

class BlockOptionalImports:
    def find_spec(self, fullname, path=None, target=None):
        if fullname.split(".")[0] in {
            "webview", "pystray", "PIL", "sounddevice", "soundcard",
            "faster_whisper", "huggingface_hub", "anthropic",
        }:
            raise AssertionError("Headless check imported " + fullname)

def block_external_access(event, args):
    if event in {
        "socket.connect", "socket.getaddrinfo", "socket.gethostbyaddr",
        "socket.gethostbyname", "socket.getnameinfo", "subprocess.Popen",
    }:
        raise AssertionError("Headless check attempted " + event)
    if event == "socket.bind":
        assert args[1] == ("127.0.0.1", 0), "Check must use loopback and available ports"

sys.meta_path.insert(0, BlockOptionalImports())
sys.addaudithook(block_external_access)
print("Headless isolation guards active", flush=True)
''', encoding="utf-8")
    env = os.environ.copy()
    env["PYTHONPATH"] = str(tmp_path) + (os.pathsep + env["PYTHONPATH"] if env.get("PYTHONPATH") else "")
    config = Config(call_notes_dir=tmp_path, server_host="127.0.0.1", server_port=0)
    # Hosted runners may need extra time for cold imports and TLS key generation.
    timeout = 60 if os.environ.get("CI") else 20
    try:
        result = subprocess.run([sys.executable, "-m", "callscribe", "app", "--headless", "--check", "--config", str(config.save())],
                                capture_output=True, text=True, timeout=timeout, env=env)
    except subprocess.TimeoutExpired as exc:
        pytest.fail(f"Headless check exceeded {timeout}s. stdout={exc.stdout!r}; stderr={exc.stderr!r}")
    assert result.returncode == 0, result.stderr
    assert "Headless isolation guards active" in result.stdout
    assert "CallScribe app server ready:" in result.stdout
