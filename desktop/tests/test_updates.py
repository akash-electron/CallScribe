"""No release HTTP, installers, native UI, owner notes or fixed ports are used."""

import hashlib
import io
import json
from pathlib import Path
import plistlib
import shutil
import subprocess
import threading
from types import SimpleNamespace
from urllib.error import HTTPError, URLError
from urllib.request import Request

import pytest

from callscribe import __version__, updates
from callscribe.config import Config, SettingsValidationError
from callscribe.server import UploadJob
from callscribe.tray import TrayApp
from test_server import request as raw_request
from test_window_api import json_request, server  # noqa: F401


PAYLOAD = b"synthetic installer, never executed" * 30000
ASSET = "CallScribe-macOS-arm64.dmg"
PREFIX = "https://github.com/akash-electron/CallScribe-releases/releases/download/v0.1.5/"


def release(**changes):
    return {"tag_name": "v0.1.5", "draft": False, "prerelease": False,
            "body": "What's new\n<script>untrusted release notes</script>",
            "assets": [{"name": name, "browser_download_url": PREFIX + name, "size": len(PAYLOAD)}
                       for name in (ASSET, "SHA256SUMS.txt")], **changes}


@pytest.fixture(autouse=True)
def no_release_network(monkeypatch):
    def forbidden(*_args, **_kwargs):
        pytest.fail("Updater made a real HTTP request")
    monkeypatch.setattr(updates, "open_https", forbidden)


class FakeHTTP:
    def __init__(self, data=None, checksum=None):
        self.calls = []
        self.data = release() if data is None else data
        self.manifest = (checksum or hashlib.sha256(PAYLOAD).hexdigest()) + "  " + ASSET + "\n"
        self.error = None
        self.before_response = lambda _url: None

    def __call__(self, request, *, timeout):
        assert timeout == updates.HTTP_TIMEOUT and timeout > 0
        assert request.get_method() == "GET"
        assert request.get_header("User-agent") == "CallScribe-Updater"
        assert not request.has_header("Authorization")
        self.calls.append(request.full_url)
        self.before_response(request.full_url)
        if self.error:
            raise self.error
        responses = {updates.LATEST_URL: json.dumps(self.data).encode(),
                     PREFIX + "SHA256SUMS.txt": self.manifest.encode(), PREFIX + ASSET: PAYLOAD}
        assert request.full_url in responses
        return io.BytesIO(responses[request.full_url])


def wait_worker(checker):
    assert checker._worker is not None
    checker._worker.join(3)
    assert not checker._worker.is_alive()


@pytest.fixture
def checker(tmp_path):
    http, activity, now, installed = FakeHTTP(), [False], [1000.0], []
    config = Config(call_notes_dir=tmp_path)
    checker = updates.UpdateChecker(config, busy=lambda: activity[0], lock=threading.RLock(),
                                    install=lambda path, tag: installed.append((path, tag, path.read_bytes())),
                                    opener=http, clock=lambda: now[0], system="Darwin", arch="arm64")
    checker.http, checker.activity, checker.now, checker.installed = http, activity, now, installed
    yield checker
    checker.installing = False  # our fake installer has finished using the temp file
    checker.stop()


@pytest.mark.parametrize("older,newer", [
    ("0.1.4", "v0.1.5"), ("0.1.9", "v0.1.10"), ("0.9.0", "v0.10.0"),
    ("1.99.99", "2.0.0"), ("1.0.0-alpha", "1.0.0-alpha.1"),
    ("1.0.0-alpha.2", "1.0.0-alpha.10"), ("1.0.0-1", "1.0.0-alpha"),
    ("1.0.0-beta", "1.0.0-rc.1"), ("1.0.0-rc.1", "1.0.0"),
])
def test_semver_precedence(older, newer):
    assert updates.version_key(older) < updates.version_key(newer)


def test_semver_metadata_does_not_change_precedence():
    assert updates.version_key("v1.2.3+build.9") == updates.version_key("1.2.3+build.10")


@pytest.mark.parametrize("invalid", ["1.2", "01.2.3", "1.02.3", "1.2.03", "1.2.3-01", "1.2.3.4", "1.2.3-", "v1.2.3\n"])
def test_invalid_semver_is_rejected(invalid):
    with pytest.raises(ValueError):
        updates.version_key(invalid)


@pytest.mark.parametrize("system,arch,name", [
    ("Darwin", "arm64", ASSET), ("Darwin", "aarch64", ASSET),
    ("Darwin", "x86_64", "CallScribe-macOS-x86_64.dmg"),
    ("Windows", "AMD64", "CallScribe-Windows-Setup.exe"),
])
def test_platform_asset_selection(system, arch, name, monkeypatch):
    monkeypatch.setattr(updates.platform, "system", lambda: system)
    monkeypatch.setattr(updates.platform, "machine", lambda: arch)
    assert updates.asset_name() == name


@pytest.mark.parametrize("system,arch", [("Linux", "x86_64"), ("Darwin", "unknown")])
def test_unsupported_platform_is_refused(system, arch):
    with pytest.raises(ValueError):
        updates.asset_name(system, arch)


@pytest.mark.parametrize("changes", [
    {"draft": True}, {"prerelease": True}, {"tag_name": "v0.1.5-rc.1"},
    {"tag_name": "v0.1.4"}, {"tag_name": "v0.1.3"}, {"assets": []},
])
def test_unreleased_older_and_incomplete_releases_are_not_offered(changes):
    assert updates.newer_release(release(**changes), "0.1.4", "Darwin", "arm64") is None


def test_assets_must_use_https_and_the_same_repository_and_tag():
    for url in ("http://github.com/installer", "https://attacker.example/installer", PREFIX.replace("v0.1.5", "v0.1.6") + ASSET):
        data = release()
        data["assets"][0]["browser_download_url"] = url
        with pytest.raises(ValueError, match="same GitHub release"):
            updates.newer_release(data, "0.1.4", "Darwin", "arm64")
    redirects = updates.HTTPSRedirects()
    with pytest.raises(ValueError, match="HTTPS"):
        redirects.redirect_request(Request(PREFIX + ASSET), None, 302, "Found", {}, "http://attacker.example/file")


def test_launch_ten_seconds_daily_cadence_and_persisted_time(checker):
    assert checker.config.auto_update_check is True and checker.http.calls == []
    checker.now[0] += 9
    checker.tick()
    assert checker.http.calls == []
    checker.now[0] += 1
    checker.tick()
    wait_worker(checker)
    assert checker.http.calls == ["https://api.github.com/repos/akash-electron/CallScribe-releases/releases/latest"]
    assert checker.snapshot()["version"] == "v0.1.5"
    loaded = Config.load(checker.config.config_path)
    assert loaded.update_last_checked == checker.now[0]
    checker.now[0] += updates.DAY - 1
    checker.tick()
    assert len(checker.http.calls) == 1
    checker.now[0] += 1
    checker.tick()
    wait_worker(checker)
    assert len(checker.http.calls) == 2
    # A new launch still checks after 10s even if it checked earlier that day.
    restarted = updates.UpdateChecker(loaded, busy=lambda: False, lock=threading.RLock(),
                                      install=lambda *_: None, opener=checker.http, clock=lambda: checker.now[0],
                                      system="Darwin", arch="arm64")
    checker.now[0] += 10
    restarted.tick()
    wait_worker(restarted)
    restarted.stop()
    assert len(checker.http.calls) == 3


def test_opt_out_roundtrip_still_allows_manual_check(checker):
    checker.config = checker.config.with_settings({"auto_update_check": False})
    checker.config.save()
    assert Config.load(checker.config.config_path).auto_update_check is False
    checker.now[0] += updates.DAY
    checker.tick()
    assert checker.http.calls == []
    checker.check_now()
    wait_worker(checker)
    assert checker.snapshot()["available"]
    with pytest.raises(SettingsValidationError):
        checker.config.with_settings({"auto_update_check": "false"})


@pytest.mark.parametrize("error", [URLError("offline"), TimeoutError(), HTTPError(updates.LATEST_URL, 403, "rate limit", {}, None), HTTPError(updates.LATEST_URL, 429, "rate limit", {}, None)])
def test_offline_rate_limit_and_timeout_are_log_only(checker, caplog, error):
    checker.http.error = error
    with caplog.at_level("INFO"):
        checker.check_now()
        wait_worker(checker)
    assert "Update check skipped" in caplog.text
    assert checker.snapshot()["error"] is None
    assert checker.snapshot()["last_checked"] == checker.now[0]
    assert not checker.snapshot()["available"]


def test_recording_defers_check_offer_and_install(checker):
    checker.activity[0] = True
    checker.check_now()
    assert checker.http.calls == [] and checker.snapshot()["state"] == "deferred"
    checker.activity[0] = False
    checker.tick()
    wait_worker(checker)
    assert checker.snapshot()["available"]
    checker.activity[0] = True
    assert checker.snapshot()["available"] is False
    assert checker.snapshot()["version"] is None and checker.snapshot()["notes"] == ""
    checker.update_now()  # stale UI click is queued rather than starting a download
    assert checker.http.calls == [updates.LATEST_URL] and not checker.installed
    checker.activity[0] = False
    checker.tick()
    wait_worker(checker)
    assert len(checker.installed) == 1


def test_release_response_during_recording_is_hidden_until_idle(checker):
    checker.http.before_response = lambda _url: checker.activity.__setitem__(0, True)
    checker.check_now()
    wait_worker(checker)
    assert checker.release and not checker.snapshot()["available"]
    checker.activity[0] = False
    assert checker.snapshot()["available"]


def test_checksum_verified_temp_download_with_progress(checker):
    checker.check_now()
    wait_worker(checker)
    checker.update_now()
    wait_worker(checker)
    path, tag, data = checker.installed[0]
    assert path.name == ASSET and path.parent.name.startswith("callscribe-update-")
    assert not path.is_relative_to(checker.config.call_notes_dir)
    assert tag == "v0.1.5" and data == PAYLOAD
    assert checker.snapshot()["completed"] == checker.snapshot()["total"] == len(PAYLOAD)
    checker.stop()
    assert path.exists(), "Installer download must outlive app shutdown"


@pytest.mark.parametrize("manifest", ["0" * 64 + "  " + ASSET + "\n", "missing checksum", "duplicate"])
def test_bad_sha_or_missing_or_duplicate_checksum_refuses_installer(checker, manifest):
    checker.check_now()
    wait_worker(checker)
    checker.http.manifest = checker.http.manifest * 2 if manifest == "duplicate" else manifest
    checker.update_now()
    wait_worker(checker)
    assert checker.installed == [] and not checker.installing
    assert checker.snapshot()["state"] == "error" and checker.snapshot()["error"]
    assert checker._directory is None
    if manifest.startswith("0"):
        assert "SHA-256 mismatch" in checker.snapshot()["error"]


def test_processing_started_during_download_defers_verified_handoff(checker):
    checker.check_now()
    wait_worker(checker)
    checker.http.before_response = lambda url: checker.activity.__setitem__(0, url.endswith(ASSET))
    checker.update_now()
    wait_worker(checker)
    assert checker._verified and checker._verified.exists()
    assert not checker.installed and not checker.snapshot()["available"]
    assert checker.snapshot()["state"] == "deferred"
    checker.activity[0] = False
    checker.tick()
    wait_worker(checker)
    assert len(checker.installed) == 1 and len(checker.http.calls) == 3


def test_recording_started_during_manifest_fetch_defers_download(checker):
    checker.check_now()
    wait_worker(checker)
    checker.http.before_response = lambda url: checker.activity.__setitem__(0, url.endswith(".txt"))
    checker.update_now()
    wait_worker(checker)
    assert PREFIX + ASSET not in checker.http.calls
    assert not checker.installed and checker.snapshot()["state"] == "deferred"
    checker.activity[0] = False
    checker.http.before_response = lambda _: None
    checker.tick()
    wait_worker(checker)
    assert len(checker.installed) == 1


def test_duplicate_checks_share_one_worker(checker):
    entered, finish = threading.Event(), threading.Event()
    def block(_url):
        entered.set()
        assert finish.wait(2)
    checker.http.before_response = block
    try:
        checker.check_now()
        assert entered.wait(2)
        checker.check_now()
        checker.tick()
    finally:
        finish.set()
        wait_worker(checker)
    assert checker.http.calls == [updates.LATEST_URL]


def test_update_api_is_authenticated_and_processing_jobs_defer(server):
    http = FakeHTTP()
    server.updates.opener = http
    server.updates.system, server.updates.arch = "Darwin", "arm64"
    for method, endpoint in [("GET", "/api/updates"), ("POST", "/api/updates/check"), ("POST", "/api/updates/install")]:
        assert raw_request(server.server_port, method, endpoint, b"{}", {"Content-Type": "application/json"})[0] == 401
    assert http.calls == []
    server.jobs.add(UploadJob("pending", Path("synthetic.wav")))
    status, data = json_request(server, "POST", "/api/updates/check", {})
    assert status == 202 and data["state"] == "deferred" and http.calls == []
    server.jobs.update("pending", status="ready")
    server.updates.tick()
    wait_worker(server.updates)
    assert json_request(server, "GET", "/api/updates")[1]["available"]
    server.jobs.update("pending", status="processing")
    status, data = json_request(server, "POST", "/api/updates/install", {})
    assert status == 202 and data["state"] == "deferred"
    assert not json_request(server, "GET", "/api/status")[1]["updates"]["available"]
    assert http.calls == [updates.LATEST_URL]


def test_installer_reservation_blocks_new_recording_and_processing(server):
    server.updates.installing = True
    try:
        with pytest.raises(RuntimeError, match="quitting"):
            server.submit_file(Path("never opened.wav"))
        with pytest.raises(RuntimeError, match="quitting"):
            server.setup_action({"action": "task", "kind": "microphone"})
        server.controller = SimpleNamespace(start_recording=lambda *_: pytest.fail("Recording started during installer handoff"))
        assert json_request(server, "POST", "/api/recording/start", {})[0] == 409
    finally:
        server.updates.installing = False
        server.controller = None


@pytest.mark.parametrize("system", ["Windows", "Darwin"])
def test_handoff_without_an_installed_app_opens_wizard_or_finder_then_quits(tmp_path, monkeypatch, system):
    events = []
    application = TrayApp.__new__(TrayApp)
    application.quit = lambda: events.append(("quit",))
    application.http_server = SimpleNamespace(updates=SimpleNamespace(installing=True))
    monkeypatch.setattr("callscribe.tray.platform.system", lambda: system)
    monkeypatch.setattr("callscribe.self_update.subprocess.Popen", lambda command, **kwargs: events.append(("spawn", command, kwargs)))
    volume = str(tmp_path / "mounted-update")
    def run(command, **kwargs):
        assert kwargs["check"] and kwargs["timeout"] > 0
        events.append(("run", command))
        return SimpleNamespace(stdout=plistlib.dumps({"system-entities": [{"mount-point": volume}]}))
    monkeypatch.setattr("callscribe.tray.subprocess.run", run)
    path = tmp_path / ("CallScribe-Windows-Setup.exe" if system == "Windows" else ASSET)
    application.install_update(path, "v0.1.5")
    assert events[-1] == ("quit",)
    if system == "Windows":
        assert events[0][1] == [str(path)]  # no /SILENT or /VERYSILENT
    else:
        assert events[0][1][:2] == ["hdiutil", "attach"]
        assert events[1][1] == ["open", "-a", "Finder", volume]
        assert events[2][1][0] == "osascript" and "After it quits, drag CallScribe" in events[2][1][-1]


def test_tray_update_offer_disappears_during_activity(checker):
    application = TrayApp.__new__(TrayApp)
    application.http_server = SimpleNamespace(updates=checker)
    checker.check_now()
    wait_worker(checker)
    assert application.update_available()
    checker.activity[0] = True
    assert not application.update_available()


def test_versions_match_package_metadata():
    import tomllib
    metadata = tomllib.loads((Path(__file__).resolve().parents[1] / "pyproject.toml").read_text())
    assert __version__ == metadata["project"]["version"] == "0.1.4"


def test_update_ui_hides_offers_while_busy_and_renders_untrusted_notes_as_text():
    node = shutil.which("node")
    if node is None:
        pytest.skip("Node.js is required to execute the bundled UI")
    script = Path(__file__).resolve().parents[1] / "callscribe/web/app.js"
    harness = r'''
const fs = require("fs"), vm = require("vm"), assert = require("assert");
const elements = new Map();
function element(id) {
  if (!elements.has(id)) elements.set(id, {innerHTML:"", textContent:"", value:"", hidden:false, checked:false,
    listeners:{}, classList:{toggle(){}}, setAttribute(){}, removeAttribute(){}, focus(){}, querySelectorAll(){return []},
    selectedOptions:[{textContent:"Everyone"}], addEventListener(name, fn){this.listeners[name]=fn},
    showModal(){this.open=true}, close(){this.open=false} });
  return elements.get(id);
}
const context = {document:{getElementById:element, querySelectorAll:()=>[], addEventListener(){}, hidden:false,
  createTreeWalker:()=>({nextNode:()=>false})}, NodeFilter:{SHOW_TEXT:4},
  navigator:{userAgent:"Mac"}, location:{hash:"#ui=isolated", pathname:"/", search:""}, history:{replaceState(){}},
  URLSearchParams, console, setTimeout(){}, clearTimeout(){}, window:{addEventListener(){}},
  fetch:async(path)=>({ok:true,json:async()=>path.includes("/api/rules") ?
    {rules:{apps:[],mode:"everyone",record_unknown:true,entries:[],default_country_code:"+91",ask_seconds:10,ask_default:"skip"},apps:[]} :
    path.includes("/api/settings") ? {settings:{upload_max_mb:200}} : {calls:[], levels:{you:0,them:0},ollama:{},loopback:{}} })};
vm.createContext(context);
vm.runInContext(fs.readFileSync(require("path").join(require("path").dirname(process.argv[1]),"i18n.js"),"utf8"),context);
vm.runInContext(fs.readFileSync(process.argv[1],"utf8"),context);
const update={current_version:"0.1.4",state:"available",available:true,busy:false,version:"v0.1.5",
  notes:'<img src=x onerror="alert(1)">',last_checked:1000,completed:0,total:100};
context.update=update;
vm.runInContext("renderUpdates(update)",context);
assert.equal(element("update-banner").hidden,false);
assert.equal(element("update-heading").textContent,"Update available · v0.1.5");
assert.equal(element("app-version").textContent,"0.1.4");
element("update-notes").listeners.click();
assert.equal(element("update-release-notes").innerHTML,"");
assert.equal(element("update-release-notes").textContent,update.notes);
assert.equal(element("update-notes-dialog").open,true);
update.busy=true; update.available=false; update.version=null; update.state="deferred";
vm.runInContext("renderUpdates(update)",context);
assert.equal(element("update-banner").hidden,true);
assert.equal(element("update-notes-dialog").open,false);
assert.ok(element("update-check-status").textContent.includes("idle"));
update.busy=false; update.state="downloading"; update.available=true; update.completed=40;
vm.runInContext("renderUpdates(update)",context);
assert.equal(element("install-update").disabled,true);
assert.equal(element("update-progress").value,40);
assert.equal(element("update-progress").hidden,false);
'''
    result = subprocess.run([node, "-e", harness, str(script)], capture_output=True, text=True, timeout=30)
    assert result.returncode == 0, result.stderr
