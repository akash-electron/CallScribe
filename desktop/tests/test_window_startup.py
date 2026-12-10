import json
import subprocess
import sys
import types

from callscribe.app import run_app
from callscribe.cli import main
from callscribe.config import Config
from callscribe.tray import TrayApp
from test_server import request


def test_headless_app_command_starts_server_without_optional_ui_or_audio(tmp_path, monkeypatch, capsys):
    config = Config(call_notes_dir=tmp_path, server_host="127.0.0.1", server_port=0)
    path = config.save()
    # --check must not import optional native dependencies, start detection,
    # process a watched folder or access any capture hardware.
    monkeypatch.setitem(sys.modules, "webview", None)
    monkeypatch.setattr(TrayApp, "create_icon", lambda _: (_ for _ in ()).throw(AssertionError("native UI used")))
    monkeypatch.setattr(TrayApp, "set_auto_detect", lambda *_: (_ for _ in ()).throw(AssertionError("detection used")))
    assert main(["app", "--headless", "--check", "--config", str(path)]) == 0
    assert "CallScribe app server ready: http://127.0.0.1:" in capsys.readouterr().out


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
    config = Config(call_notes_dir=tmp_path, server_host="127.0.0.1", server_port=0)
    result = subprocess.run([sys.executable, "-m", "callscribe", "app", "--headless", "--check", "--config", str(config.save())],
                            capture_output=True, text=True, timeout=10)
    assert result.returncode == 0, result.stderr
    assert "CallScribe app server ready:" in result.stdout
