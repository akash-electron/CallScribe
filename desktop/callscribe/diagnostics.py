"""On-demand setup checks. None of these functions starts a recording/model."""

from __future__ import annotations

import io
import json
import platform
import shutil
import socket
import sys
import re
from typing import Any
from urllib import request

from .config import Config
from .tls import ensure_identity


def ollama_status(config: Config) -> dict[str, Any]:
    hint = "Install Ollama from https://ollama.com/download, open it, then choose Pull model here."
    try:
        with request.urlopen(config.ollama_url.rstrip("/") + "/api/tags", timeout=0.8) as response:
            data = json.loads(response.read(1024 * 1024))
        models = [item.get("name", "") for item in data.get("models", []) if isinstance(item, dict)]
        available = any(name == config.ollama_model or name == config.ollama_model + ":latest" for name in models)
        return {"status": "running", "model_available": available, "models": models,
                "hint": "Ready for summaries." if available else "Choose Pull model to download the selected summary model."}
    except (OSError, ValueError, TypeError, AttributeError):
        return {"status": "not running" if shutil.which("ollama") else "not installed", "model_available": False, "hint": hint}


def loopback_status(config: Config) -> dict[str, Any]:
    if platform.system() == "Windows":
        hint = "Install the audio extra and enable microphone access in Windows Settings. System audio uses WASAPI loopback."
        try:
            import soundcard as sc

            speaker = sc.default_speaker()
            device = sc.get_microphone(id=speaker.id, include_loopback=True)
            if device:
                return {"name": "WASAPI loopback", "status": "found", "device": device.name, "hint": hint}
        except Exception:
            pass
        return {"name": "WASAPI loopback", "status": "missing", "hint": hint}
    from .audio import mac_capture_modes, _MacHelperCapture
    modes = mac_capture_modes() if platform.system() == "Darwin" else ()
    if modes:
        return {"name": "Native app audio", "status": "found" if _MacHelperCapture.helper_path() else "missing",
                "blackhole_required": False,
                "hint": "Allow System Audio Recording for CallScribe. Native app audio works with speakers, wired earphones and Bluetooth; no routing driver is needed. Screen Recording is requested only for the app-audio fallback."}
    hint = "Install BlackHole 2ch and create a Multi-Output Device in Audio MIDI Setup on older macOS."
    try:
        import sounddevice as sd

        devices = sd.query_devices()
        for index, device in enumerate(devices):
            if device["max_input_channels"] <= 0:
                continue
            configured = config.system_device
            if (configured is None and "blackhole" in device["name"].lower()) or configured == index or (
                isinstance(configured, str) and configured.casefold() in device["name"].casefold()
            ):
                return {"name": "Native capture / BlackHole fallback", "status": "found", "device": device["name"], "hint": hint}
    except Exception:
        pass
    return {"name": "Native capture / BlackHole fallback", "status": "missing", "hint": hint}


def get_lan_ip() -> str:
    # UDP connect only asks the OS for the selected local interface. No packet
    # is sent and no external service is contacted.
    try:
        with socket.socket(socket.AF_INET, socket.SOCK_DGRAM) as sock:
            sock.connect(("192.0.2.1", 9))
            return str(sock.getsockname()[0])
    except OSError:
        return "127.0.0.1"


def pairing_info(config: Config, port: int) -> dict[str, Any]:
    ip = get_lan_ip()
    address = f"{ip}:{port}"
    token = config.upload_token or ""
    identity = ensure_identity(config.config_path.parent)
    return {
        "ip": ip, "port": port, "address": "https://" + address, "url": f"https://{address}", "token": token,
        "sha256": identity.sha256,
        "qr_payload": json.dumps({"v": 1, "host": ip, "port": port, "token": token, "sha256": identity.sha256}, separators=(",", ":")),
        "lan_enabled": config.server_host not in {"127.0.0.1", "localhost", "::1"} and ip != "127.0.0.1",
        "hint": "Keep the phone on the same Wi-Fi. Scan this QR in Android, or enter the HTTPS address, token and SHA-256 fingerprint.",
    }


def pairing_qr(payload: str) -> bytes:
    try:
        import qrcode
        from qrcode.image.svg import SvgPathImage
    except ImportError as exc:
        raise RuntimeError("Install the UI extra to generate the pairing QR code: pip install 'callscribe[ui]'") from exc
    image = qrcode.make(payload, image_factory=SvgPathImage, box_size=8, border=4)
    output = io.BytesIO()
    image.save(output)
    return output.getvalue()


def safe_diagnostics(server: Any) -> str:
    """An allowlist report, never a dump of config, status, exceptions or logs.

    Device roles replace OS audio-device labels, which can contain a person's
    name (for example Bluetooth headphones). No hostname or serial is queried.
    """
    from . import __version__
    from .callers import screen_recording_permission

    config = server.config
    system = platform.system()
    system = system if system in {"Darwin", "Windows", "Linux"} else "Other"
    release = re.match(r"\d+(?:\.\d+){0,3}", platform.release())
    loopback = loopback_status(config)
    ollama = ollama_status(config)
    task = server.setup_wizard.snapshot()["task"]
    mic = "tested" if task.get("kind") in {"microphone", "test"} and task.get("status") == "ready" else "not verified"
    try:
        titles = "granted" if screen_recording_permission() else "not granted"
    except Exception:
        titles = "unknown"
    return "\n".join((
        f"CallScribe {__version__}", f"OS: {system} {release.group() if release else 'unknown'}",
        f"Python: {sys.version_info.major}.{sys.version_info.minor}.{sys.version_info.micro}",
        "Devices: selected microphone; " + ("WASAPI process/endpoint loopback" if system == "Windows" else "native app audio / loopback fallback" if system == "Darwin" else "configured loopback"),
        f"Microphone permission: {mic}", f"Caller-title permission: {titles}",
        "System audio: " + ("found" if loopback.get("status") == "found" else "missing"),
        "Ollama: " + ("running" if ollama.get("status") == "running" else "unavailable"),
        "Summary model: " + ("available" if ollama.get("model_available") else "not available"),
        "Whisper: " + ("loaded" if getattr(server.processor.transcriber, "loaded_model_name", None) else "not loaded"),
        "FFmpeg: " + ("available" if shutil.which("ffmpeg") else "missing"),
        "Phone HTTPS: " + ("active" if server.lan_thread and server.lan_thread.is_alive() else "inactive"),
        "Personal data and custom device labels are excluded.",
    ))
