"""On-demand setup checks. None of these functions starts a recording/model."""

from __future__ import annotations

import io
import json
import platform
import shutil
import socket
from typing import Any
from urllib import request

from .config import Config
from .tls import ensure_identity


def ollama_status(config: Config) -> dict[str, Any]:
    hint = "Install Ollama from https://ollama.com, start it, then run: ollama pull " + config.ollama_model
    try:
        with request.urlopen(config.ollama_url.rstrip("/") + "/api/tags", timeout=0.8) as response:
            data = json.loads(response.read(1024 * 1024))
        models = [item.get("name", "") for item in data.get("models", []) if isinstance(item, dict)]
        available = any(name == config.ollama_model or name == config.ollama_model + ":latest" for name in models)
        return {"status": "running", "model_available": available, "models": models,
                "hint": "Ready for summaries." if available else "Run: ollama pull " + config.ollama_model}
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
    hint = ("Install BlackHole 2ch from https://existential.audio/blackhole/. In Audio MIDI Setup, create a "
            "Multi-Output Device with your speakers/headphones and BlackHole, then select it as system output.")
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
                return {"name": "BlackHole / loopback", "status": "found", "device": device["name"], "hint": hint}
    except Exception:
        pass
    return {"name": "BlackHole / loopback", "status": "missing", "hint": hint}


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
