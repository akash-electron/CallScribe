import importlib.util
from pathlib import Path
import runpy
import subprocess
import sys
from types import ModuleType, SimpleNamespace

import pytest


PACKAGING = Path(__file__).resolve().parents[1] / "packaging"


@pytest.fixture
def smoke_module():
    spec = importlib.util.spec_from_file_location("callscribe_packaging_smoke", PACKAGING / "smoke.py")
    module = importlib.util.module_from_spec(spec)
    spec.loader.exec_module(module)
    return module


@pytest.mark.parametrize("outcome", ["success", "failure", "timeout"])
def test_smoke_captures_files_and_reports_output(smoke_module, tmp_path, monkeypatch, capsys, outcome):
    calls = []

    def run(command, *, cwd, env, stdout=None, stderr=None, timeout, **kwargs):
        assert not kwargs.get("capture_output"), "Frozen windowed checks must not use pipes"
        assert stdout is not None and stderr is not None
        assert stdout.fileno() >= 0 and stderr.fileno() >= 0
        assert timeout == 90
        assert Path(env["HOME"]).is_relative_to(cwd)
        assert env["USERPROFILE"] == env["HOME"]
        assert env["HF_HUB_OFFLINE"] == "1"
        assert Path(env["APPDATA"]).is_relative_to(env["HOME"])
        assert Path(env["LOCALAPPDATA"]).is_relative_to(env["HOME"])
        assert env["CALLSCRIBE_CHECK_STDOUT"] == stdout.name
        assert env["CALLSCRIBE_CHECK_STDERR"] == stderr.name
        assert not any(key in env for key in ("VIRTUAL_ENV", "PYTHONHOME", "PYTHONPATH"))
        stdout.write(b"bundle progress\n")
        stderr.write(b"dependency diagnostic\n")
        stdout.flush()
        stderr.flush()
        calls.append(command)
        if outcome == "timeout":
            raise subprocess.TimeoutExpired(command, timeout)
        return SimpleNamespace(returncode=1 if outcome == "failure" else 0)

    monkeypatch.setattr(smoke_module.subprocess, "run", run)
    bundle = tmp_path / "CallScribe"
    if outcome == "success":
        smoke_module.smoke(bundle)
        assert [command[1:] for command in calls] == [["--bundle-check"], ["app", "--headless", "--check"]]
        assert "bundle progress" in capsys.readouterr().out
    else:
        with pytest.raises(RuntimeError) as error:
            smoke_module.smoke(bundle)
        message = str(error.value)
        assert "--bundle-check" in message
        assert "bundle progress" in message and "dependency diagnostic" in message
        if outcome == "timeout":
            assert "90" in message and "timed out" in message.lower()
            assert "dependency diagnostic" in capsys.readouterr().err
        assert len(calls) == 1


@pytest.fixture
def frozen_check(tmp_path, monkeypatch):
    bundle = tmp_path / "bundle"
    bundled_bin = bundle / "bin"
    bundled_bin.mkdir(parents=True)
    for name in ("ffmpeg", "ffprobe"):
        (bundled_bin / (name + (".exe" if sys.platform == "win32" else ""))).write_bytes(b"bundled binary")
    header = "mediafoundation.py.h" if sys.platform == "win32" else "coreaudio.py.h"
    for relative in (f"soundcard/{header}", "faster_whisper/assets/silero_vad_v6.onnx"):
        path = bundle / relative
        path.parent.mkdir(parents=True, exist_ok=True)
        path.write_bytes(b"bundled data")
    if sys.platform == "darwin":
        helper = bundle / "callscribe-audiotap"
        helper.write_bytes(b"bundled executable")
        helper.chmod(0o755)
    # Exercise the real launcher without native GUI/audio imports in a unit-test
    # environment, where transcription/packaging extras need not be installed.
    for name in ("faster_whisper", "ctranslate2", "av", "tokenizers", "phonenumbers", "cryptography", "qrcode"):
        module = ModuleType(name)
        module.__spec__ = importlib.util.spec_from_loader(name, loader=None)
        monkeypatch.setitem(sys.modules, name, module)
    monkeypatch.setitem(sys.modules, "callscribe.cli", None)
    monkeypatch.setattr(sys, "frozen", True, raising=False)
    monkeypatch.setattr(sys, "_MEIPASS", str(bundle), raising=False)
    monkeypatch.setattr(sys, "argv", ["CallScribe", "--bundle-check"])

    def forbidden(*_args, **_kwargs):
        raise AssertionError("Bundle check started a process, server or network probe")

    class NativeBackendGuard:
        def find_spec(self, fullname, path=None, target=None):
            if fullname in {"webview", "pystray", "sounddevice", "soundcard"}:
                return importlib.util.spec_from_loader(fullname, self)

        def create_module(self, spec):
            return None

        def exec_module(self, module):
            raise AssertionError(f"Bundle check initialized native backend: {module.__name__}")

    for name in ("webview", "pystray", "sounddevice", "soundcard"):
        monkeypatch.delitem(sys.modules, name, raising=False)
    monkeypatch.setattr(sys, "meta_path", [NativeBackendGuard(), *sys.meta_path])
    monkeypatch.setattr(subprocess, "Popen", forbidden)
    monkeypatch.setattr("socket.socket.connect", forbidden)
    monkeypatch.setattr("socket.socket.bind", forbidden)
    monkeypatch.setattr("socket.getaddrinfo", forbidden)
    return bundle


def test_bundle_check_never_starts_processes_or_app(frozen_check, capsys):
    with pytest.raises(SystemExit) as exit_info:
        runpy.run_path(str(PACKAGING / "entrypoint.py"), run_name="__main__")
    assert exit_info.value.code == 0
    assert "OK" in capsys.readouterr().out


def test_bundle_check_missing_data_reports_failure_without_uncaught_exception(frozen_check, capsys):
    name = "ffprobe.exe" if sys.platform == "win32" else "ffprobe"
    (frozen_check / "bin" / name).unlink()
    with pytest.raises(SystemExit) as exit_info:
        runpy.run_path(str(PACKAGING / "entrypoint.py"), run_name="__main__")
    assert exit_info.value.code == 1
    assert "ffprobe" in capsys.readouterr().err


@pytest.mark.parametrize("missing_data", [False, True])
def test_windowed_bundle_check_captures_python_output(frozen_check, tmp_path, monkeypatch, missing_data):
    stdout = tmp_path / "stdout.txt"
    stderr = tmp_path / "stderr.txt"
    if missing_data:
        name = "ffprobe.exe" if sys.platform == "win32" else "ffprobe"
        (frozen_check / "bin" / name).unlink()
    monkeypatch.setenv("CALLSCRIBE_CHECK_STDOUT", str(stdout))
    monkeypatch.setenv("CALLSCRIBE_CHECK_STDERR", str(stderr))
    with monkeypatch.context() as streams:
        streams.setattr(sys, "stdout", None)
        streams.setattr(sys, "stderr", None)
        with pytest.raises(SystemExit) as exit_info:
            runpy.run_path(str(PACKAGING / "entrypoint.py"), run_name="__main__")
    assert exit_info.value.code == (1 if missing_data else 0)
    if missing_data:
        assert "ffprobe" in stderr.read_text(encoding="utf-8")
        assert "OK" not in stdout.read_text(encoding="utf-8")
    else:
        assert "OK" in stdout.read_text(encoding="utf-8")
        assert stderr.read_text(encoding="utf-8") == ""


def test_bundle_check_missing_native_module_fails(frozen_check, monkeypatch, capsys):
    find_spec = importlib.util.find_spec
    monkeypatch.setattr(importlib.util, "find_spec", lambda name: None if name == "webview" else find_spec(name))
    with pytest.raises(SystemExit) as exit_info:
        runpy.run_path(str(PACKAGING / "entrypoint.py"), run_name="__main__")
    assert exit_info.value.code == 1
    assert "Missing bundled module: webview" in capsys.readouterr().err


@pytest.mark.skipif(sys.platform != "darwin", reason="macOS bundle payload")
def test_bundle_check_requires_executable_audio_helper(frozen_check, capsys):
    (frozen_check / "callscribe-audiotap").chmod(0o600)
    with pytest.raises(SystemExit) as result:
        runpy.run_path(str(PACKAGING / "entrypoint.py"), run_name="__main__")
    assert result.value.code == 1
    assert "audio helper" in capsys.readouterr().err
