"""Cloud requests use a fake local gateway and an in-memory native keyring."""

import json
import logging
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
import threading
import time
from types import SimpleNamespace

import pytest

from callscribe import credentials
from callscribe.cloud import OpenAICompatibleClient
from callscribe.config import Config, SettingsValidationError
from callscribe.summarizer import SummaryGenerator
from test_window_api import server, json_request  # noqa: F401


@pytest.fixture
def gateway():
    received = []
    replies = {"code": 200, "transcription": 200}

    class Handler(BaseHTTPRequestHandler):
        def log_message(self, *_): pass

        def do_GET(self):
            self.respond({"data": [{"id": "gpt-6.1-sol"}]})

        def do_POST(self):
            self.respond({"text": "नमस्ते hello"} if self.path.endswith("/audio/transcriptions") else
                         {"choices": [{"message": {"content": "## Short summary\nठीक है"}}]})

        def respond(self, body):
            payload = self.rfile.read(int(self.headers.get("Content-Length", 0)))
            received.append((self.command, self.path, self.headers.get("Authorization"), payload))
            if replies.get("delay"):
                time.sleep(replies["delay"])
            code = replies["transcription"] if self.path.endswith("/audio/transcriptions") else replies["code"]
            self.send_response(code); self.send_header("Content-Type", "application/json"); self.end_headers()
            try:
                self.wfile.write(json.dumps(body).encode())
            except (BrokenPipeError, ConnectionResetError): pass

    http = ThreadingHTTPServer(("127.0.0.1", 0), Handler)
    thread = threading.Thread(target=http.serve_forever, daemon=True); thread.start()
    try:
        yield f"http://127.0.0.1:{http.server_port}/v1", received, replies
    finally:
        http.shutdown(); http.server_close(); thread.join(2)


@pytest.fixture
def native_keyring(monkeypatch):
    values = {}
    backend = SimpleNamespace(get_password=lambda service, account: values.get((service, account)),
                              set_password=lambda service, account, key: values.__setitem__((service, account), key),
                              delete_password=lambda service, account: values.pop((service, account), None))
    monkeypatch.setattr(credentials, "_backend", lambda: backend)
    return values


def test_cloud_summary_chunks_merges_and_preserves_hinglish(gateway, tmp_path):
    url, requests, _ = gateway
    client = OpenAICompatibleClient(url, "gpt-6.1-sol", api_key="fake-test-key")
    config = Config(call_notes_dir=tmp_path, summary_provider="openai_compatible", chunk_chars=20)
    result = SummaryGenerator(config, client).generate("[00:00] You: kal kaam karna\n[00:02] Them: haan, 2 baje")
    assert result.ready and "ठीक है" in result.text
    completions = [json.loads(body) for method, path, _, body in requests if path.endswith("/chat/completions")]
    assert len(completions) > 2
    assert all(item["model"] == "gpt-6.1-sol" and item["stream"] is False for item in completions)
    assert "Hindi/Hinglish" in completions[0]["messages"][0]["content"]
    assert "Combine" in completions[-1]["messages"][0]["content"]


def test_cloud_401_is_not_retried_or_echoed(gateway, caplog):
    url, requests, replies = gateway
    replies["code"] = 401
    client = OpenAICompatibleClient(url, "model", api_key="fake-test-key", sleep=lambda _: pytest.fail("Retried bad key"))
    with pytest.raises(RuntimeError, match="API key") as error:
        client.complete("private words")
    assert len(requests) == 1
    assert "fake-test-key" not in str(error.value) + caplog.text


def test_timeout_retries_with_backoff_without_leaking_transport_exception():
    attempts, delays = [], []
    def timeout(*args, **kwargs):
        attempts.append(kwargs["timeout"])
        raise TimeoutError("fake-test-key")
    client = OpenAICompatibleClient("https://example.invalid/v1", "model", api_key="fake-test-key",
                                    timeout=0.01, opener=timeout, sleep=delays.append)
    with pytest.raises(RuntimeError, match="timed out") as error:
        client.complete("private words")
    import traceback
    assert "fake-test-key" not in "".join(traceback.format_exception(error.value))
    assert attempts == [0.01] * 3 and delays == [0.25, 0.5]


def test_slow_http_gateway_times_out_without_writing_credentials(gateway, caplog):
    url, received, replies = gateway
    replies["delay"] = 0.1
    client = OpenAICompatibleClient(url, "model", api_key="fake-test-key", timeout=0.02, sleep=lambda _: None)
    with pytest.raises(RuntimeError, match="timed out"):
        client.complete("words")
    assert received
    assert "fake-test-key" not in caplog.text


def test_test_connection_probes_transcription_using_synthetic_audio(gateway):
    url, requests, replies = gateway
    client = OpenAICompatibleClient(url, "model", api_key="fake-test-key")
    result = client.test_connection(transcription_model="whisper-1")
    assert result["transcription_supported"] is True
    sent = next(body for _, path, _, body in requests if path.endswith("/audio/transcriptions"))
    assert b"RIFF" in sent and b"whisper-1" in sent
    replies["transcription"] = 404
    assert client.test_connection()["transcription_supported"] is False


def test_key_stays_only_in_keyring_after_settings_connection_and_errors(server, gateway, native_keyring, monkeypatch, caplog):
    url, requests, replies = gateway
    monkeypatch.setenv("HOME", str(server.config.call_notes_dir))
    monkeypatch.setenv("USERPROFILE", str(server.config.call_notes_dir))
    with caplog.at_level(logging.DEBUG):
        status, result = json_request(server, "POST", "/api/cloud/test", {"base_url": url, "model": "model", "api_key": "fake-test-key"})
        assert status == 200 and result["saved"]
        assert json_request(server, "PATCH", "/api/settings", {"openai_base_url": url, "summary_provider": "openai_compatible"})[0] == 200
        settings = json_request(server, "GET", "/api/settings")[1]["settings"]
        assert settings["api_key_present"] is True
        assert "api_key" not in settings
        assert credentials.get_key(url) == "fake-test-key"
        assert credentials.get_key(url + "/other") is None
        replies["code"] = 401
        assert json_request(server, "POST", "/api/cloud/test", {"base_url": url})[0] != 200
        assert json_request(server, "DELETE", "/api/cloud/key", {"base_url": url})[0] == 200
    assert not native_keyring
    assert "fake-test-key" not in caplog.text + json.dumps(result) + json.dumps(settings)
    for path in server.config.call_notes_dir.rglob("*"):
        if path.is_file():
            assert b"fake-test-key" not in path.read_bytes(), path.name


@pytest.mark.parametrize("url", ["http://localhost.evil/v1", "http://127.0.0.1.evil/v1", "https://user:secret@example.com/v1", "https://example.com/v1?key=secret"])
def test_settings_rejects_credential_urls_and_insecure_servers(tmp_path, url):
    with pytest.raises(SettingsValidationError):
        Config(call_notes_dir=tmp_path).with_settings({"openai_base_url": url})


def test_native_keyring_failure_has_no_file_fallback(monkeypatch, tmp_path):
    monkeypatch.setenv("HOME", str(tmp_path))
    monkeypatch.setattr(credentials, "_backend", lambda: (_ for _ in ()).throw(RuntimeError("fake-test-key")))
    with pytest.raises(RuntimeError) as error:
        credentials.save_key("https://example.invalid/v1", "fake-test-key")
    assert "fake-test-key" not in str(error.value)
    assert list(tmp_path.iterdir()) == []


def test_cloud_choice_in_wizard_survives_continue_and_reopen(server, gateway, native_keyring):
    url, _, _ = gateway
    server.config.setup_step = "ollama"
    status, value = json_request(server, "POST", "/api/setup", {"action": "summary", "summary_provider": "openai_compatible", "openai_base_url": url, "openai_model": "model"})
    assert status == 200 and value["summary_provider"] == "openai_compatible"
    assert json_request(server, "POST", "/api/setup", {"action": "next"})[0] == 200
    assert Config.load(server.config.config_path).summary_provider == "openai_compatible"


def test_hinglish_settings_round_trip_and_ui_language_does_not_reset_speech(server):
    assert json_request(server, "PATCH", "/api/settings", {"language": "hinglish"})[0] == 200
    assert Config.load(server.config.config_path).language == "hinglish"
    server.config.setup_complete = True
    assert json_request(server, "POST", "/api/setup", {"action": "language", "language": "en"})[0] == 200
    assert server.config.language == "hinglish"


def test_cloud_response_cannot_echo_key_into_saved_summary():
    from contextlib import contextmanager
    @contextmanager
    def response(*args, **kwargs):
        yield SimpleNamespace(status=200, read=lambda _: b'{"choices":[{"message":{"content":"fake-test-key"}}]}')
    client = OpenAICompatibleClient("https://example.invalid/v1", "model", api_key="fake-test-key", opener=response)
    assert client.complete("words") == "<REDACTED>"


def test_removing_key_disables_existing_provider_client_immediately(gateway, native_keyring):
    url, received, _ = gateway
    credentials.save_key(url, "fake-test-key")
    client = OpenAICompatibleClient(url, "model")
    assert client.complete("words")
    credentials.remove_key(url)
    with pytest.raises(RuntimeError, match="Add an API key"):
        client.complete("more words")
    assert len(received) == 1
