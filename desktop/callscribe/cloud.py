"""Small OpenAI-compatible HTTPS client shared by summaries and transcription."""

from __future__ import annotations

import json
import io
import mimetypes
from pathlib import Path
import ssl
import time
import uuid
import wave
from urllib import error, request
import certifi

from .credentials import get_key, validate_base_url, validate_key


class CloudAPIError(RuntimeError):
    def __init__(self, status: int):
        self.status = status
        super().__init__("Cloud API rejected the request. Check the base URL, model and API key.")


class _NoRedirect(request.HTTPRedirectHandler):
    # Never forward Authorization or transcript/audio bodies to another origin.
    def redirect_request(self, req, fp, code, msg, headers, newurl):
        return None


class OpenAICompatibleClient:
    def __init__(self, base_url: str, model: str, *, api_key: str | None = None,
                 timeout: float = 30.0, opener=None, sleep=time.sleep) -> None:
        self.base_url = validate_base_url(base_url) if base_url else ""
        self.model = model
        self._explicit_key = api_key is not None
        self.api_key = validate_key(api_key) if self._explicit_key else None
        self.timeout = timeout
        # Frozen Python must not depend on a build host's Homebrew CA path.
        context = ssl.create_default_context(cafile=certifi.where())
        self.opener = opener or request.build_opener(_NoRedirect(), request.HTTPSHandler(context=context)).open
        self.sleep = sleep

    def _request(self, method: str, path: str, payload: bytes | None = None,
                  headers: dict[str, str] | None = None, *, timeout: float | None = None):
        # Resolve at request time: removing/changing a Keychain entry immediately
        # applies to existing note processors, without an app restart or save.
        if not self._explicit_key:
            self.api_key = get_key(self.base_url) if self.base_url else None
        if not self.api_key:
            raise RuntimeError("Add an API key in Settings before using the Cloud API.")
        request_headers = {"Authorization": f"Bearer {self.api_key}", **(headers or {})}
        if not self.base_url:
            raise RuntimeError("Add the Cloud API base URL in Settings.")
        for attempt in range(3):
            try:
                req = request.Request(self.base_url + path, data=payload, headers=request_headers, method=method)
                with self.opener(req, timeout=timeout or self.timeout) as response:
                    return response.status, response.read(8 * 1024 * 1024)
            except error.HTTPError as exc:
                # A bad key or malformed request is not transient and must be
                # reported without echoing the Authorization header.
                status = exc.code
                exc.close()
                if status != 429 and status < 500:
                    raise CloudAPIError(status) from None
            except (TimeoutError, error.URLError, OSError):
                pass
            if attempt < 2:
                self.sleep(0.25 * (2 ** attempt))
        raise RuntimeError("Cloud API is unavailable or timed out. The transcript remains saved locally.") from None

    @staticmethod
    def _json(data: bytes) -> dict:
        try:
            value = json.loads(data.decode("utf-8"))
        except (UnicodeDecodeError, ValueError) as exc:
            raise RuntimeError("Cloud API returned invalid JSON.") from exc
        if not isinstance(value, dict):
            raise RuntimeError("Cloud API returned an invalid response.")
        return value

    def complete(self, prompt: str) -> str:
        payload = json.dumps({
            "model": self.model,
            "messages": [{"role": "user", "content": prompt}],
            "temperature": 0.1,
            "stream": False,
        }).encode("utf-8")
        _, data = self._request("POST", "/chat/completions", payload,
                                {"Content-Type": "application/json", "Accept": "application/json"})
        body = self._json(data)
        try:
            content = body["choices"][0]["message"]["content"]
            if isinstance(content, list):
                content = "".join(part.get("text", "") for part in content if isinstance(part, dict))
            if not isinstance(content, str) or not content.strip():
                raise KeyError()
            return content.strip().replace(self.api_key, "<REDACTED>")
        except (KeyError, IndexError, TypeError):
            raise RuntimeError("Cloud API returned no completion text.") from None

    def models(self) -> list[str]:
        _, data = self._request("GET", "/models", timeout=min(self.timeout, 10.0))
        body = self._json(data)
        return [str(item["id"]).replace(self.api_key, "<REDACTED>") for item in body.get("data", []) if isinstance(item, dict) and item.get("id")]

    def test_connection(self, transcription_model: str = "whisper-1") -> dict:
        try:
            models = self.models()
            result = {"ok": True, "models": models[:100]}
        except CloudAPIError as models_error:
            if models_error.status not in {404, 405}:
                raise
            # Some compatible gateways do not expose /models. A tiny completion
            # is still a valid opt-in connection check.
            try:
                self.complete("Reply with exactly: OK")
                result = {"ok": True, "models": []}
            except RuntimeError:
                raise models_error
        # Only synthetic silence is sent by this explicitly requested check.
        # Model listings alone cannot prove that /audio/transcriptions exists.
        buffer = io.BytesIO()
        with wave.open(buffer, "wb") as audio:
            audio.setnchannels(1); audio.setsampwidth(2); audio.setframerate(16000)
            audio.writeframes(b"\0" * 32000)
        try:
            self._transcribe_bytes(buffer.getvalue(), "audio/wav", model=transcription_model, timeout=min(self.timeout, 10))
            result["transcription_supported"] = True
        except RuntimeError:
            result["transcription_supported"] = False
        return result

    def transcribe(self, path: str | Path, language: str | None = None) -> str:
        source = Path(path)
        content_type = mimetypes.guess_type(source.name)[0] or "audio/wav"
        return self._transcribe_bytes(source.read_bytes(), content_type, language=language)

    def _transcribe_bytes(self, audio: bytes, content_type: str, *, language: str | None = None,
                          model: str | None = None, timeout: float | None = None) -> str:
        boundary = "----CallScribe" + uuid.uuid4().hex
        parts = [
            f"--{boundary}\r\nContent-Disposition: form-data; name=\"model\"\r\n\r\n{model or self.model}\r\n".encode(),
        ]
        if language:
            parts.append(f"--{boundary}\r\nContent-Disposition: form-data; name=\"language\"\r\n\r\n{language}\r\n".encode())
        parts.append(f"--{boundary}\r\nContent-Disposition: form-data; name=\"file\"; filename=\"audio.wav\"\r\nContent-Type: {content_type}\r\n\r\n".encode())
        parts.append(audio)
        parts.append(f"\r\n--{boundary}--\r\n".encode())
        _, data = self._request("POST", "/audio/transcriptions", b"".join(parts),
                                {"Content-Type": f"multipart/form-data; boundary={boundary}", "Accept": "application/json"},
                                timeout=timeout if timeout is not None else max(self.timeout, 120.0))
        body = self._json(data)
        text = body.get("text")
        if not isinstance(text, str):
            raise RuntimeError("Cloud transcription returned no text.")
        return text.strip().replace(self.api_key, "<REDACTED>")
