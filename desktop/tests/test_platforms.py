from array import array
import importlib.util
import math
from pathlib import Path
import subprocess
import sys
import threading
import types
import wave

import pytest

from callscribe import audio, media, notifications, processing, uploads
from callscribe.app_catalog import app_for_process
from callscribe.config import Config
from callscribe.single_instance import SingleInstance
from callscribe.transcription import OpenAICompatibleTranscriber
from callscribe.windows_audio import _call_root


def write_wav(path, samples, rate=16000):
    with wave.open(str(path), "wb") as output:
        output.setnchannels(1)
        output.setsampwidth(2)
        output.setframerate(rate)
        output.writeframes(array("h", samples).tobytes())
    return path


def test_whatsapp_for_mac_name_with_invisible_mark_is_recognized():
    assert app_for_process("‎WhatsApp", "Darwin").id == "whatsapp"
    assert app_for_process("WhatsApp.Root.exe", "Windows").id == "whatsapp"


@pytest.mark.parametrize("rate", [8000, 44100, 48000])
def test_microphone_resampling_never_drifts_from_the_clock(rate):
    seconds, resampler = 30, audio._Resampler(rate, 16000)
    source = array("h", (round(8000 * math.sin(2 * math.pi * 440 * i / rate)) for i in range(rate * seconds))).tobytes()
    output = array("h")
    for start in range(0, len(source), 2048):
        output.frombytes(resampler.process(source[start:start + 2048]))
    assert len(output) == 16000 * seconds
    crossings = sum(a < 0 <= b for a, b in zip(output, output[1:]))
    assert abs(crossings - 440 * seconds) <= 1


def test_windows_app_audio_is_not_guessed_between_two_browsers():
    chrome = [(10, 1, "chrome.exe"), (11, 10, "chrome.exe")]
    assert _call_root(chrome) == 10
    assert _call_root([*chrome, (20, 1, "msedge.exe")]) is None
    assert _call_root([]) is None


def test_windows_notification_uses_the_tray_without_a_console(monkeypatch):
    shown = []
    monkeypatch.setattr(notifications.platform, "system", lambda: "Windows")
    monkeypatch.setattr(notifications.subprocess, "run", lambda *_a, **_k: pytest.fail("started a process"))
    monkeypatch.setattr(notifications, "_tray_notify", None)
    notifications.notify("CallScribe", "no tray yet")
    notifications.use_tray(lambda message, title: shown.append((message, title)))
    notifications.notify("CallScribe", "x" * 400)
    assert shown == [("x" * 255, "CallScribe")]


class Kernel:
    """One named auto-reset event shared by two launches."""

    def __init__(self):
        self.exists, self.error, self.event, self.closed = False, 0, threading.Semaphore(0), False

    def CreateEventW(self, *_args):
        self.error, self.exists = (183 if self.exists else 0), True
        return 7

    def SetEvent(self, _handle): self.event.release()
    def CloseHandle(self, _handle): pass

    def WaitForSingleObject(self, *_args):
        self.event.acquire()
        return 0xFFFFFFFF if self.closed else 0


def test_second_windows_launch_shows_the_first_window(tmp_path):
    kernel, shown = Kernel(), threading.Event()
    first = SingleInstance(tmp_path / "config.toml", kernel, lambda: kernel.error)
    second = SingleInstance(tmp_path / "config.toml", kernel, lambda: kernel.error)
    assert first._name == second._name != SingleInstance(tmp_path / "other.toml", kernel)._name
    assert first.acquire()
    first.listen(shown.set)
    assert not second.acquire()
    assert shown.wait(2)
    kernel.closed = True
    kernel.event.release()


@pytest.mark.skipif(sys.platform != "win32", reason="Uses Windows named events")
def test_single_instance_with_real_windows_events(tmp_path):
    shown = threading.Event()
    first, second = SingleInstance(tmp_path / "c.toml"), SingleInstance(tmp_path / "c.toml")
    assert first.acquire()
    first.listen(shown.set)
    assert not second.acquire()
    assert shown.wait(5)


def test_audio_import_works_when_bundled_ffmpeg_cannot_start(tmp_path, monkeypatch):
    av = pytest.importorskip("av")
    source = tmp_path / "call.m4a"
    with av.open(str(source), "w", format="mp4") as container:
        stream = container.add_stream("aac", rate=44100)
        stream.layout = "mono"
        frame = av.AudioFrame(format="fltp", layout="mono", samples=44100)
        frame.sample_rate = 44100
        frame.planes[0].update(array("f", (0.3 * math.sin(i / 20) for i in range(44100))).tobytes())
        for packet in [*stream.encode(frame), *stream.encode(None)]:
            container.mux(packet)
    bad = tmp_path / "bad.m4a"
    bad.write_bytes(b"not audio" * 100)
    # macOS dyld aborts an FFmpeg that was built for a newer release.
    aborted = subprocess.CompletedProcess([], -6, b"", b"")

    def run(_args, *, check, **_options):
        if check:
            aborted.check_returncode()
        return aborted

    monkeypatch.setattr(media.subprocess, "run", run)
    uploads.probe_audio(source)
    with pytest.raises(ValueError):
        uploads.probe_audio(bad)
    processor = processing.CallProcessor(Config(call_notes_dir=tmp_path / "notes"), object(), object())
    result = processor._convert_to_wav(source, tmp_path / "out.wav")
    with wave.open(str(result), "rb") as decoded:
        assert (decoded.getframerate(), decoded.getnchannels()) == (16000, 1)
        assert abs(decoded.getnframes() - 16000) < 1600


def test_long_cloud_transcription_is_sent_in_parts_with_times(tmp_path, monkeypatch):
    monkeypatch.setattr(OpenAICompatibleTranscriber, "PART_SECONDS", 2)
    sent = []

    class Client:
        def transcribe(self, path, _language):
            with wave.open(str(path), "rb") as part:
                sent.append(part.getnframes())
            return f"part {len(sent)}"

    loud, silent = [5000, -5000] * 16000, [0] * 32000
    call = write_wav(tmp_path / "call.wav", loud + silent + loud[:16000])
    segments = OpenAICompatibleTranscriber("https://example.com", client=Client()).transcribe_file(call, "You")
    assert sent == [32000, 16000]  # The silent middle part is never uploaded.
    assert [(s.start, s.end, s.text) for s in segments] == [(0, 2, "part 1"), (4, 5, "part 2")]


@pytest.mark.parametrize("tag,ok", [("v0.1.4", True), ("v9.9.9", False), ("", True)])
def test_release_tag_must_match_the_packaged_version(monkeypatch, tag, ok):
    folder = Path(__file__).resolve().parents[1] / "packaging"
    monkeypatch.syspath_prepend(str(folder))
    spec = importlib.util.spec_from_file_location("callscribe_build", folder / "build.py")
    build = importlib.util.module_from_spec(spec)
    spec.loader.exec_module(build)
    monkeypatch.setattr(build, "source_version", lambda: "0.1.4")
    monkeypatch.setenv("CALLSCRIBE_APP_VERSION", tag)
    if ok:
        build.check_release_version()
    else:
        with pytest.raises(SystemExit, match="9.9.9"):
            build.check_release_version()


@pytest.mark.skipif(sys.platform != "darwin", reason="Uses AppKit")
def test_dock_click_reopens_the_hidden_window():
    pytest.importorskip("webview.platforms.cocoa")
    from webview.platforms.cocoa import BrowserView
    from callscribe.tray import show_on_dock_click

    opened = []
    show_on_dock_click(types.SimpleNamespace(open_window=lambda: opened.append(True)))
    delegate = BrowserView.AppDelegate.alloc().init()
    assert delegate.respondsToSelector_("applicationShouldHandleReopen:hasVisibleWindows:")
    assert delegate.applicationShouldHandleReopen_hasVisibleWindows_(None, False)
    assert opened == [True]
