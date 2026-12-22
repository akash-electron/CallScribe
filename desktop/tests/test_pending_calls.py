from datetime import datetime
import json
import os
import threading
import time
import wave

import pytest

from callscribe.audio import RecordingFiles
from callscribe.config import Config
from callscribe.notes import read_metadata
from callscribe.processing import CallProcessor, InboxWatcher
from callscribe.server import CallScribeHTTPServer
from callscribe.summarizer import SummaryResult
from callscribe.transcription import Segment
from test_server import multipart, request, validate_wav


class Transcriber:
    def __init__(self):
        self.calls = 0

    def transcribe_file(self, path, channel="Speaker"):
        self.calls += 1
        if "bad" in str(path):
            raise RuntimeError("damaged")
        return [Segment(0, 1, "hello", channel)]

    def transcribe_channels(self, you, them):
        return self.transcribe_file(you, "You")


class Summarizer:
    def generate(self, transcript):
        return SummaryResult("## Short summary\nok", True)


@pytest.fixture
def launch(tmp_path):
    servers = []

    def start():
        config = Config(call_notes_dir=tmp_path)
        processor = CallProcessor(config, Transcriber(), Summarizer(), notify_fn=lambda *_: None)
        server = CallScribeHTTPServer(("127.0.0.1", 0), config, processor)
        servers.append(server)
        return server

    yield start
    for server in servers:
        server.server_close()


def wav(path):
    with wave.open(str(path), "wb") as output:
        output.setnchannels(1)
        output.setsampwidth(2)
        output.setframerate(16000)
        output.writeframes(b"\x01\x00" * 1600)
    return path


def wait_done(server, note_id):
    deadline = time.monotonic() + 5
    while server.jobs.get(note_id).status == "processing" and time.monotonic() < deadline:
        time.sleep(0.01)
    assert server.jobs.get(note_id).status == "ready"


def test_inbox_file_is_processed_once_across_launches(launch, tmp_path):
    server = launch()
    source = wav(tmp_path / "inbox" / "good.wav")
    os.utime(source, (1_700_000_000, 1_700_000_000))
    watcher = InboxWatcher(server.config, server)
    assert watcher.scan_once() == []  # It may still be copying.
    assert len(watcher.scan_once()) == 1
    again = launch()
    watcher = InboxWatcher(again.config, again)
    assert watcher.scan_once() + watcher.scan_once() == []
    notes = list(tmp_path.glob("*.md"))
    assert len(notes) == 1
    assert read_metadata(notes[0])["created_at"] == datetime.fromtimestamp(1_700_000_000).isoformat()


def test_damaged_inbox_file_is_one_failed_call_with_backoff(launch, tmp_path, monkeypatch):
    server = launch()
    wav(tmp_path / "inbox" / "bad.wav")
    watcher = InboxWatcher(server.config, server)
    now = [1000.0]
    monkeypatch.setattr("callscribe.processing.time.monotonic", lambda: now[0])
    for _ in range(6):
        watcher.scan_once()
    assert server.processor.transcriber.calls == 1
    now[0] += 31
    watcher.scan_once()
    assert server.processor.transcriber.calls == 2
    assert [call["status"] for call in server.calls()] == ["error"]


def test_recording_interrupted_by_quit_resumes_with_its_call_time(launch, tmp_path, monkeypatch):
    server = launch()
    files = RecordingFiles(*(wav(server.config.working_dir / f"{name}.wav") for name in ("you", "them", "mixed")),
                           created_at=datetime(2026, 12, 1, 9, 30))
    with monkeypatch.context() as patch:
        patch.setattr(threading.Thread, "start", lambda _self: None)  # Quit before processing begins.
        job = server.submit_recording(files, "WhatsApp")
    again = launch()
    again.resume_pending()
    wait_done(again, job.id)
    note = again.notes.find(job.id)
    assert note.name == "2026-12-01_09-30_WhatsApp.md"
    assert read_metadata(note)["created_at"] == "2026-12-01T09:30:00"
    assert again.pending.all() == {}


def test_call_interrupted_while_summarizing_keeps_one_note(launch, tmp_path):
    server = launch()
    source = wav(server.config.working_dir / "call.wav")
    server.processor.process_file(source, note_id="n1")
    server.pending.add("n1", {"path": str(source), "app_name": "Phone", "created_at": "2026-12-01T09:30:00"})
    again = launch()
    again.resume_pending()
    wait_done(again, "n1")
    assert len(list(tmp_path.glob("*.md"))) == 1
    assert again.processor.transcriber.calls == 0


def test_unusable_pending_entries_are_dropped(launch):
    server = launch()
    server.pending.add("gone", {"path": "/missing.wav", "app_name": "Phone", "created_at": "2026-12-01T09:30:00"})
    server.pending.add("broken", {"app_name": "Phone"})
    server.resume_pending()
    assert server.pending.all() == {} and server.jobs.all() == []


@pytest.mark.parametrize("header,expected", [("1700000000000", True), ("junk", False), ("9" * 30, False), (None, False)])
def test_phone_upload_uses_the_time_of_the_call(launch, monkeypatch, header, expected):
    monkeypatch.setattr("callscribe.uploads.probe_audio", validate_wav)
    server = launch()
    thread = threading.Thread(target=server.serve_forever, daemon=True)
    thread.start()
    try:
        body, content_type = multipart()
        headers = {"Content-Type": content_type, "X-CallScribe-Token": server.config.upload_token}
        if header:
            headers["X-CallScribe-Created-At"] = header
        status, data, _ = request(server.server_port, "POST", "/upload", body, headers)
        assert status == 200
        note_id = json.loads(data)["id"]
        wait_done(server, note_id)
        created = datetime.fromisoformat(server.call(note_id)["created_at"])
        assert (created == datetime.fromtimestamp(1_700_000_000)) is expected
    finally:
        server.shutdown()
        thread.join(2)
