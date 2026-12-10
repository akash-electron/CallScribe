"""Desktop behavior uses only temporary notes, fake models and loopback HTTP."""

from contextlib import contextmanager
import json
from pathlib import Path
from unittest.mock import patch
import threading
import time
import wave

import pytest

from callscribe import diagnostics
from callscribe.audio import AudioRecorder
from callscribe.config import Config
from callscribe.notes import NotesRepository, read_metadata, write_metadata
from callscribe.processing import CallProcessor
from callscribe.server import CallScribeHTTPServer
from callscribe.summarizer import SummaryGenerator
from callscribe.transcription import Segment
from test_server import multipart, request as raw_request, validate_wav


def request(port, method, path, body=None, headers=None):
    # Success-path UI tests explicitly send the launch secret. Security tests
    # use raw_request and verify that an unauthenticated client is rejected.
    return raw_request(port, method, path, body, {**_auth.get(port, {}), **(headers or {})})


_auth = {}


SUMMARY = """## Short summary
Review the Orion release with Priya.

## What I was asked to do
- Send the build.

## Action items with owner and deadline
- [ ] Send the build — Owner: You; Deadline: Friday.
- [x] Review the scope — Owner: Priya; Deadline: 12 December.

## Decisions
- Ship on Monday.

## Important names, numbers, dates, amounts
- Priya, 12 December, ₹2,000.

## Open questions and follow-ups
- Confirm the launch time.
"""
TRANSCRIPT = "[00:00] You: Haan, build bhej dunga.\n[00:07] Them: Please send it Friday.\n[01:02] Speaker: Keep every word."


def note(path, *, title="Call notes", pending=False, transcript=TRANSCRIPT):
    path.write_text(f"# {title}\n\n" + ("> Summary is pending.\n\n" if pending else "") +
                    f"## Summary\n\n{SUMMARY}\n\n## Full transcript\n\n{transcript}\n", encoding="utf-8")
    return path


def wav(path, seconds=2):
    with wave.open(str(path), "wb") as output:
        output.setnchannels(1)
        output.setsampwidth(2)
        output.setframerate(16000)
        output.writeframes(b"\x00\x00" * (seconds * 16000))
    return path


class FakeTranscriber:
    def transcribe_file(self, _path, channel):
        return [Segment(0, 2, "hello, preserve all words", channel)]


class FakeSummaryClient:
    def complete(self, _prompt):
        return SUMMARY


@contextmanager
def running_server(tmp_path, controller=None):
    config = Config(call_notes_dir=tmp_path, server_host="127.0.0.1", server_port=0)
    processor = CallProcessor(config, FakeTranscriber(), SummaryGenerator(config, FakeSummaryClient()), notify_fn=lambda *_: None)
    server = CallScribeHTTPServer(("127.0.0.1", 0), config, processor, controller=controller)
    thread = threading.Thread(target=server.serve_forever, daemon=True)
    thread.start()
    _auth[server.server_port] = {"X-CallScribe-UI": server.ui_secret, "X-CallScribe-Token": config.upload_token}
    try:
        with patch("callscribe.uploads.probe_audio", validate_wav):
            yield server
    finally:
        _auth.pop(server.server_port, None)
        server.shutdown()
        server.server_close()
        thread.join(timeout=2)


@pytest.fixture
def server(tmp_path):
    with running_server(tmp_path) as http:
        yield http


def json_request(server, method, path, value=None, headers=None):
    encoded = json.dumps(value).encode() if value is not None else None
    status, body, _ = request(server.server_port, method, path, encoded,
                              {"Content-Type": "application/json", **(headers or {})})
    return status, json.loads(body)


def wait_for_job(server, note_id):
    deadline = time.monotonic() + 3
    while time.monotonic() < deadline:
        job = server.jobs.get(note_id)
        if job.status != "processing":
            assert job.status == "ready", job.error
            return job
        threading.Event().wait(0.01)
    pytest.fail("Background processing did not finish")


def test_list_legacy_notes_newest_first_searches_all_content(server, tmp_path):
    older = note(tmp_path / "2026-12-09_11-30_WhatsApp.md")
    newer = note(tmp_path / "2026-12-10_14-05_Zoom.md", title="Design discussion", pending=True)
    (tmp_path / ".trash").mkdir()
    note(tmp_path / ".trash" / "2026-12-11_10-00_Call.md")
    status, data = json_request(server, "GET", "/api/calls")
    assert status == 200
    assert [call["id"] for call in data["calls"]] == [newer.stem, older.stem]
    assert data["calls"][0]["title"] == "Design discussion"
    assert data["calls"][0]["status"] == "summary_pending"
    assert data["calls"][0]["summary_preview"] == "Review the Orion release with Priya."
    assert data["calls"][1]["app_name"] == "WhatsApp"
    for query, count in [("design", 1), ("OrIoN", 2), ("bhej", 2), ("no-such-word", 0)]:
        status, data = json_request(server, "GET", f"/api/calls?q={query}")
        assert status == 200
        assert len(data["calls"]) == count


def test_detail_sections_speakers_and_audio_range(server, tmp_path):
    path = note(tmp_path / "2026-12-10_12-00_Test.md")
    audio = wav(path.with_suffix(".wav"), seconds=3)
    status, call = json_request(server, "GET", f"/api/calls/{path.stem}")
    assert status == 200
    assert call["duration"] == 3
    assert len(call["sections"]) == 6
    actions = call["sections"][2]["items"]
    assert [item["checked"] for item in actions] == [False, True]
    assert "Owner: You; Deadline: Friday" in actions[0]["text"]
    assert [segment["speaker"] for segment in call["segments"]] == ["You", "Them", "Speaker"]
    assert [segment["start"] for segment in call["segments"]] == [0, 7, 62]
    status, body, content_type = request(server.server_port, "GET", call["audio_url"], headers={"Range": "bytes=10-29"})
    assert status == 206
    assert body == audio.read_bytes()[10:30]
    assert content_type == "audio/wav"
    status, body, _ = request(server.server_port, "GET", call["audio_url"], headers={"Range": "bytes=-10"})
    assert status == 206 and body == audio.read_bytes()[-10:]
    assert request(server.server_port, "GET", call["audio_url"], headers={"Range": "bytes=999999-"})[0] == 416


def test_checklist_changes_survive_server_restart(server, tmp_path):
    path = note(tmp_path / "2026-12-10_12-00_Test.md")
    original = path.read_bytes()
    for index, checked in [(0, True), (1, False)]:
        status, _ = json_request(server, "PATCH", f"/api/calls/{path.stem}/actions", {"index": index, "checked": checked})
        assert status == 200
    call = NotesRepository(Config(call_notes_dir=tmp_path)).get(path.stem)
    assert [item["checked"] for item in call["sections"][2]["items"]] == [True, False]
    assert path.read_bytes() == original
    assert json_request(server, "PATCH", f"/api/calls/{path.stem}/actions", {"index": 99, "checked": True})[0] == 400


def test_settings_save_validates_and_round_trips_all_values(server, tmp_path):
    server.config.language = "hi"
    server.config.system_device = "BlackHole 2ch"
    server.config.sample_rate = 22050
    original_config = server.config.config_path
    settings = {"model": "small", "ollama_model": 'custom:"quoted"', "summary_provider": "claude",
                "call_notes_dir": str(tmp_path / "new notes"), "watch_folders": [str(tmp_path / "phone")],
                "server_port": 9876, "upload_token": 'test-"token"', "auto_detect": True,
                "upload_max_mb": 200, "upload_rate_per_minute": 10, "audio_retention_days": 0}
    status, data = json_request(server, "PUT", "/api/settings", settings)
    assert status == 200
    assert data["restart_required"]
    assert data["active_port"] == server.server_port
    assert {key: data["settings"][key] for key in settings} == settings
    assert data["settings"] == server.config.settings()
    loaded = Config.load(original_config)
    assert {key: loaded.settings()[key] for key in settings} == settings
    assert loaded.settings() == server.config.settings()
    assert loaded.language == "hi"
    assert loaded.system_device == "BlackHole 2ch"
    assert loaded.sample_rate == 22050
    assert json_request(server, "PATCH", "/api/settings", {"model": "base"})[0] == 200
    assert Config.load(original_config).model == "base"
    assert not (tmp_path / "new notes" / "config.toml").exists()


@pytest.mark.parametrize("values,key", [
    ({"model": ""}, "model"), ({"model": 123}, "model"), ({"summary_provider": "invalid"}, "summary_provider"),
    ({"server_port": 0}, "server_port"), ({"server_port": 65536}, "server_port"), ({"server_port": True}, "server_port"),
    ({"auto_detect": "yes"}, "auto_detect"), ({"call_notes_dir": "relative/path"}, "call_notes_dir"),
    ({"watch_folders": "folder"}, "watch_folders"), ({"upload_token": "bad\ntoken"}, "upload_token"),
    ({"unexpected": "value"}, "unexpected"),
])
def test_invalid_settings_are_atomic(server, tmp_path, values, key):
    before = server.config.settings()
    original_config = server.config.config_path.read_bytes()
    status, data = json_request(server, "PUT", "/api/settings", values)
    assert status == 400
    assert key in data["errors"]
    assert server.config.settings() == before
    assert server.config.config_path.read_bytes() == original_config


def test_delete_requires_confirmation_and_moves_note_and_audio_to_trash(server, tmp_path):
    path = note(tmp_path / "2026-12-10_12-00_Test.md")
    audio = wav(path.with_suffix(".wav"))
    write_metadata(path, {"note_id": "durable-id", "audio_files": [audio.name]})
    assert json_request(server, "DELETE", "/api/calls/durable-id", {"confirmed": False})[0] == 400
    assert path.exists()
    assert json_request(server, "DELETE", "/api/calls/durable-id", {"confirmed": True})[0] == 200
    assert not path.exists() and not audio.exists() and not path.with_suffix(".json").exists()
    trash = list((tmp_path / ".trash").iterdir())
    assert len(trash) == 1
    assert {entry.name for entry in trash[0].iterdir()} == {path.name, audio.name, path.with_suffix(".json").name}
    assert json_request(server, "GET", "/api/calls")[1]["calls"] == []
    assert json_request(server, "GET", "/api/calls/durable-id")[0] == 404


def test_delete_retains_audio_shared_with_another_legacy_note(server, tmp_path):
    first = note(tmp_path / "2026-12-09_11-00_Phone.md")
    second = note(tmp_path / "2026-12-10_12-00_Phone.md")
    audio = wav(tmp_path / "shared.wav")
    for path in (first, second):
        write_metadata(path, {"audio_files": [audio.name]})
    assert json_request(server, "DELETE", f"/api/calls/{first.stem}", {"confirmed": True})[0] == 200
    assert audio.exists() and second.exists()


def test_desktop_endpoints_reject_foreign_origins_and_path_traversal(server, tmp_path):
    assert json_request(server, "GET", "/api/settings", headers={"Host": "attacker.example"})[0] == 403
    assert json_request(server, "PUT", "/api/settings", {"model": "tiny"}, headers={"Origin": "https://attacker.example"})[0] == 403
    assert json_request(server, "GET", "/api/calls/..%2Fconfig")[0] == 404
    outside = tmp_path.parent / "outside-private-note.md"
    note(outside)
    (tmp_path / "symlink.md").symlink_to(outside)
    assert json_request(server, "GET", "/api/calls")[1]["calls"] == []


def test_local_static_ui_is_served_without_network_assets(server):
    for path, expected in [("/", "text/html"), ("/app.js", "text/javascript"), ("/styles.css", "text/css"),
                           ("/logo.png", "image/png"), ("/favicon.ico", "image/x-icon")]:
        status, data, content_type = request(server.server_port, "GET", path)
        assert status == 200 and data
        assert content_type.startswith(expected)
    assert request(server.server_port, "GET", "/config.toml")[0] == 404
    assert request(server.server_port, "GET", "/", headers={"Host": "not-local.example"})[0] == 403


def test_import_saved_metadata_and_resummarize_without_transcribing(server, tmp_path):
    source = wav(tmp_path / "input.wav")
    body, content_type = multipart("Test.wav", source.read_bytes())
    status, encoded, _ = request(server.server_port, "POST", "/api/import", body, {"Content-Type": content_type})
    assert status == 200
    note_id = json.loads(encoded)["id"]
    job = wait_for_job(server, note_id)
    metadata = read_metadata(job.result.markdown_path)
    assert metadata["app_name"] == "Test"
    assert metadata["duration"] == 2
    assert metadata["note_id"] == note_id
    assert metadata["audio_files"]
    before = job.result.markdown_path.read_text()
    server.processor.transcriber = object()  # A retry must never use Whisper.
    assert json_request(server, "POST", f"/api/calls/{note_id}/resummarize")[0] == 202
    wait_for_job(server, note_id)
    call = json_request(server, "GET", f"/api/calls/{note_id}")[1]
    assert call["status"] == "ready"
    assert "hello, preserve all words" in call["transcript"]
    assert "hello, preserve all words" in before
    # Android's existing endpoint still serves the Markdown after a retry.
    assert request(server.server_port, "GET", f"/notes/{note_id}")[0] == 200


def test_processing_call_visible_and_settings_delete_blocked(server, tmp_path):
    entered, release = threading.Event(), threading.Event()
    original = server.processor.transcriber

    class SlowTranscriber:
        def transcribe_file(self, path, channel):
            entered.set()
            assert release.wait(3)
            return original.transcribe_file(path, channel)

    server.processor.transcriber = SlowTranscriber()
    source = wav(tmp_path / "incoming.wav")
    job = server.submit_file(source, app_name="Phone")
    try:
        assert entered.wait(2)
        calls = json_request(server, "GET", "/api/calls")[1]["calls"]
        assert calls[0]["status"] == "processing"
        assert calls[0]["app_name"] == "Phone"
        assert json_request(server, "GET", "/api/status")[1]["text"] == "Transcribing"
        assert request(server.server_port, "GET", f"/notes/{job.id}")[0] == 202
        assert json_request(server, "PUT", "/api/settings", {"model": "tiny"})[0] == 409
        assert json_request(server, "DELETE", f"/api/calls/{job.id}", {"confirmed": True})[0] == 409
    finally:
        release.set()
        wait_for_job(server, job.id)


def test_pairing_uses_actual_port_and_local_qr(server, monkeypatch):
    pytest.importorskip("qrcode")
    monkeypatch.setattr(diagnostics, "get_lan_ip", lambda: "192.168.1.42")
    server.config.upload_token = "pairing-test-token"
    status, pairing = json_request(server, "GET", "/api/pairing")
    assert status == 200
    assert pairing["ip"] == "192.168.1.42"
    assert pairing["port"] == server.server_port
    assert json.loads(pairing["qr_payload"]) == {"v": 1, "host": "192.168.1.42", "port": server.server_port,
                                                "token": "pairing-test-token", "sha256": pairing["sha256"]}
    assert pairing["url"].startswith("https://")
    status, qr, content_type = request(server.server_port, "GET", "/api/pairing/qr")
    assert status == 200
    assert b"<svg" in qr and content_type == "image/svg+xml"


def test_diagnostics_uses_mocked_checks(server, monkeypatch):
    monkeypatch.setattr(diagnostics, "ollama_status", lambda _: {"status": "not installed", "hint": "Install Ollama"})
    monkeypatch.setattr(diagnostics, "loopback_status", lambda _: {"status": "missing", "hint": "Install BlackHole"})
    status, data = json_request(server, "GET", "/api/diagnostics")
    assert status == 200
    assert data["ollama"]["status"] == "not installed"
    assert data["loopback"]["status"] == "missing"


def test_live_levels_measure_both_channels_and_decay_without_audio_devices(tmp_path):
    from array import array

    now = [10.0]
    recorder = AudioRecorder(tmp_path, clock=lambda: now[0])
    recorder._running = True
    data = array("h", [16384] * 100).tobytes()
    recorder._you_audio(data)
    recorder._them_audio(data)
    assert recorder.levels == {"you": 0.5, "them": 0.5}
    now[0] += 1
    assert recorder.levels == {"you": 0.0, "them": 0.0}


def test_recording_controls_use_shared_controller_and_publish_levels(server):
    class Controller:
        recording = False
        app_name = "Call"
        def recording_status(self):
            return {"recording": self.recording, "app_name": self.app_name, "elapsed": 12 if self.recording else 0,
                    "auto_detect": False, "levels": {"you": 0.5 if self.recording else 0, "them": 0.25 if self.recording else 0}}
        def start_recording(self, app_name):
            self.recording, self.app_name = True, app_name
        def stop_recording(self):
            self.recording = False

    server.controller = Controller()
    status, data = json_request(server, "POST", "/api/recording/start", {"app_name": "Zoom"})
    assert status == 200
    assert data["text"] == "Recording Zoom call"
    assert data["elapsed"] == 12
    assert data["levels"] == {"you": 0.5, "them": 0.25}
    assert json_request(server, "PUT", "/api/settings", {"model": "tiny"})[0] == 409
    status, data = json_request(server, "POST", "/api/recording/stop", {})
    assert status == 200 and data["text"] == "Idle"
    assert data["levels"] == {"you": 0, "them": 0}


def test_summary_pending_is_not_inferred_from_spoken_words(server, tmp_path):
    path = note(tmp_path / "2026-12-10_12-00_Test.md", transcript="[00:00] You: The summary is pending for another call.")
    assert json_request(server, "GET", f"/api/calls/{path.stem}")[1]["status"] == "ready"


def test_summarizing_state_exposes_durable_transcript_before_summary_completes(server, tmp_path):
    entered, release = threading.Event(), threading.Event()

    class SlowClient:
        def complete(self, _prompt):
            entered.set()
            assert release.wait(3)
            return SUMMARY

    server.processor.summarizer = SummaryGenerator(server.config, SlowClient())
    job = server.submit_file(wav(tmp_path / "incoming.wav"), app_name="Test")
    try:
        assert entered.wait(2)
        status, data = json_request(server, "GET", f"/api/calls/{job.id}")
        assert status == 200
        assert data["stage"] == "summarizing"
        assert "hello, preserve all words" in data["transcript"]
        assert json_request(server, "GET", "/api/status")[1]["text"] == "Summarizing"
    finally:
        release.set()
        wait_for_job(server, job.id)


def test_non_wav_import_keeps_playable_wav_and_original_audio(server, tmp_path, monkeypatch):
    converted = wav(tmp_path / "converted.wav")
    source = tmp_path / "phone.amr"
    source.write_bytes(b"synthetic phone source")
    monkeypatch.setattr(server.processor, "_convert_to_wav", lambda *_: converted)
    job = server.submit_file(source, app_name="Phone")
    job = wait_for_job(server, job.id)
    metadata = read_metadata(job.result.markdown_path)
    assert [Path(name).suffix for name in metadata["audio_files"]] == [".wav", ".amr"]
    status, data, content_type = request(server.server_port, "GET", f"/api/calls/{job.id}/audio")
    assert status == 200 and content_type == "audio/wav"
    assert data == converted.read_bytes()


def test_two_imports_in_same_minute_do_not_overwrite_notes_or_audio(server, tmp_path):
    source = wav(tmp_path / "source.wav")
    first = server.submit_file(source, app_name="Test")
    first = wait_for_job(server, first.id)
    source.write_bytes(source.read_bytes() + b"different source")
    second = server.submit_file(source, app_name="Test")
    second = wait_for_job(server, second.id)
    assert first.result.markdown_path != second.result.markdown_path
    first_audio = server.notes.audio_files(first.result.markdown_path)[0]
    second_audio = server.notes.audio_files(second.result.markdown_path)[0]
    assert first_audio != second_audio
    assert first_audio.read_bytes() != second_audio.read_bytes()
