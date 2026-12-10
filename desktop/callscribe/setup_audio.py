"""Explicit, temporary setup captures. Never create a call note."""

from array import array
import math
from pathlib import Path
import platform
import threading
import wave

from .audio import (_SoundcardLoopbackCapture, _SoundDeviceCapture, _WavSink,
                    _MacSystemCapture, _WindowsCapture, choose_mic_device, _level, mac_capture_modes)
from .config import Config


def request_microphone(config: Config, cancel: threading.Event, on_level=None) -> None:
    class Discard:
        def write(self, _data): pass
    callback = lambda data: on_level(_level(data)) if on_level else None
    capture = (_WindowsCapture(Discard(), config.sample_rate, microphone=True, on_audio=callback)
               if platform.system() == "Windows" and config.mic_device is None else
               _SoundDeviceCapture(Discard(), choose_mic_device(config.mic_device), config.sample_rate, callback))
    try:
        capture.start()
        cancel.wait(8)
    finally:
        capture.stop()


def test_system_audio(config: Config, directory: Path, cancel: threading.Event) -> bool:
    import numpy as np
    import sounddevice as sd

    path = directory / "them.wav"
    sink = _WavSink(path, config.sample_rate)
    capture = (_MacSystemCapture(sink, "CallScribe setup", config.sample_rate, config.system_device)
               if platform.system() == "Darwin" and mac_capture_modes() else
               _SoundcardLoopbackCapture(sink, config.sample_rate) if platform.system() == "Windows" and config.system_device is None
               else _SoundDeviceCapture(sink, config.system_device if config.system_device is not None else "BlackHole 2ch", config.sample_rate))
    try:
        capture.start()
        if cancel.wait(0.2):
            return False
        tone = array("h", (int(4000 * math.sin(2 * math.pi * frequency * i / config.sample_rate))
                           for frequency in (660, 880) for i in range(int(config.sample_rate * 0.4))))
        sd.play(np.frombuffer(tone, dtype=np.int16), samplerate=config.sample_rate, blocking=True)
        cancel.wait(0.4)
    finally:
        try:
            capture.stop()
        finally:
            sink.close()
    if cancel.is_set():
        return False
    with wave.open(str(path), "rb") as source:
        samples = np.frombuffer(source.readframes(source.getnframes()), dtype=np.int16).astype(float) / 32768
    if len(samples) < config.sample_rate // 4 or np.sqrt(np.mean(samples ** 2)) < 0.003:
        return False
    spectrum = abs(np.fft.rfft(samples)) ** 2
    frequencies = np.fft.rfftfreq(len(samples), 1 / config.sample_rate)
    energy = max(float(spectrum.sum()), 1e-12)
    # Recognize both generated frequencies, not arbitrary mic/background sound.
    return all(float(spectrum[abs(frequencies - hz) < 20].sum()) / energy > 0.08 for hz in (660, 880))
