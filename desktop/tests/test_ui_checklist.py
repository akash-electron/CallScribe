"""Setup completion means a successful check, not just visiting a page."""

import pytest
import sys
import threading
from types import SimpleNamespace

from callscribe.config import Config
from callscribe.onboarding import SetupWizard
from callscribe.cli import main
from callscribe.tray import TrayApp


def test_verified_checks_survive_restart_and_only_relevant_changes_invalidate(tmp_path):
    config = Config(call_notes_dir=tmp_path, model="small", ui_language="en")
    config.ensure_dirs()
    wizard = SetupWizard(config)
    wizard.navigate("next")
    assert wizard.snapshot()["verified"] == []
    for step in ("microphone", "system", "whisper", "test"):
        wizard.verify(step)
    loaded = Config.load(config.config_path)
    assert SetupWizard(loaded).snapshot()["verified"] == ["microphone", "system", "whisper", "test"]
    changed = loaded.with_settings({"mic_device": 1})
    assert changed.setup_verified == ["system", "whisper"]
    assert loaded.setup_verified == ["microphone", "system", "whisper", "test"]
    assert loaded.with_settings({"model": "small"}).setup_verified == loaded.setup_verified
    assert loaded.with_settings({"model": "base"}).setup_verified == ["microphone", "system"]


@pytest.mark.parametrize("args", [
    ["app", "--qa-output", "screenshots"],
    ["app", "--headless", "--check", "--qa-output", "screenshots"],
    ["app", "--check", "--config", "owner-config.toml", "--qa-output", "screenshots"],
])
def test_native_qa_rejects_nonisolated_invocations(args):
    with pytest.raises(SystemExit) as exc:
        main(args)
    assert exc.value.code == 2


def test_macos_tray_menu_updates_are_dispatched_to_the_main_loop(tmp_path, monkeypatch):
    scheduled, updated, errors = [], [], []

    class Icon:
        def __init__(self, *_args):
            pass
        def _update_menu(self):
            assert threading.current_thread() is threading.main_thread()
            updated.append(True)

    monkeypatch.setitem(sys.modules, "pystray", SimpleNamespace(Icon=Icon, Menu=lambda *items: items, MenuItem=lambda *args, **kwargs: None))
    monkeypatch.setitem(sys.modules, "PyObjCTools", SimpleNamespace(AppHelper=SimpleNamespace(callAfter=scheduled.append)))
    monkeypatch.setattr("callscribe.tray.platform.system", lambda: "Darwin")
    monkeypatch.setattr("callscribe.tray.show_on_dock_click", lambda _app: None)  # needs macOS
    app = TrayApp(Config(call_notes_dir=tmp_path, server_host="127.0.0.1", server_port=0, ui_language="en"))
    try:
        icon = app.create_icon()
        def update():
            try:
                icon._update_menu()
            except Exception as exc:
                errors.append(exc)
        worker = threading.Thread(target=update)
        worker.start(); worker.join(2)
        assert not errors
        assert len(scheduled) == 1 and not updated
        scheduled.pop()()
        assert updated == [True]
    finally:
        app._icon = None
        app.http_server.server_close()
