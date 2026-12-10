from array import array
from types import SimpleNamespace
import io
import sys
import threading
import wave

import pytest

from callscribe.transcription import WhisperTranscriber
from callscribe import audio


def audio_file(path, amplitude=0):
    with wave.open(str(path), "wb") as output:
        output.setnchannels(1)
        output.setsampwidth(2)
        output.setframerate(16000)
        output.writeframes(array("h", [amplitude, -amplitude] * 16000).tobytes())
    return path


def test_silent_recording_never_becomes_hallucinated_english(tmp_path):
    class Model:
        def transcribe(self, *args, **kwargs):
            return iter([SimpleNamespace(start=0, end=1, text="The phone is in the phone")]), SimpleNamespace()

    assert WhisperTranscriber(model=Model()).transcribe_file(audio_file(tmp_path / "silent.wav")) == []


def test_whisper_uses_vad_and_transcribes_without_context_hallucinations(tmp_path):
    class Model:
        def transcribe(self, path, **kwargs):
            assert kwargs["vad_filter"] is True
            assert kwargs["condition_on_previous_text"] is False
            assert kwargs["task"] == "transcribe"
            assert kwargs["no_speech_threshold"] <= 0.6
            assert kwargs["log_prob_threshold"] >= -1.0
            return iter([SimpleNamespace(start=0, end=1, text="haan", no_speech_prob=0.1, avg_logprob=-0.1)]), SimpleNamespace()

    result = WhisperTranscriber(model=Model()).transcribe_file(audio_file(tmp_path / "speech.wav", 4000))
    assert result[0].text == "haan"


def test_uncertain_language_uses_configured_hindi_and_filters_no_speech(tmp_path):
    calls = []
    class Model:
        def transcribe(self, path, **kwargs):
            calls.append(kwargs)
            if len(calls) == 1:
                return iter([]), SimpleNamespace(language="en", language_probability=0.2)
            return iter([SimpleNamespace(start=0, end=1, text="hallucination", no_speech_prob=0.9),
                         SimpleNamespace(start=1, end=2, text="नमस्ते", no_speech_prob=0.1)]), SimpleNamespace()
    result = WhisperTranscriber(model=Model(), language="hi").transcribe_file(audio_file(tmp_path / "quiet.wav", 100))
    assert [segment.text for segment in result] == ["नमस्ते"]
    assert len(calls) == 2 and all(call["language"] == "hi" and call["task"] == "transcribe" for call in calls)


def test_quiet_speech_normalization_limits_gain_and_keeps_original(tmp_path):
    from callscribe.transcription import prepared_audio, wav_level
    path = audio_file(tmp_path / "quiet.wav", 100)
    original = path.read_bytes()
    with prepared_audio(path) as (normalized, level):
        assert normalized != path
        assert wav_level(normalized).peak <= level.peak * 10.01
        assert wav_level(normalized).peak > level.peak * 9.9
    assert not normalized.exists() and path.read_bytes() == original


def test_bluetooth_default_prefers_builtin_but_explicit_choice_wins(monkeypatch):
    monkeypatch.setattr(audio.platform, "system", lambda: "Darwin")
    monkeypatch.setitem(sys.modules, "sounddevice", SimpleNamespace(default=SimpleNamespace(device=[4, 2])))
    devices = [{"id": 4, "name": "realme Buds T310", "bluetooth": True},
               {"id": 2, "name": "MacBook Pro Microphone", "bluetooth": False}]
    assert audio.choose_mic_device(None, devices) == 2
    assert audio.choose_mic_device(4, devices) == 4
    assert audio.is_bluetooth_device({"name": "Custom name", "transport": "blue"})


def test_native_mic_reopens_on_device_and_rate_change_even_with_speech(monkeypatch):
    monkeypatch.setattr(audio, "_mac_native_inputs", lambda: {})
    state = {"device": 0, "rate": 48000}
    streams, pcm = [], []
    class Stream:
        def __init__(self, **kwargs): self.kwargs = kwargs; self.closed = False; streams.append(self)
        def start(self): pass
        def stop(self): pass
        def close(self): self.closed = True
    sd = SimpleNamespace(default=SimpleNamespace(device=[0, 1]), RawInputStream=Stream,
                         query_devices=lambda *_: {"name": "Buds", "default_samplerate": state["rate"], "max_input_channels": 1})
    monkeypatch.setitem(sys.modules, "sounddevice", sd)
    capture = audio._SoundDeviceCapture(SimpleNamespace(write=pcm.append), None, 16000)
    capture._open()
    state["rate"] = 16000; sd.default.device = [3, 1]
    capture._check_device()
    assert streams[0].closed and streams[-1].kwargs["device"] == 3
    assert streams[-1].kwargs["samplerate"] == 16000 and capture.reopen_count == 1
    capture._callback(array("h", [1000] * 160).tobytes(), 160, None, None)
    assert len(pcm[-1]) == 320
    capture.stop()


def test_digital_silence_reopens_before_warning_and_note_retains_it(tmp_path, monkeypatch, caplog):
    now = [0.0]
    monkeypatch.setattr(audio.time, "monotonic", lambda: now[0])
    monkeypatch.setattr(audio.platform, "system", lambda: "Linux")
    class Stream:
        def __init__(self, **kwargs): pass
        def start(self): pass
        def stop(self): pass
        def close(self): pass
    monkeypatch.setitem(sys.modules, "sounddevice", SimpleNamespace(default=SimpleNamespace(device=[0, 1]), RawInputStream=Stream,
        query_devices=lambda *_: {"name": "Buds", "default_samplerate": 16000, "max_input_channels": 1}))
    warnings = []
    recorder = audio.AudioRecorder(tmp_path, clock=lambda: now[0], on_warning=warnings.append)
    recorder.files = audio.RecordingFiles(tmp_path / "you.wav", tmp_path / "them.wav", tmp_path / "mixed.wav")
    recorder.started_at = 0; recorder._running = True
    capture = audio._SoundDeviceCapture(SimpleNamespace(write=lambda _: None), None, 16000, recorder._you_audio)
    recorder._captures = [capture]; capture._open()
    now[0] = 3.1; capture._check_device()
    assert capture.reopen_count == 1 and not warnings
    now[0] = 5.2; recorder._you_audio(b"\0" * 1024)
    assert warnings == [audio.MIC_SILENCE_WARNING]
    assert recorder.files.warning == audio.MIC_SILENCE_WARNING and "Mic is silent" in caplog.text
    recorder._you_audio(b"\0" * 1024)
    assert len(warnings) == 1
    capture.stop()


@pytest.mark.parametrize("version,modes", [("12.7", ()), ("13.0", ("screencapturekit",)),
    ("14.3", ("screencapturekit",)), ("14.4", ("process-tap", "screencapturekit")), ("15", ("process-tap", "screencapturekit"))])
def test_mac_capture_fallback_uses_supported_apis(version, modes):
    assert audio.mac_capture_modes(version) == modes


def test_mac_helper_startup_failure_really_activates_sckit_fallback(monkeypatch):
    opened = []
    class Helper:
        def __init__(self, sink, app, rate, mode, on_audio=None): self.mode = mode
        def start(self):
            opened.append(self.mode)
            if self.mode == "process-tap": raise RuntimeError("Permission denied")
        def stop(self): pass
        healthy = True
    monkeypatch.setattr(audio, "_MacHelperCapture", Helper)
    monkeypatch.setattr(audio, "mac_capture_modes", lambda: ("process-tap", "screencapturekit"))
    capture = audio._MacSystemCapture(SimpleNamespace(write=lambda _: None), "WhatsApp", 16000, None)
    try:
        capture.start()
        assert opened == ["process-tap", "screencapturekit"]
    finally: capture.stop()


def test_helper_does_not_claim_success_when_child_exits(monkeypatch, tmp_path):
    helper = tmp_path / "helper"; helper.write_bytes(b"test"); helper.chmod(0o755)
    class Process:
        def __init__(self, *args, **kwargs):
            self.stdin = io.BytesIO(); self.stdout = io.BytesIO(); self.stderr = io.BytesIO(b"ERROR capture-unavailable\n")
        def poll(self): return 2
        def terminate(self): pass
        def wait(self, **kwargs): return 2
    monkeypatch.setattr(audio._MacHelperCapture, "helper_path", staticmethod(lambda: helper))
    monkeypatch.setattr(audio.subprocess, "Popen", Process)
    capture = audio._MacHelperCapture(SimpleNamespace(write=lambda _: None), "WhatsApp", 16000)
    with pytest.raises(RuntimeError, match="permissions"):
        capture.start()
    assert capture.process is None


def test_windows_process_loopback_falls_back_and_endpoint_follows_bluetooth(monkeypatch):
    from callscribe import windows_audio
    opened, closed, data = [], [], []
    received = threading.Event()
    class Stream:
        def __init__(self, *, pid=None, microphone=False):
            opened.append((pid, microphone))
            if pid: raise OSError("unsupported activation")
            self.index = len(opened)
        def device_changed(self): return self.index == 2
        def read(self): received.set(); return b"\1\0" * 16
        def close(self): closed.append(self.index)
    monkeypatch.setattr(windows_audio, "call_process_id", lambda _: 123)
    monkeypatch.setattr(windows_audio, "WasapiStream", Stream)
    capture = audio._WindowsCapture(SimpleNamespace(write=data.append), 16000, "WhatsApp")
    try:
        capture.start()
        assert received.wait(2)
    finally: capture.stop()
    assert opened[:3] == [(123, False), (None, False), (None, False)]
    assert 2 in closed and data


def test_windows_microphone_uses_communications_capture(monkeypatch):
    from callscribe import windows_audio
    opened = []
    class Stream:
        def __init__(self, **kwargs): opened.append(kwargs)
        def device_changed(self): return False
        def read(self): return b""
        def close(self): pass
    monkeypatch.setattr(windows_audio, "WasapiStream", Stream)
    capture = audio._WindowsCapture(SimpleNamespace(write=lambda _: None), 16000, microphone=True)
    try: capture.start()
    finally: capture.stop()
    assert opened == [{"pid": None, "microphone": True}]


def test_mac15_bluetooth_tries_sckit_mic_after_native_reopen(monkeypatch):
    monkeypatch.setattr(audio, "_mac_native_inputs", lambda: {})
    now = [10.0]
    monkeypatch.setattr(audio.time, "monotonic", lambda: now[0])
    monkeypatch.setattr(audio.platform, "system", lambda: "Darwin")
    monkeypatch.setattr(audio.platform, "mac_ver", lambda: ("15.0", (), ""))
    class Stream:
        def __init__(self, **kwargs): pass
        def start(self): pass
        def stop(self): pass
        def close(self): pass
    monkeypatch.setitem(sys.modules, "sounddevice", SimpleNamespace(default=SimpleNamespace(device=[4, 1]), RawInputStream=Stream,
        query_devices=lambda *_: {"name": "Buds", "default_samplerate": 16000, "max_input_channels": 1}))
    modes = []
    class Helper:
        def __init__(self, sink, app, rate, mode, on_audio, **kwargs):
            modes.append(mode); self.on_audio = on_audio
        def start(self): self.on_audio(array("h", [2000] * 160).tobytes())
        def stop(self): pass
    monkeypatch.setattr(audio, "_MacHelperCapture", Helper)
    capture = audio._SoundDeviceCapture(SimpleNamespace(write=lambda _: None), 4, 16000)
    capture._open()
    now[0] = 13.1; capture._check_device()
    assert capture.reopen_count == 1 and modes == [] and capture.recovering
    now[0] = 16.2; capture._check_device()
    assert modes == ["microphone"] and capture._ever_signal
    capture.stop()


def test_late_system_capture_keeps_call_timestamps(tmp_path):
    now = [0.0]
    sink = audio._WavSink(tmp_path / "them.wav", 16000, started_at=0, clock=lambda: now[0])
    now[0] = 2.1
    sink.write(array("h", [2000] * 1600).tobytes())
    sink.close()
    with wave.open(str(tmp_path / "them.wav")) as result:
        assert result.getnframes() == 33600
        assert set(result.readframes(32000)) == {0}
        assert any(result.readframes(1600))


def test_live_coreaudio_rate_overrides_portaudio_cache(monkeypatch):
    calls = []
    class Stream:
        def __init__(self, **kwargs): calls.append(kwargs)
        def start(self): pass
        def stop(self): pass
        def close(self): pass
    monkeypatch.setitem(sys.modules, "sounddevice", SimpleNamespace(RawInputStream=Stream,
        query_devices=lambda *_: {"name": "Custom headset", "default_samplerate": 48000, "max_input_channels": 1}))
    monkeypatch.setattr(audio, "_mac_native_inputs", lambda: {"Custom headset": {"id": 42, "rate": 16000, "default": True, "transport": "bluetooth"}})
    capture = audio._SoundDeviceCapture(SimpleNamespace(write=lambda _: None), 2, 16000)
    capture._open()
    assert calls[-1]["samplerate"] == 16000 and capture._bluetooth
    capture.stop()


def test_stopping_during_mic_fallback_does_not_leave_helper_running(monkeypatch):
    now = [10.0]
    monkeypatch.setattr(audio.time, "monotonic", lambda: now[0])
    monkeypatch.setattr(audio.platform, "system", lambda: "Darwin")
    monkeypatch.setattr(audio.platform, "mac_ver", lambda: ("15.0", (), ""))
    monkeypatch.setattr(audio, "_mac_native_inputs", lambda: {})
    class Stream:
        def __init__(self, **kwargs): pass
        def start(self): pass
        def stop(self): pass
        def close(self): pass
    monkeypatch.setitem(sys.modules, "sounddevice", SimpleNamespace(RawInputStream=Stream,
        query_devices=lambda *_: {"name": "Buds", "default_samplerate": 16000, "max_input_channels": 1}))
    entered, released = threading.Event(), threading.Event()
    stopped = []
    class Helper:
        def __init__(self, *args, **kwargs): pass
        def start(self): entered.set(); assert released.wait(2)
        def stop(self): stopped.append(True); released.set()
    monkeypatch.setattr(audio, "_MacHelperCapture", Helper)
    capture = audio._SoundDeviceCapture(SimpleNamespace(write=lambda _: None), 4, 16000)
    capture._open(); capture.reopen_count = 1; now[0] = 16.0
    worker = threading.Thread(target=capture._check_device, daemon=True)
    capture._monitor = worker; worker.start()
    assert entered.wait(2)
    capture.stop()
    assert stopped and not worker.is_alive() and capture._fallback is None
