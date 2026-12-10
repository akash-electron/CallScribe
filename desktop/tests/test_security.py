from contextlib import contextmanager
from dataclasses import replace
import hashlib
from http.client import HTTPConnection, HTTPSConnection
import io
import json
import os
from pathlib import Path
import shutil
import socket
import ssl
import stat
import subprocess
import threading
from types import SimpleNamespace

import pytest

from callscribe.config import Config
from callscribe.privacy import retain_audio
from callscribe.server import CallScribeHTTPServer, make_server
from callscribe.tls import ensure_identity
from callscribe.uploads import UploadTooLarge, probe_audio, receive_audio
from test_server import FakeProcessor, audio_bytes, multipart, request, validate_wav
from test_window_api import note, wav


def assert_posix_mode(path, expected):
    # Windows stat() exposes synthetic modes; NTFS ACLs control access instead.
    # Skip only this assertion there so the rest of each security test still runs.
    if os.name == "posix":
        assert stat.S_IMODE(path.stat().st_mode) == expected


@contextmanager
def running(server):
    server.start_lan()
    thread = threading.Thread(target=server.serve_forever, daemon=True)
    thread.start()
    try:
        yield server
    finally:
        server.shutdown()
        server.server_close()
        thread.join(timeout=2)


@pytest.fixture
def http(tmp_path, monkeypatch):
    monkeypatch.setattr("callscribe.uploads.probe_audio", validate_wav)
    config = Config(call_notes_dir=tmp_path, server_host="127.0.0.1", server_port=0)
    with running(CallScribeHTTPServer(("127.0.0.1", 0), config, FakeProcessor(tmp_path))) as server:
        yield server


@pytest.mark.parametrize("token", [None, "", "   "])
def test_first_run_or_empty_config_generates_and_persists_token(tmp_path, token):
    path = tmp_path / "config.toml"
    if token is not None:
        path.write_text(f'[app]\ncall_notes_dir = {json.dumps(str(tmp_path))}\n[server]\ntoken = {json.dumps(token)}\n')
    else:
        # Use the real first-run default path without touching the user's home.
        path.write_text(f'[app]\ncall_notes_dir = {json.dumps(str(tmp_path))}\n')
    config = Config.load(path)
    assert config.upload_token and len(config.upload_token) >= 43
    assert Config.load(path).upload_token == config.upload_token
    assert_posix_mode(path, 0o600)


def test_missing_config_created_with_generated_token(tmp_path, monkeypatch):
    monkeypatch.setattr(Path, "home", lambda: tmp_path)
    config = Config.load()
    assert config.config_path.exists()
    assert Config.load().upload_token == config.upload_token
    assert len(config.upload_token) >= 43


@pytest.mark.parametrize("method,path", [("POST", "/upload"), ("GET", "/notes/unknown"),
                                          ("GET", "/sync/rules"), ("PUT", "/sync/rules"), ("GET", "/sync/anything")])
def test_phone_endpoints_always_require_nonempty_token(http, method, path):
    assert request(http.server_port, method, path)[0] == 401
    assert request(http.server_port, method, path, headers={"X-CallScribe-Token": "wrong"})[0] == 401
    http.config.upload_token = ""
    assert request(http.server_port, method, path, headers={"X-CallScribe-Token": ""})[0] == 401


def test_token_comparison_uses_constant_time(http, monkeypatch):
    from callscribe import server
    original = server.hmac.compare_digest
    calls = []
    def compare(left, right):
        calls.append((left, right))
        return original(left, right)
    monkeypatch.setattr(server.hmac, "compare_digest", compare)
    auth = {"X-CallScribe-Token": http.config.upload_token}
    assert request(http.server_port, "GET", "/sync/rules", headers=auth)[0] == 200
    assert calls == [(http.config.upload_token.encode(), http.config.upload_token.encode())]


@pytest.mark.parametrize("method,path", [("GET", "/api/status"), ("GET", "/api/calls"), ("GET", "/api/pairing/qr"),
    ("GET", "/api/rules"), ("PUT", "/api/settings"), ("POST", "/api/import"), ("DELETE", "/api/calls/anything"),
    ("POST", "/api/recording/start"), ("POST", "/api/permissions/screen-recording"), ("GET", "/api/unknown")])
def test_every_ui_endpoint_requires_launch_secret(http, method, path):
    assert request(http.server_port, method, path)[0] == 401
    assert request(http.server_port, method, path, headers={"X-CallScribe-Token": http.config.upload_token})[0] == 401
    assert request(http.server_port, method, path, headers={"X-CallScribe-UI": "wrong"})[0] == 401


def test_ui_secret_is_random_per_server_and_absent_from_static_page(http):
    other = CallScribeHTTPServer(("127.0.0.1", 0), http.config, FakeProcessor(http.config.call_notes_dir))
    try:
        assert http.ui_secret != other.ui_secret
        status, body, _ = request(http.server_port, "GET", "/")
        assert status == 200 and http.ui_secret.encode() not in body
        assert request(http.server_port, "GET", "/api/status", headers={"X-CallScribe-UI": http.ui_secret})[0] == 200
    finally:
        other.server_close()


def test_unauthorized_and_oversize_requests_rejected_before_body_or_100_continue(http):
    cases = [({}, 401), ({"X-CallScribe-Token": http.config.upload_token}, 413)]
    for headers, expected in cases:
        connection = HTTPConnection("127.0.0.1", http.server_port, timeout=2)
        connection.putrequest("POST", "/upload")
        connection.putheader("Content-Length", str(201 * 1024 * 1024))
        connection.putheader("Expect", "100-continue")
        for key, value in headers.items():
            connection.putheader(key, value)
        connection.endheaders()  # Deliberately send no body.
        response = connection.getresponse()
        assert response.status == expected
        assert response.getheader("Connection") == "close"
        response.read()
        connection.close()
    assert http.jobs.all() == []


def test_per_ip_upload_limit_applies_on_reused_connection(http):
    http.config.upload_rate_per_minute = 1
    body, content_type = multipart()
    headers = {"Content-Type": content_type, "X-CallScribe-Token": http.config.upload_token}
    connection = HTTPConnection("127.0.0.1", http.server_port, timeout=2)
    try:
        connection.request("POST", "/upload", body, headers)
        response = connection.getresponse()
        assert response.status == 200
        response.read()
        connection.request("POST", "/upload", body, headers)
        response = connection.getresponse()
        assert response.status == 429
        assert response.getheader("Retry-After") == "60"
        response.read()
    finally:
        connection.close()
    assert len(http.jobs.all()) == 1


def test_streaming_upload_never_reads_entire_body_and_enforces_file_cap(tmp_path, monkeypatch):
    monkeypatch.setattr("callscribe.uploads.probe_audio", lambda _: None)
    data = b"audio bytes" * 20000
    body, content_type = multipart(content=data)
    class BoundedStream(io.BytesIO):
        def read(self, size=-1):
            assert 0 < size <= 64 * 1024
            return super().read(size)
    destination, name = receive_audio(BoundedStream(body), len(body), content_type, tmp_path, len(data))
    assert destination.read_bytes() == data
    assert name == "voice.wav"
    destination.unlink()
    with pytest.raises(UploadTooLarge):
        receive_audio(BoundedStream(body), len(body), content_type, tmp_path, len(data) - 1)
    assert list(tmp_path.iterdir()) == []


@pytest.mark.parametrize("kind", ["invalid-content", "truncated", "duplicate"])
def test_invalid_audio_and_incomplete_uploads_are_never_queued(http, monkeypatch, kind):
    def invalid(_):
        raise ValueError("The uploaded file does not contain supported audio.")
    if kind == "invalid-content":
        monkeypatch.setattr("callscribe.uploads.probe_audio", invalid)
        body, content_type = multipart(content=b"<script>not audio</script>")
    elif kind == "truncated":
        body, content_type = multipart()
        body = body[:-20]
    else:
        body, content_type = multipart()
        boundary = b"------callscribe-test"
        body = body.replace(boundary + b"--\r\n", b"\r\n") + multipart()[0]
    status, _, _ = request(http.server_port, "POST", "/upload", body,
                           {"Content-Type": content_type, "X-CallScribe-Token": http.config.upload_token})
    assert status == 400
    assert http.jobs.all() == []
    assert list((http.config.working_dir / "uploads").iterdir()) == []


def test_ffprobe_checks_content_and_disallows_network_protocols(tmp_path, monkeypatch):
    from callscribe import uploads
    file = tmp_path / "audio.wav"
    file.write_bytes(b"invalid")
    calls = []
    def ffprobe(args, **kwargs):
        calls.append((args, kwargs))
        return SimpleNamespace(returncode=0, stdout=b'{"streams":[{"codec_type":"video","codec_name":"png"}]}')
    monkeypatch.setattr(uploads.subprocess, "run", ffprobe)
    with pytest.raises(ValueError, match="does not contain"):
        probe_audio(file)
    args, kwargs = calls[0]
    assert args[args.index("-protocol_whitelist") + 1] == "file,pipe"
    assert "-format_whitelist" in args and kwargs["timeout"] == 15
    monkeypatch.setattr(uploads.subprocess, "run", lambda *_a, **_k: SimpleNamespace(returncode=0,
        stdout=b'{"streams":[{"codec_type":"audio","codec_name":"pcm_s16le"}]}'))
    probe_audio(file)


def test_rules_api_sync_and_token_regeneration_persist(http):
    ui = {"X-CallScribe-UI": http.ui_secret, "Content-Type": "application/json"}
    token = http.config.upload_token
    phone = {"X-CallScribe-Token": token, "Content-Type": "application/json"}
    rules = {"apps": ["whatsapp", "zoom"], "mode": "allowlist", "record_unknown": False,
             "entries": [{"number": "98765 43210"}], "default_country_code": "+91", "ask_seconds": 5, "ask_default": "skip"}
    assert request(http.server_port, "PUT", "/api/rules", json.dumps(rules).encode(), ui)[0] == 200
    assert Config.load(http.config.config_path).rules.entries == ({"number": "+919876543210"},)
    status, body, _ = request(http.server_port, "GET", "/sync/rules", headers=phone)
    assert status == 200 and json.loads(body)["rules"]["mode"] == "allowlist"
    rules["mode"] = "blocklist"
    assert request(http.server_port, "PUT", "/sync/rules", json.dumps(rules).encode(), phone)[0] == 200
    assert http.config.rules.mode == "blocklist"
    assert request(http.server_port, "POST", "/api/settings/token/regenerate", headers=ui)[0] == 200
    assert http.config.upload_token != token
    assert Config.load(http.config.config_path).upload_token == http.config.upload_token
    assert request(http.server_port, "GET", "/sync/rules", headers=phone)[0] == 401


def test_settings_reject_blank_token_and_preserve_rules(http):
    before = http.config.config_path.read_bytes()
    status, _, _ = request(http.server_port, "PATCH", "/api/settings", b'{"upload_token":""}',
                           {"X-CallScribe-UI": http.ui_secret, "Content-Type": "application/json"})
    assert status == 400
    assert http.config.config_path.read_bytes() == before


@pytest.mark.parametrize("note_id", ["..%2Fconfig", "..%5Cconfig", "%2Fetc%2Fpasswd", "%2e%2e", "%00", "."])
def test_phone_note_ids_cannot_traverse_paths(http, note_id):
    assert request(http.server_port, "GET", "/notes/" + note_id,
                   headers={"X-CallScribe-Token": http.config.upload_token})[0] == 404


def test_tls_pin_persists_and_lan_cannot_serve_desktop_controls(tmp_path):
    config = Config(call_notes_dir=tmp_path, server_host="127.0.0.1", server_port=0)
    with running(make_server(config, FakeProcessor(tmp_path))) as ui:
        assert ui.server_address[0] == "127.0.0.1"
        assert ui.server_port != ui.phone_port
        identity = ensure_identity(tmp_path)
        assert ensure_identity(tmp_path).sha256 == identity.sha256
        context = ssl.create_default_context(cafile=str(identity.certificate))
        connection = HTTPSConnection("127.0.0.1", ui.phone_port, context=context, timeout=3)
        try:
            connection.connect()
            pin = ":".join(f"{byte:02X}" for byte in hashlib.sha256(connection.sock.getpeercert(binary_form=True)).digest())
            assert pin == identity.sha256
            for path, headers, expected in [("/health", {}, 200), ("/api/settings", {"X-CallScribe-UI": ui.ui_secret}, 403),
                                             ("/", {}, 403), ("/logo.png", {}, 403), ("/favicon.ico", {}, 403),
                                             ("/sync/rules", {}, 401),
                                             ("/sync/rules", {"X-CallScribe-Token": config.upload_token}, 200)]:
                connection.request("GET", path, headers=headers)
                response = connection.getresponse()
                assert response.status == expected
                response.read()
        finally:
            connection.close()
        assert_posix_mode(identity.key, 0o600)
        assert_posix_mode(identity.certificate.parent, 0o700)
        plaintext = HTTPConnection("127.0.0.1", ui.phone_port, timeout=2)
        try:
            with pytest.raises((OSError, ConnectionError)):
                plaintext.request("GET", "/health")
                plaintext.getresponse()
        finally:
            plaintext.close()


def test_plain_http_cannot_bind_lan(tmp_path):
    with pytest.raises(ValueError, match="loopback"):
        CallScribeHTTPServer(("0.0.0.0", 0), Config(call_notes_dir=tmp_path), FakeProcessor(tmp_path))


def test_startup_repairs_permissions_without_following_symlinks(tmp_path):
    root = tmp_path / "notes"
    root.mkdir(mode=0o755)
    child = root / "nested"
    child.mkdir(mode=0o755)
    note = child / "private.md"
    note.write_text("private")
    note.chmod(0o644)
    outside = tmp_path / "outside.txt"
    outside.write_text("outside")
    outside.chmod(0o644)
    outside_mode = outside.stat().st_mode
    (root / "linked").symlink_to(outside)
    Config(call_notes_dir=root).ensure_dirs()
    assert note.read_text() == "private"
    assert outside.read_text() == "outside"
    assert (root / "linked").is_symlink()
    assert outside.stat().st_mode == outside_mode
    assert_posix_mode(root, 0o700)
    assert_posix_mode(child, 0o700)
    assert_posix_mode(note, 0o600)
    assert_posix_mode(outside, 0o644)


def test_rotated_logs_remain_private_and_do_not_follow_symlinks(tmp_path):
    import logging
    from callscribe.logging_setup import PrivateRotatingFileHandler, configure_logging

    path = tmp_path / "rotating.log"
    handler = PrivateRotatingFileHandler(path, maxBytes=30, backupCount=2, encoding="utf-8")
    try:
        for _ in range(5):
            handler.emit(logging.LogRecord("callscribe", logging.ERROR, __file__, 0, "diagnostic event", (), None))
    finally:
        handler.close()
    assert len(list(tmp_path.glob("rotating.log*"))) == 3
    for file in tmp_path.glob("rotating.log*"):
        assert "diagnostic event" in file.read_text()
        assert_posix_mode(file, 0o600)
    (tmp_path / "callscribe.log").symlink_to(path)
    with pytest.raises(ValueError, match="symbolic link"):
        configure_logging(tmp_path)


def test_retention_is_opt_in_keeps_notes_recent_audio_and_active_files(tmp_path):
    old, recent, protected = [tmp_path / name for name in ["old.wav", "recent.wav", "active.wav"]]
    for path in (old, recent, protected):
        path.write_bytes(b"audio")
    note = tmp_path / "old.md"
    note.write_text("transcript")
    for path in (old, protected, note):
        os.utime(path, (1, 1))
    now = 10 * 86400
    assert retain_audio(tmp_path, 0, now=now) == 0
    assert old.exists()
    assert retain_audio(tmp_path, 2, protected=[protected], now=now) == 1
    assert not old.exists()
    assert recent.exists() and protected.exists() and note.exists()


def test_javascript_renders_transcript_xss_as_escaped_text(http, tmp_path):
    node = shutil.which("node")
    if node is None:
        pytest.skip("Node.js is not installed; it is required to execute the bundled JavaScript renderer")
    path = note(tmp_path / "2026-12-10_12-00_Test.md", transcript="[00:00] You: <script>alert(1)</script>")
    status, body, _ = request(http.server_port, "GET", f"/api/calls/{path.stem}", headers={"X-CallScribe-UI": http.ui_secret})
    assert status == 200
    call = json.loads(body)
    script = Path(__file__).parents[1] / "callscribe/web/app.js"
    harness = r'''
const fs = require("fs"), vm = require("vm");
const input = JSON.parse(fs.readFileSync(0, "utf8"));
const elements = new Map();
function element(id) {
  if (!elements.has(id)) elements.set(id, { innerHTML: "", value: "", hidden: false, checked: false,
    classList: {toggle(){}}, setAttribute(){}, removeAttribute(){}, addEventListener(){}, focus(){},
    querySelectorAll(){return []}, selectedOptions:[{textContent:"Everyone"}] });
  return elements.get(id);
}
const context = { document:{getElementById:element, querySelectorAll:()=>[], addEventListener(){}, hidden:false,
 createTreeWalker:()=>({nextNode:()=>false})}, NodeFilter:{SHOW_TEXT:4},
 navigator:{userAgent:"Mac"}, location:{hash:"#ui=test-secret", pathname:"/", search:""}, history:{replaceState(){}},
 URLSearchParams, URL:{createObjectURL:()=>"blob:mock",revokeObjectURL(){}}, console, setTimeout(){}, clearTimeout(){}, window:{addEventListener(){}},
 fetch:async(path, options)=>({ok:true, blob:async()=>null, json:async()=>path.includes("/api/calls/") ? input : path.includes("/api/rules") ?
 {rules:{apps:[],mode:"everyone",record_unknown:true,entries:[],default_country_code:"+91",ask_seconds:10,ask_default:"skip"},apps:[]} :
 path.includes("/api/settings") ? {settings:{upload_max_mb:200}} : {calls:[], levels:{you:0,them:0}, ollama:{},loopback:{}} }) };
vm.createContext(context);
vm.runInContext(fs.readFileSync(require("path").join(require("path").dirname(process.argv[1]), "i18n.js"),"utf8"), context);
vm.runInContext(fs.readFileSync(process.argv[1],"utf8"), context);
vm.runInContext('state.selected = "test"; state.view = "detail"; refreshDetail()', context).then(()=>{
 const html = element("detail-view").innerHTML;
 if (html.includes("<script>alert(1)</script>") || !html.includes("&lt;script&gt;alert(1)&lt;/script&gt;")) process.exit(1);
});
'''
    # Allow cold Node startup on hosted runners, especially Windows.
    timeout = 60 if os.environ.get("CI") else 20
    result = subprocess.run([node, "-e", harness, str(script)], input=json.dumps(call), capture_output=True, text=True, timeout=timeout)
    assert result.returncode == 0, result.stderr
