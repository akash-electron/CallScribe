"""Two-channel 16 kHz WAV capture.

Audio libraries are optional.  Importing this module and running the rest of
CallScribe does not touch a microphone; ``AudioRecorder.start`` gives a clear
installation error if an audio backend has not been installed.
"""

from __future__ import annotations

from array import array
from dataclasses import dataclass, replace
from datetime import datetime
import ctypes
import logging
import json
import os
from pathlib import Path
import platform
import subprocess
import sys
import threading
import time
import wave
from typing import Any, Callable

from .privacy import private_copy, private_dir, private_file


AUDIO_EXTENSIONS = {".m4a", ".mp3", ".wav", ".ogg", ".amr", ".aac"}
logger = logging.getLogger(__name__)
MIC_SILENCE_WARNING = ("Mic is silent: Bluetooth headset mics are often blocked during calls; "
                       "use the Mac microphone or wired earphones")


def is_bluetooth_device(device: Any) -> bool:
    if isinstance(device, dict) and device.get("transport") in {"bluetooth", "Bluetooth", "blue", "blea"}:
        return True
    name = str(device.get("name", device) if isinstance(device, dict) else device).casefold()
    return any(token in name for token in
               ("bluetooth", "airpods", "buds", "wireless", "headset", "hands-free", "hfp", "sco"))


def list_input_devices() -> list[dict[str, Any]]:
    try:
        import sounddevice as sd
        devices = sd.query_devices()
        native = _mac_native_inputs() if platform.system() == "Darwin" else {}
        transports = {name: item["transport"] for name, item in native.items()}
        return [{"id": index, "name": str(device.get("name", "Input")),
                 "sample_rate": float(device.get("default_samplerate") or 16000),
                 "bluetooth": is_bluetooth_device(device) or "bluetooth" in transports.get(str(device.get("name", "")), "").casefold()}
                for index, device in enumerate(devices)
                if device.get("max_input_channels", 0) > 0]
    except Exception:
        return []


def _mac_audio_transports() -> dict[str, str]:
    """PortAudio omits CoreAudio transport; supplement custom headset names."""
    try:
        result = subprocess.run(["/usr/sbin/system_profiler", "SPAudioDataType", "-json"],
                                capture_output=True, timeout=3, check=True)
        payload = json.loads(result.stdout)
        found = {}
        def walk(value):
            if isinstance(value, dict):
                if value.get("_name") and value.get("coreaudio_device_transport"):
                    found[str(value["_name"])] = str(value["coreaudio_device_transport"])
                for child in value.values(): walk(child)
            elif isinstance(value, list):
                for child in value: walk(child)
        walk(payload)
        return found
    except (OSError, ValueError, subprocess.SubprocessError):
        return {}


def _mac_native_inputs() -> dict[str, dict[str, Any]]:
    """Read live CoreAudio formats; PortAudio's cached info can predate HFP."""
    if platform.system() != "Darwin":
        return {}
    try:
        core = ctypes.CDLL("/System/Library/Frameworks/CoreAudio.framework/CoreAudio")
        cf = ctypes.CDLL("/System/Library/Frameworks/CoreFoundation.framework/CoreFoundation")
        class Address(ctypes.Structure):
            _fields_ = [("selector", ctypes.c_uint32), ("scope", ctypes.c_uint32), ("element", ctypes.c_uint32)]
        fourcc = lambda value: int.from_bytes(value.encode("ascii"), "big")
        get = core.AudioObjectGetPropertyData
        get.argtypes = [ctypes.c_uint32, ctypes.POINTER(Address), ctypes.c_uint32, ctypes.c_void_p,
                        ctypes.POINTER(ctypes.c_uint32), ctypes.c_void_p]
        get.restype = ctypes.c_int32
        size_of = core.AudioObjectGetPropertyDataSize
        size_of.argtypes = [ctypes.c_uint32, ctypes.POINTER(Address), ctypes.c_uint32, ctypes.c_void_p, ctypes.POINTER(ctypes.c_uint32)]
        size_of.restype = ctypes.c_int32
        def read(device, selector, output):
            address = Address(fourcc(selector), fourcc("glob"), 0)
            size = ctypes.c_uint32(ctypes.sizeof(output))
            return get(device, ctypes.byref(address), 0, None, ctypes.byref(size), ctypes.byref(output)) == 0
        address = Address(fourcc("dev#"), fourcc("glob"), 0)
        size = ctypes.c_uint32()
        if size_of(1, ctypes.byref(address), 0, None, ctypes.byref(size)) != 0 or not 0 < size.value <= 65536:
            return {}
        devices = (ctypes.c_uint32 * (size.value // 4))()
        if get(1, ctypes.byref(address), 0, None, ctypes.byref(size), devices) != 0:
            return {}
        default = ctypes.c_uint32()
        read(1, "dIn ", default)
        cf.CFStringGetCString.argtypes = [ctypes.c_void_p, ctypes.c_void_p, ctypes.c_long, ctypes.c_uint32]
        cf.CFStringGetCString.restype = ctypes.c_bool
        cf.CFRelease.argtypes = [ctypes.c_void_p]
        found = {}
        for device in devices:
            streams = Address(fourcc("stm#"), fourcc("inpt"), 0)
            size = ctypes.c_uint32()
            if size_of(device, ctypes.byref(streams), 0, None, ctypes.byref(size)) != 0 or not size.value:
                continue
            name, rate, transport = ctypes.c_void_p(), ctypes.c_double(), ctypes.c_uint32()
            if not read(device, "lnam", name) or not name.value:
                continue
            try:
                buffer = ctypes.create_string_buffer(4096)
                if not cf.CFStringGetCString(name, buffer, len(buffer), 0x08000100):
                    continue
                label = buffer.value.decode("utf-8")
            finally:
                cf.CFRelease(name)
            read(device, "nsrt", rate); read(device, "tran", transport)
            found[label] = {"id": int(device), "rate": rate.value, "default": int(device) == default.value,
                            "transport": "bluetooth" if transport.value in {fourcc("blue"), fourcc("blea")} else "other"}
        return found
    except (AttributeError, OSError, TypeError, ValueError):
        return {}


def choose_mic_device(configured: str | int | None, devices: list[dict[str, Any]] | None = None) -> str | int | None:
    """Use a built-in Mac input when a Bluetooth headset is the default input."""
    if configured is not None or platform.system() != "Darwin":
        return configured
    try:
        import sounddevice as sd
        default = sd.default.device
        default_input = default[0] if isinstance(default, (tuple, list)) else default
    except Exception:
        return None
    devices = devices if devices is not None else list_input_devices()
    selected = next((item for item in devices if item["id"] == default_input), None)
    if not selected or not selected["bluetooth"]:
        return None
    built_in = next((item for item in devices if not item["bluetooth"] and any(
        token in item["name"].casefold() for token in ("built-in", "internal", "macbook", "microphone"))), None)
    return built_in["id"] if built_in else None


def mac_capture_modes(version: str | None = None) -> tuple[str, ...]:
    try:
        parts = (version if version is not None else platform.mac_ver()[0]).split(".")
        release = tuple(int(part) for part in (parts + ["0"])[:2])
    except ValueError:
        release = (0, 0)
    return (("process-tap", "screencapturekit") if release >= (14, 4)
            else ("screencapturekit",) if release >= (13, 0) else ())


class _Resampler:
    """Average each output sample over its exact input span, carrying the phase across blocks.

    Rounding every 1024-frame block on its own drifts from the call clock: at
    48 kHz it lost 0.1%, which the sink filled with 250 ms of silence every
    few minutes.
    """

    def __init__(self, source_rate: int, target_rate: int) -> None:
        self.source_rate, self.target_rate = source_rate, target_rate
        self._phase = self._total = 0

    def process(self, data: bytes) -> bytes:
        source, target = self.source_rate, self.target_rate
        if source == target or not data:
            return data
        samples = array("h")
        samples.frombytes(data[:len(data) - len(data) % 2])
        if sys.byteorder != "little":
            samples.byteswap()
        converted = array("h")
        phase, total = self._phase, self._total
        for value in samples:
            left = target
            while phase + left >= source:
                width = source - phase
                converted.append((total + value * width) // source)
                left -= width
                phase = total = 0
            phase += left
            total += value * left
        self._phase, self._total = phase, total
        if sys.byteorder != "little":
            converted.byteswap()
        return converted.tobytes()


@dataclass(frozen=True, slots=True)
class RecordingFiles:
    you: Path
    them: Path
    mixed: Path
    mic_only: bool = False
    warning: str | None = None
    created_at: datetime | None = None


class _WavSink:
    def __init__(self, path: Path, sample_rate: int, *, started_at: float | None = None, clock=time.monotonic) -> None:
        self.path = path
        self._file = private_file(path)
        self._wave = wave.open(self._file, "wb")
        self._wave.setnchannels(1)
        self._wave.setsampwidth(2)
        self._wave.setframerate(sample_rate)
        self._lock = threading.Lock()
        self._closed = False
        self._sample_rate = sample_rate
        self._started_at, self._clock = started_at, clock
        self._frames = 0

    def write(self, data: bytes) -> None:
        if not data:
            return
        with self._lock:
            if not self._closed:
                if self._started_at is not None:
                    target = max(0, round((self._clock() - self._started_at) * self._sample_rate) - len(data) // 2)
                    # Keep both channels on the call clock across permission
                    # prompts and device reopens; never compress a capture gap.
                    missing = target - self._frames
                    if missing > self._sample_rate // 4:
                        while missing:
                            frames = min(missing, self._sample_rate)
                            self._wave.writeframesraw(b"\0" * (frames * 2))
                            missing -= frames
                            self._frames += frames
                self._wave.writeframesraw(data)
                self._frames += len(data) // 2

    def close(self) -> None:
        with self._lock:
            if not self._closed:
                self._wave.close()
                self._file.close()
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
        with private_file(mixed_path) as output, wave.open(output, "wb") as mixed:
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
        self._lock = threading.RLock()
        self._stop_event = threading.Event()
        self._monitor: threading.Thread | None = None
        self._opened_rate = sample_rate
        self._resampler = _Resampler(sample_rate, sample_rate)
        self._last_signal = time.monotonic()
        self.reopen_count = 0
        self.last_reopen_at: float | None = None
        self._opened_signature: tuple[Any, ...] | None = None
        self._opened_device: str | int | None = device
        self._fallback: Any = None
        self._pending_fallback: Any = None
        self._fallback_attempted = False
        self._last_attempt = 0.0
        self.on_silence: Callable[[], None] | None = None
        self._started = time.monotonic()
        self._ever_signal = False
        self._silence_reported = False
        self._bluetooth = False
        self._fallback_started: float | None = None
        self._recovery_in_progress = False

    @property
    def recovering(self) -> bool:
        return (self._recovery_in_progress or
                (self._bluetooth and platform.system() == "Darwin" and
                 int((platform.mac_ver()[0] or "0").split(".")[0]) >= 15 and not self._fallback_attempted) or
                (self._fallback_started is not None and time.monotonic() - self._fallback_started < 3))

    def _device_state(self) -> tuple[str | int | None, int, tuple[Any, ...]]:
        import sounddevice as sd
        device = self.device
        if device is None:
            default = sd.default.device
            device = default[0] if not isinstance(default, (str, int)) else default
        info = sd.query_devices(device, "input")
        rate = max(8000, int(round(float(info.get("default_samplerate") or self.sample_rate))))
        native = _mac_native_inputs()
        if self.device is None:
            current = next((name for name, item in native.items() if item["default"]), None)
            if current and current != info.get("name"):
                device = next((index for index, item in enumerate(sd.query_devices())
                               if item.get("name") == current and item.get("max_input_channels", 0)), device)
                info = sd.query_devices(device, "input")
        live = native.get(str(info.get("name")), {})
        if live.get("rate", 0) >= 8000:
            rate = round(live["rate"])
        return device, rate, (device, info.get("name"), rate, info.get("max_input_channels"), live.get("id"))

    def _callback(self, indata: Any, _frames: int, _time: Any, _status: Any) -> None:
        data = self._resampler.process(bytes(indata))
        if _level(data) >= 0.001:
            self._last_signal = time.monotonic()
            self._ever_signal = True
        self.sink.write(data)
        if self.on_audio:
            self.on_audio(data)

    def _open(self) -> None:
        import sounddevice as sd
        device, native_rate, signature = self._device_state()
        info = sd.query_devices(device, "input")
        self._bluetooth = is_bluetooth_device(info) or _mac_native_inputs().get(str(info.get("name")), {}).get("transport") == "bluetooth"
        self._opened_rate = native_rate
        self._resampler = _Resampler(native_rate, self.sample_rate)
        self._opened_device = device
        self.stream = sd.RawInputStream(
            samplerate=native_rate,
            blocksize=1024,
            device=device,
            channels=1,
            dtype="int16",
            callback=self._callback,
        )
        try:
            self.stream.start()
            self._opened_rate = native_rate
            self._opened_signature = signature
            self._last_signal = time.monotonic()
        except Exception:
            self.stream.close()
            self.stream = None
            raise

    def _reopen(self) -> None:
        with self._lock:
            if self._stop_event.is_set() or self._fallback:
                return
            old = self.stream
            try:
                if old:
                    old.stop()
            finally:
                if old:
                    old.close()
                self.stream = None
            self._open()
            self.reopen_count += 1
            self.last_reopen_at = time.monotonic()

    def _check_device(self) -> None:
        if self._fallback:
            return
        now = time.monotonic()
        if now - self._last_attempt < 0.5:
            return
        changed = self._device_state()[2] != self._opened_signature
        silent = now - self._last_signal >= 3
        if not changed and not silent and self.stream is not None:
            return
        # Only try SCKit's microphone after a native-rate reopen failed to
        # restore a Bluetooth mic, never for an ordinary pause in conversation.
        try:
            import sounddevice as sd
            info = sd.query_devices(self._opened_device, "input")
            bluetooth = self._bluetooth or is_bluetooth_device(info)
            if not bluetooth and platform.system() == "Darwin" and silent:
                bluetooth = "bluetooth" in _mac_audio_transports().get(str(info.get("name", "")), "").casefold()
            self._bluetooth = bluetooth
        except Exception:
            bluetooth = False
        if silent and bluetooth and self.reopen_count and not self._fallback_attempted and platform.system() == "Darwin":
            try:
                major = int((platform.mac_ver()[0] or "0").split(".")[0])
                if major >= 15:
                    self._fallback_attempted = True
                    self._recovery_in_progress = True
                    def fallback_audio(data):
                        if _level(data) >= 0.001:
                            self._ever_signal = True
                        if self.on_audio:
                            self.on_audio(data)
                    capture = _MacHelperCapture(self.sink, "Call", self.sample_rate, "microphone", fallback_audio, device_name=str(info.get("name", "")))
                    with self._lock:
                        if self._stop_event.is_set():
                            return
                        self._pending_fallback = capture
                    try:
                        capture.start()
                    finally:
                        self._recovery_in_progress = False
                        with self._lock:
                            self._pending_fallback = None
                    with self._lock:
                        if self._stop_event.is_set():
                            capture.stop()
                            return
                        if self.stream:
                            self.stream.stop()
                            self.stream.close()
                            self.stream = None
                        self._fallback = capture
                        self._fallback_started = time.monotonic()
                    return
            except Exception:
                logger.info("Microphone fallback unavailable; retrying native input")
        self._reopen()

    def _monitor_loop(self) -> None:
        while not self._stop_event.wait(0.5):
            try:
                # Also warn if a broken device never invokes its audio callback.
                if (not self._ever_signal and not self._silence_reported and self.reopen_count and not self.recovering
                        and time.monotonic() - self._started >= 5 and self.on_silence):
                    self._silence_reported = True
                    self.on_silence()
                self._check_device()
            except Exception:
                logger.warning("Audio input reopen failed; will retry after the Bluetooth device settles")
                self._last_attempt = time.monotonic()

    def start(self) -> None:
        try:
            import sounddevice as sd
        except ImportError as exc:
            raise RuntimeError("Install audio dependencies with: pip install 'callscribe[audio]'") from exc

        self._stop_event.clear()
        self._started = time.monotonic()
        self._open()
        self._monitor = threading.Thread(target=self._monitor_loop, name="callscribe-mic-monitor", daemon=True)
        self._monitor.start()

    def stop(self) -> None:
        self._stop_event.set()
        with self._lock:
            pending = self._pending_fallback
        if pending:
            pending.stop()
        if self._monitor:
            self._monitor.join(timeout=1)
            self._monitor = None
        with self._lock:
            if self._fallback:
                self._fallback.stop()
                self._fallback = None
            if self.stream is not None:
                try:
                    self.stream.stop()
                finally:
                    self.stream.close()
                    self.stream = None


class _MacHelperCapture:
    """Read the bundled Core Audio / ScreenCaptureKit helper's PCM pipe."""

    def __init__(self, sink: _WavSink, app_name: str, sample_rate: int, mode: str = "process-tap",
                 on_audio: Callable[[bytes], None] | None = None, *, device_name: str = "") -> None:
        self.sink = sink
        self.app_name = app_name
        self.sample_rate = sample_rate
        self.mode = mode
        self.on_audio = on_audio
        self.device_name = device_name
        self.process: subprocess.Popen[bytes] | None = None
        self.thread: threading.Thread | None = None
        self._ready = threading.Event()
        self._ended = threading.Event()
        self._error = False
        self._status_thread: threading.Thread | None = None
        self._stopping = threading.Event()

    @staticmethod
    def helper_path() -> Path | None:
        candidates: list[Path] = []
        if getattr(sys, "frozen", False):
            root = Path(sys._MEIPASS)
            candidates.extend((root / "callscribe-audiotap", root / "Resources" / "callscribe-audiotap"))
        candidates.extend((Path(__file__).parent.parent / "native" / "callscribe-audiotap",
                           Path(__file__).parent / "resources" / "callscribe-audiotap"))
        return next((path for path in candidates if path.is_file() and os.access(path, os.X_OK)), None)

    def start(self) -> None:
        if self._stopping.is_set():
            raise RuntimeError("Audio capture was cancelled.")
        helper = self.helper_path()
        if not helper:
            raise FileNotFoundError("callscribe-audiotap helper is not bundled")
        self.process = subprocess.Popen(
            [str(helper), "--app", self.app_name, "--mode", self.mode, "--device", self.device_name],
            stdin=subprocess.PIPE, stdout=subprocess.PIPE, stderr=subprocess.PIPE,
        )
        if self._stopping.is_set():
            self.stop()
            raise RuntimeError("Audio capture was cancelled.")

        def status() -> None:
            process = self.process
            if not process or not process.stderr:
                self._ready.set()
                return
            for line in process.stderr:
                if line.strip() == b"READY":
                    self._ready.set()
                elif line.startswith(b"ERROR"):
                    self._error = True
                    self._ready.set()
            self._ended.set()
            self._ready.set()

        self._status_thread = threading.Thread(target=status, name="callscribe-audio-status", daemon=True)
        self._status_thread.start()

        def read() -> None:
            process = self.process
            if not process or not process.stdout:
                return
            while True:
                data = process.stdout.read(4096)
                if not data:
                    break
                self.sink.write(data)
                if self.on_audio:
                    self.on_audio(data)
            self._ended.set()

        self.thread = threading.Thread(target=read, name="callscribe-process-audio", daemon=True)
        self.thread.start()
        if not self._ready.wait(17) or self._error or self._ended.is_set() or not self.process or self.process.poll() is not None:
            self.stop()
            raise RuntimeError("Native audio capture could not start. Check audio recording permissions.")

    @property
    def healthy(self) -> bool:
        return bool(self.process and not self._error and not self._ended.is_set() and self.process.poll() is None)

    def stop(self) -> None:
        self._stopping.set()
        process = self.process
        if not process:
            return
        try:
            if process.stdin:
                process.stdin.close()
            process.terminate()
            process.wait(timeout=2)
        except (OSError, subprocess.TimeoutExpired):
            process.kill()
            process.wait(timeout=2)
        if self.thread:
            self.thread.join(timeout=1)
        if self._status_thread:
            self._status_thread.join(timeout=1)
        for stream in (process.stdout, process.stderr):
            if stream:
                stream.close()
        self.process = None


class _MacSystemCapture:
    """Use process audio first, then app audio capture, then configured loopback."""

    def __init__(self, sink: _WavSink, app_name: str, sample_rate: int, configured: str | int | None,
                 on_audio: Callable[[bytes], None] | None = None) -> None:
        self.sink = sink
        self.app_name = app_name
        self.sample_rate = sample_rate
        self.configured = configured
        self.on_audio = on_audio
        self.capture: Any = None
        self._stop = threading.Event()
        self._thread: threading.Thread | None = None
        self._modes: list[str] = []
        self.on_failure: Callable[[], None] | None = None

    def _next_capture(self) -> None:
        while self._modes:
            if self._stop.is_set():
                return
            mode = self._modes.pop(0)
            capture = (_SoundDeviceCapture(self.sink, self.configured if self.configured is not None else "BlackHole 2ch", self.sample_rate, self.on_audio)
                       if mode == "blackhole" else _MacHelperCapture(self.sink, self.app_name, self.sample_rate, mode, self.on_audio))
            try:
                capture.start()
                self.capture = capture
                return
            except Exception:
                capture.stop()
                logger.info("macOS %s audio capture unavailable; trying next fallback", mode)
        raise RuntimeError("Native app audio and BlackHole fallback are unavailable.")

    def start(self) -> None:
        self._modes = [*mac_capture_modes(), "blackhole"]
        self._next_capture()

        def monitor() -> None:
            while not self._stop.wait(0.5):
                if not isinstance(self.capture, _MacHelperCapture) or self.capture.healthy:
                    continue
                self.capture.stop()
                try:
                    self._next_capture()
                except RuntimeError:
                    logger.warning("Other-side capture stopped; check System Audio Recording permission")
                    if self.on_failure:
                        self.on_failure()
                    return
        self._thread = threading.Thread(target=monitor, name="callscribe-mac-fallback", daemon=True)
        self._thread.start()

    def stop(self) -> None:
        self._stop.set()
        if self._thread:
            self._thread.join(timeout=19)
        if self.capture:
            self.capture.stop()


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


class _WindowsCapture:
    """Follow WASAPI endpoints, with app process-tree capture preferred."""

    def __init__(self, sink: _WavSink, sample_rate: int, app_name: str = "Call", *,
                 microphone: bool = False, on_audio: Callable[[bytes], None] | None = None) -> None:
        self.sink, self.sample_rate, self.app_name = sink, sample_rate, app_name
        self.microphone, self.on_audio = microphone, on_audio
        self._stop = threading.Event()
        self._ready = threading.Event()
        self.thread: threading.Thread | None = None
        self.error: Exception | None = None
        self.reopen_count = 0
        self.last_reopen_at: float | None = None
        self.on_failure: Callable[[], None] | None = None

    def _run(self) -> None:
        from .windows_audio import WasapiStream, call_process_id

        stream = None
        resampler = _Resampler(16000, self.sample_rate)
        initialized = False
        pid = None if self.microphone else call_process_id(self.app_name)
        next_check = last_data = time.monotonic()
        try:
            while not self._stop.is_set():
                if stream is None:
                    try:
                        stream = WasapiStream(pid=pid, microphone=self.microphone)
                    except Exception:
                        if pid is not None:
                            logger.info("WASAPI process loopback unavailable; using default render endpoint")
                            pid = None
                            continue
                        if not initialized:
                            raise
                        self._stop.wait(0.5)
                        continue
                    if initialized:
                        self.reopen_count += 1
                        self.last_reopen_at = time.monotonic()
                    initialized = True
                    last_data = time.monotonic()
                    self._ready.set()
                try:
                    now = time.monotonic()
                    if now >= next_check:
                        next_check = now + 0.5
                        if stream.device_changed() or (self.microphone and now - last_data > 3):
                            stream.close(); stream = None
                            continue
                    data = stream.read()
                    if data:
                        if _level(data) >= 0.001:
                            last_data = now
                        data = resampler.process(data)
                        self.sink.write(data)
                        if self.on_audio:
                            self.on_audio(data)
                    else:
                        self._stop.wait(0.01)
                except Exception:
                    stream.close(); stream = None
                    logger.info("WASAPI device changed or disconnected; reopening capture")
                    self._stop.wait(0.25)
        except Exception as exc:
            self.error = exc
            self._ready.set()
            if initialized and self.on_failure:
                self.on_failure()
        finally:
            if stream:
                stream.close()

    def start(self) -> None:
        self.thread = threading.Thread(target=self._run, name="callscribe-wasapi", daemon=True)
        self.thread.start()
        if not self._ready.wait(8) or self.error:
            self.stop()
            raise OSError("Could not open WASAPI capture. Check Windows microphone access.") from None

    def stop(self) -> None:
        self._stop.set()
        if self.thread:
            self.thread.join(timeout=6)


class AudioRecorder:
    """Record ``You``, ``Them`` and a mixed WAV file."""

    def __init__(
        self,
        output_dir: str | os.PathLike[str],
        sample_rate: int = 16000,
        mic_device: str | int | None = None,
        system_device: str | int | None = None,
        app_name: str = "Call",
        on_warning: Callable[[str], None] | None = None,
        clock: Callable[[], float] = time.monotonic,
    ) -> None:
        self.output_dir = Path(output_dir).expanduser()
        self.sample_rate = sample_rate
        self.mic_device = mic_device
        self.system_device = system_device
        self.app_name = app_name
        self.on_warning = on_warning
        self.clock = clock
        self.files: RecordingFiles | None = None
        self.started_at: float | None = None
        self.last_them_audio: float | None = None
        self._sinks: tuple[_WavSink, _WavSink] | None = None
        self._captures: list[Any] = []
        self._running = False
        self._levels: dict[str, tuple[float, float]] = {}
        self.stop_error: Exception | None = None
        self._mic_has_signal = False
        self._mic_warning_sent = False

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

    @property
    def recording_warning(self) -> str | None:
        return self.files.warning if self.files else None

    def _system_input(self) -> str | int | None:
        if self.system_device is not None:
            return self.system_device
        if platform.system() == "Darwin":
            return "BlackHole 2ch"
        return None

    def start(self, app_name: str | None = None) -> RecordingFiles:
        if self._running:
            raise RuntimeError("recording is already running")
        created_at = datetime.now()
        stamp = created_at.strftime("%Y-%m-%d_%H-%M-%S_%f")
        app_name = app_name or self.app_name
        safe_name = "".join(char if char.isalnum() or char in "-_" else "_" for char in app_name).strip("_") or "Call"
        private_dir(self.output_dir)
        files = RecordingFiles(
            self.output_dir / f"{stamp}_{safe_name}_you.wav",
            self.output_dir / f"{stamp}_{safe_name}_them.wav",
            self.output_dir / f"{stamp}_{safe_name}_mixed.wav",
            created_at=created_at,
        )
        started_at = self.clock()
        you_sink = _WavSink(files.you, self.sample_rate, started_at=started_at, clock=self.clock)
        them_sink = _WavSink(files.them, self.sample_rate, started_at=started_at, clock=self.clock)
        self._sinks = (you_sink, them_sink)
        self.files = files
        self.started_at = started_at
        self.last_them_audio = self.started_at
        self._running = True
        self._levels.clear()
        self.stop_error = None
        self._mic_has_signal = False
        self._mic_warning_sent = False
        try:
            mic = (_WindowsCapture(you_sink, self.sample_rate, microphone=True, on_audio=self._you_audio)
                   if platform.system() == "Windows" and self.mic_device is None else _SoundDeviceCapture(
                       you_sink, choose_mic_device(self.mic_device), self.sample_rate, on_audio=self._you_audio))
            self._captures.append(mic)
            mic.on_silence = self._set_mic_warning
            mic.start()
        except Exception:
            self._running = False
            for capture in reversed(self._captures):
                try:
                    capture.stop()
                except Exception:
                    logger.exception("Microphone cleanup failed")
            you_sink.close()
            them_sink.close()
            self._captures = []
            self.started_at = None
            raise

        them = None
        try:
            if platform.system() == "Windows" and self._system_input() is None:
                them = _WindowsCapture(them_sink, self.sample_rate, app_name, on_audio=self._them_audio)
            else:
                them = _MacSystemCapture(
                    them_sink, app_name, self.sample_rate, self._system_input(), on_audio=self._them_audio
                ) if platform.system() == "Darwin" else _SoundDeviceCapture(
                    them_sink, self._system_input(), self.sample_rate, on_audio=self._them_audio
                )
            them.on_failure = self._system_warning
            them.start()
            self._captures.append(them)
        except Exception:
            logger.warning("System audio unavailable; continuing with microphone only", exc_info=True)
            if them is not None:
                try:
                    them.stop()
                except Exception:
                    logger.exception("System audio cleanup failed")
            them_sink.close()
            files.them.unlink(missing_ok=True)
            reason = ("native capture unavailable; check System Audio Recording permission" if mac_capture_modes()
                      else "BlackHole missing") if platform.system() == "Darwin" and self.system_device is None else "system audio unavailable"
            files = replace(self.files or files, mic_only=True, warning="; ".join(filter(None, (
                self.files.warning if self.files else None, f"mic only: other side not captured ({reason})"))))
            self.files = files
        return self.files or files

    def _system_warning(self) -> None:
        message = "Other-side audio capture stopped. Check system audio permission and the selected call app."
        logger.warning(message)
        if self.files and message not in (self.files.warning or ""):
            self.files = replace(self.files, warning="; ".join(filter(None, (self.files.warning, message))))
        if self.on_warning:
            self.on_warning(message)

    def _you_audio(self, data: bytes) -> None:
        self._levels["you"] = (_level(data), self.clock())
        if _level(data) >= 0.001:  # approximately -60 dBFS, based on RMS
            self._mic_has_signal = True
        mic_capture = self._captures[0] if self._captures else None
        reopened = getattr(mic_capture, "reopen_count", 0) > 0
        waited_after_reopen = (self.clock() - (getattr(mic_capture, "last_reopen_at", 0) or 0) >= 2)
        if (self.started_at is not None and not self._mic_has_signal and not self._mic_warning_sent
                and self.clock() - self.started_at >= 5 and not getattr(mic_capture, "recovering", False)
                and (reopened or not isinstance(mic_capture, _SoundDeviceCapture)) and waited_after_reopen):
            self._mic_warning_sent = True
            self._set_mic_warning()

    def _set_mic_warning(self) -> None:
        if self._mic_warning_sent and self.files and MIC_SILENCE_WARNING in (self.files.warning or ""):
            return
        self._mic_warning_sent = True
        logger.warning(MIC_SILENCE_WARNING)
        if self.files and MIC_SILENCE_WARNING not in (self.files.warning or ""):
            self.files = replace(self.files, warning="; ".join(filter(None, (self.files.warning, MIC_SILENCE_WARNING))))
        if self.on_warning:
            self.on_warning(MIC_SILENCE_WARNING)

    def _them_audio(self, data: bytes) -> None:
        self._levels["them"] = (_level(data), self.clock())
        if _has_signal(data):
            self.last_them_audio = self.clock()

    def them_silent_for(self, seconds: float) -> bool:
        return bool(self.files and not self.files.mic_only and self.last_them_audio is not None
                    and self.clock() - self.last_them_audio >= seconds)

    def stop(self) -> RecordingFiles | None:
        if not self._running:
            return None
        for capture in reversed(self._captures):
            try:
                capture.stop()
            except Exception as exc:
                logger.exception("Audio capture stop failed")
                self.stop_error = exc
        self._captures = []
        if self._sinks:
            self._sinks[0].close()
            self._sinks[1].close()
        self._running = False
        if self.files:
            if self.files.mic_only:
                private_copy(self.files.you, self.files.mixed)
            else:
                mix_mono_wavs(self.files.you, self.files.them, self.files.mixed, self.sample_rate)
        return self.files


__all__ = ["AudioRecorder", "RecordingFiles", "mix_mono_wavs"]
