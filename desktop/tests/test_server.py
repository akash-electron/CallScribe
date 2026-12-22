import json
import io
from http.client import HTTPConnection
from pathlib import Path
import threading
import time
import wave

from callscribe.config import Config
from callscribe.processing import ProcessResult
from callscribe.server import CallScribeHTTPServer


class FakeProcessor:
    def __init__(self, notes_dir: Path):
        self.notes_dir = notes_dir

    def process_file(self, source, *, app_name=None, note_id=None, notify_when_ready=False, created_at=None):
        path = self.notes_dir / f"{note_id}.md"
        path.write_text("# Call notes\n\nReady", encoding="utf-8")
        return ProcessResult(note_id, path, "[00:00] Speaker: hello", True)


def request(port, method, path, body=None, headers=None):
    connection = HTTPConnection("127.0.0.1", port)
    connection.request(method, path, body=body, headers=headers or {})
    response = connection.getresponse()
    data = response.read()
    status = response.status
    content_type = response.getheader("Content-Type")
    connection.close()
    return status, data, content_type


def audio_bytes():
    buffer = io.BytesIO()
    with wave.open(buffer, "wb") as output:
        output.setnchannels(1)
        output.setsampwidth(2)
        output.setframerate(16000)
        output.writeframes(b"\x01\x00" * 1600)
    return buffer.getvalue()


def validate_wav(path):
    with wave.open(str(path), "rb") as source:
        assert source.getnframes() > 0


def multipart(filename="voice.wav", content=None):
    content = audio_bytes() if content is None else content
    boundary = "----callscribe-test"
    body = (
        f"--{boundary}\r\n"
        f'Content-Disposition: form-data; name="file"; filename="{filename}"\r\n'
        "Content-Type: audio/wav\r\n\r\n"
    ).encode() + content + f"\r\n--{boundary}--\r\n".encode()
    return body, f"multipart/form-data; boundary={boundary}"


def test_upload_endpoint_and_note_lifecycle(tmp_path, monkeypatch):
    monkeypatch.setattr("callscribe.uploads.probe_audio", validate_wav)
    config = Config(call_notes_dir=tmp_path, server_host="127.0.0.1", server_port=0)
    config.ensure_dirs()
    server = CallScribeHTTPServer((config.server_host, config.server_port), config, FakeProcessor(tmp_path))
    thread = threading.Thread(target=server.serve_forever, daemon=True)
    thread.start()
    try:
        body, content_type = multipart()
        auth = {"X-CallScribe-Token": config.upload_token}
        status, data, _ = request(server.server_port, "POST", "/upload", body, {"Content-Type": content_type, **auth})
        assert status == 200
        note_id = json.loads(data)["id"]

        deadline = time.monotonic() + 2
        while time.monotonic() < deadline:
            status, data, content_type = request(server.server_port, "GET", f"/notes/{note_id}", headers=auth)
            if status == 200:
                break
            assert status == 202
            time.sleep(0.01)
        assert status == 200
        assert b"Ready" in data
        assert content_type.startswith("text/markdown")

        status, _, _ = request(server.server_port, "GET", "/notes/unknown", headers=auth)
        assert status == 404
        status, data, _ = request(server.server_port, "GET", "/health")
        assert status == 200
        assert json.loads(data)["status"] == "ok"
    finally:
        server.shutdown()
        server.server_close()
        thread.join(timeout=2)


def test_upload_token_is_enforced(tmp_path, monkeypatch):
    monkeypatch.setattr("callscribe.uploads.probe_audio", validate_wav)
    config = Config(call_notes_dir=tmp_path, server_host="127.0.0.1", server_port=0, upload_token="secret")
    config.ensure_dirs()
    server = CallScribeHTTPServer((config.server_host, config.server_port), config, FakeProcessor(tmp_path))
    thread = threading.Thread(target=server.serve_forever, daemon=True)
    thread.start()
    try:
        body, content_type = multipart()
        status, _, _ = request(server.server_port, "POST", "/upload", body, {"Content-Type": content_type})
        assert status == 401
        status, _, _ = request(
            server.server_port,
            "POST",
            "/upload",
            body,
            {"Content-Type": content_type, "X-CallScribe-Token": "secret"},
        )
        assert status == 200
    finally:
        server.shutdown()
        server.server_close()
        thread.join(timeout=2)
