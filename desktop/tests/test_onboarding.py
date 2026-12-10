"""First-run setup stays portable, opt-in and separate from saved calls."""

import io
import json
from pathlib import Path
import threading
from types import SimpleNamespace
import sys
import wave

import pytest

from callscribe.config import Config
from callscribe import diagnostics, platform_defaults, setup_audio
from callscribe.model_downloads import DownloadProgress, whisper_model_path
from callscribe.onboarding import SetupWizard, STEPS
from callscribe.summarizer import SummaryGenerator
from callscribe.transcription import Segment
from test_window_api import json_request, server  # noqa: F401
from test_server import request as raw_request


@pytest.mark.parametrize("ram,model", [(0, "small"), (8, "small"), (11.99, "small"), (12, "small"), (15.99, "small"), (16, "large-v3-turbo"), (64, "large-v3-turbo")])
def test_ram_recommendation_is_conservative(ram, model):
    assert platform_defaults.recommended_model(ram) == model


@pytest.mark.parametrize("system", ["Darwin", "Windows", "Linux"])
def test_native_memory_probe_type_error_uses_conservative_model(tmp_path, monkeypatch, system):
    def unavailable(*_args):
        raise TypeError("argument of type 'NoneType' is not iterable")

    monkeypatch.setattr(platform_defaults.platform, "system", lambda: system)
    monkeypatch.setattr(platform_defaults.ctypes, "CDLL", unavailable)
    monkeypatch.setattr(platform_defaults.ctypes, "windll", SimpleNamespace(
        kernel32=SimpleNamespace(GlobalMemoryStatusEx=unavailable)), raising=False)
    monkeypatch.setattr(platform_defaults.os, "sysconf", unavailable, raising=False)
    assert platform_defaults.memory_gb() == 0.0
    assert Config(call_notes_dir=tmp_path, ui_language="en").model == "small"


@pytest.mark.parametrize("system,relative", [("Darwin", "CallNotes"), ("Linux", "CallNotes"), ("Windows", "Redirected Documents/CallNotes")])
def test_notes_folder_uses_os_default_and_windows_known_folder(tmp_path, monkeypatch, system, relative):
    monkeypatch.setattr(Path, "home", lambda: tmp_path)
    monkeypatch.setattr(platform_defaults, "documents_folder", lambda: tmp_path / "Redirected Documents")
    assert platform_defaults.default_notes_folder(system) == tmp_path / relative


def test_windows_existing_home_notes_and_config_stay_in_use(tmp_path, monkeypatch):
    monkeypatch.setattr(Path, "home", lambda: tmp_path)
    monkeypatch.setattr(platform_defaults.platform, "system", lambda: "Windows")
    monkeypatch.setattr(platform_defaults, "documents_folder", lambda: tmp_path / "Documents")
    legacy = tmp_path / "CallNotes"
    legacy.mkdir()
    (legacy / "config.toml").write_text('[transcription]\nmodel="medium"\n')
    (legacy / "old.md").write_text("original private data")
    loaded = Config.load()
    assert loaded.call_notes_dir == legacy and loaded.model == "medium"
    assert loaded.config_path == legacy / "config.toml"
    assert (legacy / "old.md").read_text() == "original private data"
    assert not (tmp_path / "Documents/CallNotes").exists()


@pytest.mark.parametrize("language,expected", [("hi_IN", "hi"), ("hi-IN", "hi"), ("en_US", "en"), ("fr_FR", "en")])
def test_ui_language_follows_os_locale(monkeypatch, language, expected):
    monkeypatch.setattr(platform_defaults, "os_language", lambda: None)
    monkeypatch.setattr(platform_defaults.locale, "getlocale", lambda: (language, "UTF-8"))
    assert platform_defaults.default_ui_language() == expected


def test_finder_launch_without_lang_uses_native_preferred_language(monkeypatch):
    monkeypatch.setattr(platform_defaults, "os_language", lambda: "hi-IN")
    monkeypatch.setattr(platform_defaults.locale, "getlocale", lambda: ("en_US", "UTF-8"))
    assert platform_defaults.default_ui_language() == "hi"


def test_wizard_resumes_skips_back_and_completion_without_touching_notes(tmp_path):
    config = Config(call_notes_dir=tmp_path)
    config.ensure_dirs()
    wizard = SetupWizard(config)
    assert wizard.snapshot()["step"] == "language"
    with pytest.raises(ValueError):
        wizard.navigate("language", "xx")
    wizard.navigate("next", "hi")
    wizard.navigate("skip")
    loaded = Config.load(config.config_path)
    resumed = SetupWizard(loaded)
    assert resumed.snapshot()["step"] == "system"
    assert resumed.snapshot()["language"] == "hi"
    assert resumed.snapshot()["skipped"] == ["microphone"]
    resumed.navigate("back")
    assert loaded.setup_step == "microphone"
    for _ in range(4):
        resumed.navigate("skip")
    assert loaded.setup_step == "test"
    with pytest.raises(RuntimeError, match="10-second"):
        resumed.navigate("next")
    resumed.task = {"kind": "test", "status": "ready", "transcript": "test sentence"}
    assert resumed.navigate("next")["complete"]
    assert Config.load(config.config_path).setup_complete
    assert not list(tmp_path.glob("*.md"))
    assert not resumed.navigate("reopen")["complete"]
    assert loaded.setup_step == STEPS[0]


def test_failed_wizard_save_is_atomic(tmp_path, monkeypatch):
    config = Config(call_notes_dir=tmp_path)
    wizard = SetupWizard(config)
    monkeypatch.setattr(Config, "save", lambda _: (_ for _ in ()).throw(PermissionError("private path")))
    with pytest.raises(PermissionError):
        wizard.navigate("next", "hi")
    assert config.setup_step == "language"


def test_setup_endpoints_require_launch_secret_and_skip_disables_summaries(server):
    assert raw_request(server.server_port, "GET", "/api/setup")[0] == 401
    assert raw_request(server.server_port, "POST", "/api/setup", b'{"action":"task","kind":"microphone"}', {"Content-Type": "application/json"})[0] == 401
    server.config.setup_step = "ollama"
    assert json_request(server, "POST", "/api/setup", {"action": "skip"})[0] == 200
    assert Config.load(server.config.config_path).summary_provider == "none"

    class NeverContact:
        def complete(self, _):
            pytest.fail("Transcript-only mode contacted a provider")

    result = SummaryGenerator(server.config, NeverContact()).generate("Private sentence")
    assert not result.ready and result.error is None


def test_single_setup_capture_blocks_settings_and_other_tasks(server, monkeypatch):
    entered, release = threading.Event(), threading.Event()
    def microphone(_config, _cancel, on_level=None):
        entered.set()
        assert release.wait(3)
    monkeypatch.setattr(setup_audio, "request_microphone", microphone)
    wizard = server.setup_wizard
    try:
        assert json_request(server, "POST", "/api/setup", {"action": "task", "kind": "microphone"})[0] == 200
        assert entered.wait(2)
        assert json_request(server, "PATCH", "/api/settings", {"model": "tiny"})[0] == 409
        assert json_request(server, "POST", "/api/setup", {"action": "task", "kind": "test"})[0] == 409
        assert json_request(server, "POST", "/api/setup", {"action": "next"})[0] == 409
    finally:
        release.set()
        wizard.thread.join(timeout=2)
    assert wizard.snapshot()["task"]["status"] == "ready"
    assert not list(server.config.working_dir.glob("setup-*"))


def test_ten_second_test_transcribes_and_removes_temporary_audio(server, monkeypatch):
    from callscribe import audio
    captured = []
    duration = []
    class Recorder:
        def __init__(self, folder, *_): self.folder = Path(folder)
        def start(self, _):
            assert not server.jobs.all()
            self.you = self.folder / "you.wav"
            self.you.write_bytes(b"private test audio")
            captured.append(self.you)
        def stop(self): return SimpleNamespace(you=self.you, them=None, mic_only=True)
    class Transcriber:
        def _get_model(self): return self
        def transcribe_channels(self, you, them):
            assert you.is_file() and them is None
            return [Segment(0, 1, "नमस्ते hello", "You")]
    class Cancel:
        def wait(self, seconds): duration.append(seconds); return False
        def is_set(self): return False
        def set(self): pass
    monkeypatch.setattr(audio, "AudioRecorder", Recorder)
    server.processor.transcriber = Transcriber()
    server.setup_wizard.cancel = Cancel()
    server.setup_wizard._run("test", server.config, server)
    task = server.setup_wizard.snapshot()["task"]
    assert duration == [10]
    assert task["status"] == "ready" and "नमस्ते hello" in task["transcript"]
    assert not any(path.exists() for path in captured)
    assert not server.jobs.all() and not list(server.config.call_notes_dir.glob("*.md"))


def test_diagnostics_exclude_every_private_source_even_untrusted_device_labels(server, monkeypatch):
    private = "SensitivePerson-999-SECRET"
    server.config.upload_token = private
    server.config.model = private
    server.config.ollama_model = private
    server.config.mic_device = private
    server.config.system_device = private
    server.controller = SimpleNamespace(last_error=private, last_event=private)
    server.setup_wizard.task = {"kind": "test", "status": "error", "message": private, "transcript": private}
    (server.config.call_notes_dir / "private.md").write_text(private)
    monkeypatch.setattr(diagnostics, "loopback_status", lambda _: {"device": private, "hint": private, "status": private})
    monkeypatch.setattr(diagnostics, "ollama_status", lambda _: {"models": [private], "hint": private, "status": private})
    monkeypatch.setattr(diagnostics.platform, "release", lambda: "26.0.1-" + private)
    monkeypatch.setattr("callscribe.callers.screen_recording_permission", lambda: False)
    report = diagnostics.safe_diagnostics(server)
    assert private not in report
    assert str(server.config.call_notes_dir) not in report
    assert "CallScribe" in report and "26.0.1" in report and "Microphone permission" in report
    assert raw_request(server.server_port, "GET", "/api/diagnostics/copy")[0] == 401
    assert json_request(server, "GET", "/api/diagnostics/copy")[1]["text"] == report


@pytest.mark.parametrize("system,device", [("Darwin", None), ("Windows", None), ("Darwin", 0)])
def test_loopback_test_verifies_generated_tone_only_on_them(tmp_path, monkeypatch, system, device):
    np = pytest.importorskip("numpy")
    captures = []
    active_sink = []
    class Capture:
        def __init__(self, sink, *args):
            if system == "Darwin": assert args[0] == ("BlackHole 2ch" if device is None else device)
            active_sink.append(sink)
            captures.append(system)
        def start(self): pass
        def stop(self): pass
    def play(samples, **kwargs):
        assert kwargs["blocking"] is True
        active_sink[-1].write(samples.tobytes())
    monkeypatch.setitem(sys.modules, "sounddevice", SimpleNamespace(play=play))
    monkeypatch.setattr(setup_audio, "_SoundDeviceCapture", Capture)
    monkeypatch.setattr(setup_audio, "_SoundcardLoopbackCapture", Capture)
    # The mocked capture platform must not select native RAM/locale probes.
    monkeypatch.setattr(platform_defaults, "memory_gb", lambda: 8)
    monkeypatch.setattr(setup_audio.platform, "system", lambda: system)
    monkeypatch.setattr(setup_audio, "mac_capture_modes", lambda: ())
    cancel = SimpleNamespace(wait=lambda _: False, is_set=lambda: False)
    config = Config(call_notes_dir=tmp_path, system_device=device, ui_language="en")
    assert setup_audio.test_system_audio(config, tmp_path, cancel)
    assert captures == [system]
    # Broadband background sound must not be accepted as a working tone route.
    monkeypatch.setattr(sys.modules["sounddevice"], "play", lambda samples, **_: active_sink[-1].write(np.random.default_rng(0).integers(-4000, 4000, len(samples), dtype=np.int16).tobytes()))
    assert not setup_audio.test_system_audio(config, tmp_path, cancel)


def test_interrupted_whisper_download_reuses_partial_cache(tmp_path, monkeypatch):
    pytest.importorskip("tqdm.auto")
    partial = tmp_path / "model.bin.incomplete"
    attempts = []
    def download(_repository, **kwargs):
        if kwargs.get("local_files_only"): raise FileNotFoundError()
        assert "force_download" not in kwargs and "cache_dir" not in kwargs
        attempts.append(partial.read_bytes() if partial.exists() else b"")
        if len(attempts) == 1:
            partial.write_bytes(b"already downloaded")
            raise OSError("connection interrupted")
        return str(tmp_path)
    monkeypatch.setitem(sys.modules, "faster_whisper.utils", SimpleNamespace(_MODELS={"small": "model/repo"}))
    monkeypatch.setitem(sys.modules, "huggingface_hub", SimpleNamespace(snapshot_download=download))
    with pytest.raises(OSError): whisper_model_path("small", DownloadProgress())
    assert whisper_model_path("small", DownloadProgress()) == str(tmp_path)
    assert attempts == [b"", b"already downloaded"]
