"""Two-channel 16 kHz WAV capture.

Audio libraries are optional.  Importing this module and running the rest of
CallScribe does not touch a microphone; ``AudioRecorder.start`` gives a clear
installation error if an audio backend has not been installed.
"""

from __future__ import annotations

from array import array
from dataclasses import dataclass
from datetime import datetime
import os
from pathlib import Path
import platform
import threading
import time
import wave
from typing import Any, Callable


AUDIO_EXTENSIONS = {".m4a", ".mp3", ".wav", ".ogg", ".amr", ".aac"}


@dataclass(frozen=True, slots=True)
class RecordingFiles:
    you: Path
    them: Path
    mixed: Path


class _WavSink:
    def __init__(self, path: Path, sample_rate: int) -> None:
        self.path = path
        self._wave = wave.open(str(path), "wb")
        self._wave.setnchannels(1)
        self._wave.setsampwidth(2)
        self._wave.setframerate(sample_rate)
        self._lock = threading.Lock()
        self._closed = False

    def write(self, data: bytes) -> None:
        if not data:
            return
        with self._lock:
            if not self._closed:
                self._wave.writeframesraw(data)

    def close(self) -> None:
        with self._lock:
            if not self._closed:
                self._wave.close()
                self._closed = True


def _has_signal(data: bytes) -> bool:
    if len(data) < 2:
        return False
    samples = array("h")
    samples.frombytes(data[: len(data) - (len(data) % 2)])
    return any(abs(value) > 250 for value in samples)


def _level(data: bytes) -> float:
    samples = array("h")
    samples.frombytes(data[: len(data) - len(data) % 2])
    if not samples:
        return 0.0
    return min(1.0, (sum(value * value for value in samples) / len(samples)) ** 0.5 / 32768)


def mix_mono_wavs(you_path: Path, them_path: Path, mixed_path: Path, sample_rate: int = 16000) -> None:
    """Create a mono mix while retaining the original channel files."""

    with wave.open(str(you_path), "rb") as you, wave.open(str(them_path), "rb") as them:
        if you.getsampwidth() != 2 or them.getsampwidth() != 2:
            raise ValueError("CallScribe expects 16-bit PCM WAV files")
        with wave.open(str(mixed_path), "wb") as mixed:
            mixed.setnchannels(1)
            mixed.setsampwidth(2)
            mixed.setframerate(sample_rate)
            while True:
                a = you.readframes(4096)
                b = them.readframes(4096)
                if not a and not b:
                    break
                aa = array("h")
                bb = array("h")
                aa.frombytes(a[: len(a) - (len(a) % 2)])
                bb.frombytes(b[: len(b) - (len(b) % 2)])
                size = max(len(aa), len(bb))
                out = array("h")
                for index in range(size):
                    x = aa[index] if index < len(aa) else 0
                    y = bb[index] if index < len(bb) else 0
                    out.append(max(-32768, min(32767, (x + y) // 2)))
                mixed.writeframes(out.tobytes())


class _SoundDeviceCapture:
    def __init__(self, sink: _WavSink, device: str | int | None, sample_rate: int, on_audio: Callable[[bytes], None] | None = None) -> None:
        self.sink = sink
        self.device = device
        self.sample_rate = sample_rate
        self.on_audio = on_audio
        self.stream: Any = None

    def start(self) -> None:
        try:
            import sounddevice as sd
        except ImportError as exc:
            raise RuntimeError("Install audio dependencies with: pip install 'callscribe[audio]'") from exc

        def callback(indata: Any, _frames: int, _time: Any, _status: Any) -> None:
            data = bytes(indata)
            self.sink.write(data)
            if self.on_audio:
                self.on_audio(data)

        self.stream = sd.RawInputStream(
            samplerate=self.sample_rate,
            blocksize=1024,
            device=self.device,
            channels=1,
            dtype="int16",
            callback=callback,
        )
        self.stream.start()

    def stop(self) -> None:
        if self.stream is not None:
            self.stream.stop()
            self.stream.close()
            self.stream = None


class _SoundcardLoopbackCapture:
    """Windows speaker loopback through the optional soundcard package."""

    def __init__(self, sink: _WavSink, sample_rate: int, on_audio: Callable[[bytes], None] | None = None) -> None:
        self.sink = sink
        self.sample_rate = sample_rate
        self.on_audio = on_audio
        self.stop_event = threading.Event()
        self.thread: threading.Thread | None = None
        self.recorder: Any = None

    def start(self) -> None:
        try:
            import soundcard as sc
        except ImportError as exc:
            raise RuntimeError("Install audio dependencies with: pip install 'callscribe[audio]'") from exc
        speaker = sc.default_speaker()
        loopback = sc.get_microphone(id=speaker.id, include_loopback=True)
        self.recorder = loopback.recorder(samplerate=self.sample_rate, channels=1, blocksize=1024)
        self.recorder.__enter__()

        def capture() -> None:
            while not self.stop_event.is_set():
                data = self.recorder.record(numframes=1024)
                # soundcard returns a numpy float array in [-1, 1].
                pcm = (data.clip(-1, 1) * 32767).astype("int16").tobytes()
                self.sink.write(pcm)
                if self.on_audio:
                    self.on_audio(pcm)

        self.thread = threading.Thread(target=capture, name="callscribe-loopback", daemon=True)
        self.thread.start()

    def stop(self) -> None:
        self.stop_event.set()
        if self.thread:
            self.thread.join(timeout=2)
        if self.recorder is not None:
            self.recorder.__exit__(None, None, None)
            self.recorder = None


class AudioRecorder:
    """Record ``You``, ``Them`` and a mixed WAV file."""

    def __init__(
        self,
        output_dir: str | os.PathLike[str],
        sample_rate: int = 16000,
        mic_device: str | int | None = None,
        system_device: str | int | None = None,
        clock: Callable[[], float] = time.monotonic,
    ) -> None:
        self.output_dir = Path(output_dir).expanduser()
        self.sample_rate = sample_rate
        self.mic_device = mic_device
        self.system_device = system_device
        self.clock = clock
        self.files: RecordingFiles | None = None
        self.started_at: float | None = None
        self.last_them_audio: float | None = None
        self._sinks: tuple[_WavSink, _WavSink] | None = None
        self._captures: list[Any] = []
        self._running = False
        self._levels: dict[str, tuple[float, float]] = {}

    @property
    def levels(self) -> dict[str, float]:
        now = self.clock()
        return {
            key: round(value[0], 4) if self._running and now - value[1] < 0.5 else 0.0
            for key in ("you", "them")
            for value in [self._levels.get(key, (0.0, 0.0))]
        }

    @property
    def is_recording(self) -> bool:
        return self._running

    def _system_input(self) -> str | int | None:
        if self.system_device is not None:
            return self.system_device
        if platform.system() == "Darwin":
            return "BlackHole 2ch"
        return None

    def start(self, app_name: str = "Call") -> RecordingFiles:
        if self._running:
            raise RuntimeError("recording is already running")
        stamp = datetime.now().strftime("%Y-%m-%d_%H-%M-%S")
        safe_name = "".join(char if char.isalnum() or char in "-_" else "_" for char in app_name).strip("_") or "Call"
        self.output_dir.mkdir(parents=True, exist_ok=True)
        files = RecordingFiles(
            self.output_dir / f"{stamp}_{safe_name}_you.wav",
            self.output_dir / f"{stamp}_{safe_name}_them.wav",
            self.output_dir / f"{stamp}_{safe_name}_mixed.wav",
        )
        you_sink = _WavSink(files.you, self.sample_rate)
        them_sink = _WavSink(files.them, self.sample_rate)
        self._sinks = (you_sink, them_sink)
        self.files = files
        self.started_at = self.clock()
        self.last_them_audio = self.started_at
        self._running = True
        self._levels.clear()
        try:
            mic = _SoundDeviceCapture(you_sink, self.mic_device, self.sample_rate, on_audio=self._you_audio)
            if platform.system() == "Windows" and self._system_input() is None:
                them = _SoundcardLoopbackCapture(
                    them_sink,
                    self.sample_rate,
                    on_audio=self._them_audio,
                )
            else:
                them = _SoundDeviceCapture(
                    them_sink,
                    self._system_input(),
                    self.sample_rate,
                    on_audio=self._them_audio,
                )
            self._captures.append(mic)
            mic.start()
            self._captures.append(them)
            them.start()
        except Exception:
            self._running = False
            for capture in reversed(self._captures):
                try:
                    capture.stop()
                except Exception:
                    pass
            you_sink.close()
            them_sink.close()
            self._captures = []
            self.started_at = None
            raise
        return files

    def _you_audio(self, data: bytes) -> None:
        self._levels["you"] = (_level(data), self.clock())

    def _them_audio(self, data: bytes) -> None:
        self._levels["them"] = (_level(data), self.clock())
        if _has_signal(data):
            self.last_them_audio = self.clock()

    def them_silent_for(self, seconds: float) -> bool:
        return self.last_them_audio is not None and self.clock() - self.last_them_audio >= seconds

    def stop(self) -> RecordingFiles | None:
        if not self._running:
            return None
        for capture in reversed(self._captures):
            try:
                capture.stop()
            except Exception:
                pass
        self._captures = []
        if self._sinks:
            self._sinks[0].close()
            self._sinks[1].close()
        self._running = False
        if self.files:
            mix_mono_wavs(self.files.you, self.files.them, self.files.mixed, self.sample_rate)
        return self.files


__all__ = ["AudioRecorder", "RecordingFiles", "mix_mono_wavs"]
