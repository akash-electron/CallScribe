import os
from pathlib import Path
import plistlib
import subprocess
import sys
from types import SimpleNamespace

import pytest

from callscribe import self_update
from callscribe.tray import TrayApp

mac = pytest.mark.skipif(sys.platform != "darwin", reason="Uses the real macOS disk image and signing tools")


def make_app(folder: Path, version: str, name: str = "CallScribe.app") -> Path:
    contents = folder / name / "Contents"
    (contents / "MacOS").mkdir(parents=True)
    (contents / "Info.plist").write_bytes(plistlib.dumps({
        "CFBundleIdentifier": "com.callscribe.updatetest", "CFBundleExecutable": "CallScribe",
        "CFBundleShortVersionString": version, "CFBundlePackageType": "APPL"}))
    executable = contents / "MacOS" / "CallScribe"
    executable.write_text(f"#!/bin/sh\necho {version}\n")
    executable.chmod(0o755)
    subprocess.run(["codesign", "--force", "--sign", "-", str(contents.parent)], check=True, capture_output=True)
    return contents.parent


def version_of(app: Path) -> str:
    return self_update._info(app)["CFBundleShortVersionString"]


@pytest.fixture
def update(tmp_path):
    source = tmp_path / "source"
    make_app(source, "0.1.5")
    image = tmp_path / "callscribe-update-x" / "CallScribe-macOS-arm64.dmg"
    image.parent.mkdir()
    subprocess.run(["hdiutil", "create", "-volname", "CallScribeTest", "-srcfolder", str(source), str(image)],
                   check=True, capture_output=True)
    (tmp_path / "Applications").mkdir()
    return SimpleNamespace(image=image, app=make_app(tmp_path / "Applications", "0.1.4"))


def run_swap(monkeypatch, tmp_path, update, tag="v0.1.5", break_swap=False):
    """Do the real swap for a process that has quit, recording what would be opened."""
    tools = tmp_path / "tools"
    tools.mkdir()
    for tool in ("open", "osascript"):
        (tools / tool).write_text(f'#!/bin/sh\necho "{tool} $1" >> "{tmp_path}/opened"\n')
        (tools / tool).chmod(0o755)
    monkeypatch.setenv("PATH", f"{tools}:{os.environ['PATH']}")
    gone = subprocess.Popen(["true"])
    gone.wait()
    monkeypatch.setattr(self_update.os, "getpid", lambda: gone.pid)
    started, popen = [], subprocess.Popen

    def spawn(command, **options):
        if command[0] == "/bin/sh":
            if break_swap:
                self_update.shutil.rmtree(command[6])
            started.append(popen(command, **options))
            return started[-1]
        return popen(command, **options)

    monkeypatch.setattr(self_update.subprocess, "Popen", spawn)
    self_update.replace_mac_app(update.image, tag, update.app)
    assert started[0].wait(30) is not None
    return (tmp_path / "opened").read_text().splitlines()


@mac
def test_mac_app_is_replaced_and_reopened(tmp_path, monkeypatch, update):
    opened = run_swap(monkeypatch, tmp_path, update)
    assert version_of(update.app) == "0.1.5"
    assert opened == [f"open {update.app}"]
    assert [path.name for path in update.app.parent.iterdir()] == ["CallScribe.app"]
    assert not update.image.parent.exists()


@mac
def test_failed_mac_swap_restores_the_old_app(tmp_path, monkeypatch, update):
    opened = run_swap(monkeypatch, tmp_path, update, break_swap=True)
    assert version_of(update.app) == "0.1.4"
    assert opened[:2] == [f"open {update.image}", f"open {update.app}"]
    assert [path.name for path in update.app.parent.iterdir()] == ["CallScribe.app"]


@mac
def test_wrong_version_is_refused_without_touching_the_app(update):
    with pytest.raises(ValueError, match="does not contain"):
        self_update.replace_mac_app(update.image, "v0.1.6", update.app)
    assert version_of(update.app) == "0.1.4"
    assert [path.name for path in update.app.parent.iterdir()] == ["CallScribe.app"]


def test_only_a_replaceable_installed_mac_app_updates_itself(tmp_path, monkeypatch):
    def running_from(path, frozen=True):
        monkeypatch.setattr(sys, "frozen", frozen, raising=False)
        monkeypatch.setattr(sys, "executable", str(path / "Contents" / "MacOS" / "CallScribe"))
        return self_update.installed_mac_app()

    app = tmp_path.resolve() / "CallScribe.app"
    assert running_from(app) == app
    assert running_from(app, frozen=False) is None
    moved = tmp_path / "AppTranslocation"
    moved.mkdir()
    assert running_from(moved / "CallScribe.app") is None
    monkeypatch.setattr(self_update.os, "access", lambda *_: False)
    assert running_from(app) is None


def test_mac_falls_back_to_the_disk_image_when_it_cannot_copy(tmp_path, monkeypatch):
    events = []
    application = TrayApp.__new__(TrayApp)
    application.quit = lambda: events.append("quit")
    monkeypatch.setattr("callscribe.tray.platform.system", lambda: "Darwin")
    monkeypatch.setattr("callscribe.tray.installed_mac_app", lambda: tmp_path)
    monkeypatch.setattr("callscribe.tray.replace_mac_app", lambda *_: (_ for _ in ()).throw(PermissionError()))
    monkeypatch.setattr("callscribe.tray.mount", lambda _path: "/Volumes/CallScribe")
    monkeypatch.setattr("callscribe.tray.subprocess.run", lambda command, **_: events.append(command[:3]))
    monkeypatch.setattr("callscribe.tray.subprocess.Popen", lambda command, **_: events.append(command[0]))
    application.install_update(tmp_path / "update.dmg", "v0.1.5")
    assert events == [["open", "-a", "Finder"], "osascript", "quit"]


def test_installed_windows_app_updates_without_the_wizard(tmp_path, monkeypatch):
    spawned = []
    monkeypatch.setattr(self_update.subprocess, "Popen", lambda command, **options: spawned.append((command, options)))
    monkeypatch.setattr(sys, "frozen", True, raising=False)
    monkeypatch.setattr(sys, "executable", str(tmp_path / "CallScribe.exe"))
    monkeypatch.setenv("_PYI_APPLICATION_HOME_DIR", "old")
    setup = tmp_path / "setup" / "CallScribe-Windows-Setup.exe"
    self_update.run_windows_setup(setup)
    assert spawned[0][0] == [str(setup)]  # portable copy: normal wizard
    (tmp_path / "unins000.exe").touch()
    self_update.run_windows_setup(setup)
    command, options = spawned[1]
    assert command[1:] == ["/SILENT", "/NORESTART", f"/DIR={tmp_path.resolve()}", f"/UPDATEPID={os.getpid()}", "/RELAUNCH=1"]
    assert "_PYI_APPLICATION_HOME_DIR" not in options["env"]
