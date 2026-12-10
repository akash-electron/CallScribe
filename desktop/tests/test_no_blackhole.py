import logging
import ctypes
from types import SimpleNamespace

import pytest

from callscribe import audio
from callscribe.audio import AudioRecorder
from callscribe.detection import AutoDetector
from callscribe.config import Config


def test_recorder_keeps_mic_when_system_audio_cannot_open(tmp_path, monkeypatch):
    monkeypatch.setattr(audio.platform, "system", lambda: "Darwin")
    monkeypatch.setattr(audio, "mac_capture_modes", lambda: ())

    class FakeCapture:
        def __init__(self, sink, device, sample_rate, on_audio=None):
            self.device = device
            self.started = False

        def start(self):
            if self.device == "BlackHole 2ch":
                raise OSError("device not found")
            self.started = True

        def stop(self):
            self.started = False

    monkeypatch.setattr(audio, "_SoundDeviceCapture", FakeCapture)
    recorder = AudioRecorder(tmp_path)

    files = recorder.start("WhatsApp")

    assert recorder.is_recording
    assert files.mic_only is True
    assert files.warning == "mic only: other side not captured (BlackHole missing)"
    assert recorder.recording_warning == files.warning
    assert len(recorder._captures) == 1
    recorder.stop()
    assert files.mixed.exists()


def test_auto_detector_reports_start_errors_and_keeps_polling(caplog):
    errors = []
    detector = AutoDetector(
        lambda: True,
        lambda: None,
        active_fn=lambda: True,
        on_error=lambda operation, error: errors.append((operation, str(error))),
    )

    def fail_start():
        raise RuntimeError("BlackHole missing")

    detector.on_start = fail_start
    with caplog.at_level(logging.ERROR):
        assert detector.tick() is False
        assert detector.tick() is False

    assert errors == [("start", "BlackHole missing"), ("start", "BlackHole missing")]
    assert "Auto-detect start failed" in caplog.text


def test_mic_only_pipeline_preserves_you_label_and_warning(tmp_path):
    from callscribe.audio import RecordingFiles
    from callscribe.processing import CallProcessor
    from callscribe.transcription import Segment
    from callscribe.notes import read_metadata
    from test_window_api import wav

    class Transcriber:
        def transcribe_channels(self, you, them):
            assert you.exists()
            assert them is None  # Never transcribe a missing/empty remote channel.
            return [Segment(0, 1, "hello", "You")]

    class Summarizer:
        def generate(self, text):
            assert text == "[00:00] You: hello"
            return SimpleNamespace(text="## Short summary\nhello", ready=True, error=None)

    warning = "mic only: other side not captured (BlackHole missing)"
    files = RecordingFiles(wav(tmp_path / "you.wav"), tmp_path / "absent.wav",
                           wav(tmp_path / "mixed.wav"), True, warning)
    processor = CallProcessor(Config(call_notes_dir=tmp_path), Transcriber(), Summarizer(), notify_fn=lambda *_: None)
    result = processor.process_channels(files)
    assert "You: hello" in result.markdown_path.read_text()
    assert warning in result.markdown_path.read_text()
    assert read_metadata(result.markdown_path)["recording_warning"] == warning
    processor.resummarize(result.markdown_path)
    assert warning in result.markdown_path.read_text()


def test_mic_failure_still_fails_and_releases_resources(tmp_path, monkeypatch):
    captures = []

    class BrokenMic:
        def __init__(self, *args, **kwargs):
            captures.append(self)
            self.stopped = False
        def start(self):
            raise OSError("microphone permission denied")
        def stop(self):
            self.stopped = True

    monkeypatch.setattr(audio, "_SoundDeviceCapture", BrokenMic)
    # An explicit device selects SoundDevice on Windows too.
    recorder = AudioRecorder(tmp_path, mic_device=0)
    with pytest.raises(OSError, match="permission denied"):
        recorder.start()
    assert not recorder.is_recording
    assert len(captures) == 1 and captures[0].stopped
    assert recorder._captures == []
    assert recorder.started_at is None
    assert all(sink._closed and sink._file.closed for sink in recorder._sinks)


def test_windows_mic_failure_still_fails_and_releases_resources(tmp_path, monkeypatch):
    from callscribe import windows_audio

    captures = []
    opened = []
    stop = audio._WindowsCapture.stop

    def stop_capture(capture):
        stop(capture)
        captures.append(capture)

    def denied_stream(**kwargs):
        opened.append(kwargs)
        raise OSError("microphone permission denied")

    monkeypatch.setattr(audio.platform, "system", lambda: "Windows")
    monkeypatch.setattr(windows_audio, "WasapiStream", denied_stream)
    monkeypatch.setattr(audio._WindowsCapture, "stop", stop_capture)
    recorder = AudioRecorder(tmp_path)
    with pytest.raises(OSError, match=r"Could not open WASAPI capture\. Check Windows microphone access\."):
        recorder.start()
    assert opened == [{"pid": None, "microphone": True}]
    assert not recorder.is_recording
    assert recorder._captures == []
    assert recorder.started_at is None
    assert captures and all(capture._stop.is_set() and not capture.thread.is_alive() for capture in captures)
    assert all(sink._closed and sink._file.closed for sink in recorder._sinks)


def test_detector_reports_stop_errors_without_losing_retry(caplog):
    errors = []
    active = [True]
    def fail_stop():
        raise OSError("stop failed")
    detector = AutoDetector(lambda: None, fail_stop, active_fn=lambda: active[0],
                            on_error=lambda operation, error: errors.append(operation))
    assert detector.tick()
    active[0] = False
    with caplog.at_level(logging.ERROR):
        assert detector.tick()
    assert errors == ["stop"]
    assert "Auto-detect stop failed" in caplog.text
    detector.on_stop = lambda: None
    assert not detector.tick()


def test_detection_errors_reach_rotating_log_and_rate_limited_notifications(tmp_path, monkeypatch):
    from callscribe.tray import TrayApp
    from callscribe import tray
    messages = []
    monkeypatch.setattr(tray, "notify", lambda *args: messages.append(args))
    app = TrayApp(Config(call_notes_dir=tmp_path, server_host="127.0.0.1", server_port=0))
    try:
        def fail():
            raise OSError("input unavailable")
        detector = AutoDetector(fail, lambda: None, active_fn=lambda: True, on_error=app._detection_error)
        detector.tick()
        detector.tick()
        assert len(messages) == 1
        assert "Allow microphone access" in app.last_event
        assert "input unavailable" not in app.http_server.status()["error"]
        assert (tmp_path / "callscribe.log").read_text().count("Auto-detect start failed") == 2
    finally:
        app.shutdown()


def test_mac_checks_non_default_input_and_ignores_output_devices(monkeypatch):
    from callscribe import detection
    monkeypatch.setattr(detection.platform, "system", lambda: "Darwin")
    fourcc = lambda value: int.from_bytes(value.encode(), "big")
    queried = []

    class Function:
        def __init__(self, fn): self.fn = fn
        def __call__(self, *args): return self.fn(*args)

    def size(device, address, _a, _b, output):
        selector = ctypes.cast(address, ctypes.POINTER(ctypes.c_uint32))[0]
        output._obj.value = 12 if selector == fourcc("dev#") else (0 if device == 30 else 4)
        return 0

    def data(device, address, _a, _b, _size, output):
        selector = ctypes.cast(address, ctypes.POINTER(ctypes.c_uint32))[0]
        if selector == fourcc("dIn "):
            output._obj.value = 10
        elif selector == fourcc("dev#"):
            output[:] = [10, 30, 20]
        elif selector == fourcc("gone"):
            queried.append(device)
            output._obj.value = int(device == 20)
        else:
            pytest.fail(f"unexpected CoreAudio selector {selector}")
        return 0

    monkeypatch.setattr(detection.ctypes, "CDLL", lambda _: SimpleNamespace(
        AudioObjectGetPropertyData=Function(data), AudioObjectGetPropertyDataSize=Function(size)))
    assert detection.mac_default_input_running()
    assert queried == [10, 20]
