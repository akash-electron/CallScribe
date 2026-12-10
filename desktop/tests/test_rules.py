from dataclasses import replace
from types import SimpleNamespace

import pytest

from callscribe.app_catalog import APPS, app_for_process
from callscribe.callers import caller_from_title
from callscribe.config import Config
from callscribe.rules import Caller, ConsentGate, DetectedCall, RecordingRules, normalize_number


@pytest.mark.parametrize("process,system,expected", [
    ("WhatsApp", "Darwin", "whatsapp"), ("zoom.us", "Darwin", "zoom"),
    ("Microsoft Teams", "Darwin", "teams"), ("FaceTime", "Darwin", "facetime"),
    ("Slack", "Darwin", "slack"), ("Telegram", "Darwin", "telegram"), ("Discord", "Darwin", "discord"),
    *[(name, "Darwin", "meet") for name in ["Google Chrome", "Microsoft Edge", "Safari", "Arc", "Firefox"]],
    (r"C:#Users#user#AppData#Local#WhatsApp#WhatsApp.exe", "Windows", "whatsapp"),
    ("5319275A.WhatsAppDesktop_cv1g1gvanyjgm", "Windows", "whatsapp"),
    (r"C:\Program Files\Zoom\bin\Zoom.exe", "Windows", "zoom"),
    ("MSTeams_8wekyb3d8bbwe", "Windows", "teams"), ("ms-teams.exe", "Windows", "teams"),
    ("slack.exe", "Windows", "slack"), ("Telegram.exe", "Windows", "telegram"), ("Discord.exe", "Windows", "discord"),
    *[(name, "Windows", "meet") for name in ["chrome.exe", "msedge.exe", "safari.exe", "arc.exe", "firefox.exe"]],
    ("not-whatsapp.exe", "Windows", None), ("Other app", "Darwin", None),
])
def test_os_process_mapping(process, system, expected):
    app = app_for_process(process, system)
    assert (app.id if app else None) == expected


@pytest.mark.parametrize("number,expected", [
    ("98765 43210", "+919876543210"), ("+91 (98765) 43210", "+919876543210"),
    ("0091-98765-43210", "+919876543210"), ("tel:+1 650-253-0000", "+16502530000"),
    ("123", None), ("Priya 98765 43210", None), ("Unknown caller", None), (None, None),
])
def test_number_normalization(number, expected):
    assert normalize_number(number) == expected


@pytest.mark.parametrize("mode,match,unknown", [
    ("everyone", "record", "record"), ("blocklist", "skip", "record"),
    ("allowlist", "record", "skip"), ("ask", "ask", "ask"),
])
def test_mode_name_number_matching_and_unknown(mode, match, unknown):
    rules = RecordingRules.from_dict({"mode": mode, "entries": [{"name": "Priya Kapoor", "number": "98765 43210"}]})
    assert rules.decide(Caller(name="  PRIYA   Kapoor  ")) == match
    assert rules.decide(Caller(number="+91 98765 43210")) == match
    assert rules.decide(Caller()) == unknown
    assert replace(rules, record_unknown=False).decide(Caller(name="Unknown caller")) == "skip"
    assert rules.decide(Caller(name="Priya Kapoor Jr")) == ("record" if mode in {"everyone", "blocklist"} else "ask" if mode == "ask" else "skip")


@pytest.mark.parametrize("value", [
    {"mode": "invalid"}, {"record_unknown": "yes"}, {"apps": ["unrecognized"]}, {"ask_seconds": True},
    {"ask_seconds": 0}, {"ask_default": "ask"}, {"default_country_code": "+999"}, {"entries": [{"number": "123"}]},
    {"entries": [{"name": "Unknown caller"}]}, {"entries": [{"name": "bad\nname"}]}, {"unexpected": 1},
])
def test_invalid_rules_rejected(value):
    with pytest.raises(ValueError):
        RecordingRules.from_dict(value)


def test_consent_timeout_skip_latch_and_expired_choices():
    now = [0.0]
    gate = ConsentGate(clock=lambda: now[0])
    rules = RecordingRules(mode="ask")
    first = DetectedCall("whatsapp", Caller(name="Priya"))
    assert gate.observe(first, rules) == "ask"
    first_id = gate.id
    assert gate.pending(rules)["remaining"] == 10
    now[0] = 10
    assert gate.observe(first, rules) == "skip"
    with pytest.raises(RuntimeError):
        gate.choose(first_id, "record")
    now[0] = 100
    assert gate.observe(first, rules) == "skip"
    assert gate.observe(None, rules) == "skip"
    assert gate.observe(first, rules) == "ask"
    assert gate.id != first_id
    gate.choose(gate.id, "record")
    assert gate.observe(first, rules) == "record"
    second = DetectedCall("whatsapp", Caller(name="Akash"))
    assert gate.observe(second, rules) == "ask"
    with pytest.raises(RuntimeError):
        gate.choose(first_id, "record")


def test_configured_timeout_can_record_and_unselected_other_never_auto_records():
    now = [0.0]
    gate = ConsentGate(clock=lambda: now[0])
    rules = RecordingRules(apps=("zoom", "other"), mode="ask", ask_seconds=5, ask_default="record")
    assert gate.observe(DetectedCall("whatsapp"), rules) == "skip"
    assert gate.observe(DetectedCall("other"), rules) == "skip"
    assert gate.observe(DetectedCall("zoom"), rules) == "ask"
    now[0] = 5
    assert gate.observe(DetectedCall("zoom"), rules) == "record"


@pytest.mark.parametrize("title,app,name,number", [
    ("Priya - WhatsApp", "whatsapp", "Priya", None),
    ("WhatsApp - Incoming video call from Priya", "whatsapp", "Priya", None),
    ("+91 98765 43210 — WhatsApp", "whatsapp", None, "+919876543210"),
    ("Meeting with Priya - Zoom", "zoom", "Priya", None),
    ("Priya — Microsoft Teams", "teams", "Priya", None),
    ("FaceTime - Priya", "facetime", "Priya", None),
    ("WhatsApp", "whatsapp", None, None), ("Zoom Meeting", "zoom", None, None),
    ("Meet - abc-defg-hij", "meet", None, None),
])
def test_window_caller_extraction(title, app, name, number):
    assert caller_from_title(title, app) == Caller(name, number)


def test_rules_persist_as_toml_without_losing_security_options(tmp_path):
    rules = RecordingRules.from_dict({"apps": ["whatsapp", "zoom"], "mode": "allowlist", "record_unknown": False,
                                      "entries": [{"name": "Priya", "number": "9876543210"}]})
    config = Config(call_notes_dir=tmp_path, rules=rules, audio_retention_days=14, upload_max_mb=100)
    loaded = Config.load(config.save())
    assert loaded.rules == rules
    assert loaded.upload_token == config.upload_token
    assert loaded.audio_retention_days == 14 and loaded.upload_max_mb == 100


@pytest.fixture
def app(tmp_path, monkeypatch):
    from callscribe import tray
    monkeypatch.setattr(tray, "notify", lambda *_: None)
    application = tray.TrayApp(Config(call_notes_dir=tmp_path, server_host="127.0.0.1", server_port=0))
    application._auto_detect_enabled = True
    yield application
    application.shutdown()


def test_skipped_unknown_unselected_and_pending_calls_never_open_mic(app, monkeypatch):
    from callscribe import tray
    monkeypatch.setattr(tray, "auto_call_active", lambda selected: "whatsapp" in selected)
    monkeypatch.setattr(tray, "detected_app_id", lambda selected: "whatsapp" if "whatsapp" in selected else None)
    monkeypatch.setattr(tray, "read_caller", lambda *_: Caller(name="Priya"))
    monkeypatch.setattr(app.recorder, "start", lambda *_: pytest.fail("Skipped call opened microphone"))
    for rules in [RecordingRules(mode="blocklist", entries=({"name": "Priya"},)),
                  RecordingRules(mode="allowlist"), RecordingRules(mode="ask"), RecordingRules(apps=("zoom",))]:
        app.config.rules = rules
        app.rules_changed()
        app._observe_call()
        assert app._auto_start() is False
    app.config.rules = RecordingRules(record_unknown=False)
    app.rules_changed()
    monkeypatch.setattr(tray, "read_caller", lambda *_: Caller())
    app._observe_call()
    assert app._auto_start() is False


def test_prompt_record_and_call_end_recheck_before_choice(app, monkeypatch):
    from callscribe import tray
    active = [True]
    monkeypatch.setattr(tray, "auto_call_active", lambda *_: active[0])
    monkeypatch.setattr(tray, "detected_app_id", lambda *_: "whatsapp")
    monkeypatch.setattr(tray, "read_caller", lambda *_: Caller(name="Priya"))
    app.config.rules = RecordingRules(mode="ask")
    app._observe_call()
    assert app._auto_start() is False
    call_id = app.recording_status()["consent"]["id"]
    started = []
    monkeypatch.setattr(app, "start_recording", lambda name: started.append(name))
    app.recorder.files = SimpleNamespace(mic_only=False)
    app.resolve_consent(call_id, "record")
    assert app._auto_start() is True
    assert started == ["WhatsApp Desktop"]
    app.rules_changed()
    app._observe_call()
    old_id = app.consent.id
    active[0] = False
    with pytest.raises(RuntimeError):
        app.resolve_consent(old_id, "record")
    assert len(started) == 1


def test_mac_process_attribution_excludes_unselected_microphone(monkeypatch):
    from callscribe import detection
    monkeypatch.setattr(detection.platform, "system", lambda: "Darwin")
    monkeypatch.setattr(detection, "_mac_active_input_apps", lambda: {"zoom"})
    monkeypatch.setattr(detection, "_mac_running_apps", lambda: {"WhatsApp", "zoom.us"})
    assert not detection.auto_call_active(("whatsapp",))
    assert detection.auto_call_active(("zoom",))
    assert detection.detected_app_id(("whatsapp",)) is None
    assert detection.detected_app_id(("zoom",)) == "zoom"


def test_window_title_access_not_requested_implicitly(monkeypatch):
    from callscribe import callers
    monkeypatch.setattr(callers.platform, "system", lambda: "Darwin")
    calls = []
    monkeypatch.setattr(callers, "screen_recording_permission", lambda **kwargs: calls.append(kwargs) or False)
    assert callers.read_caller("whatsapp") == Caller()
    assert calls == [{}]


def test_windows_registry_includes_store_apps_at_root_and_nested_executables(monkeypatch):
    from callscribe import detection
    import sys
    tree = {"5319275A.WhatsAppDesktop_cv1g1gvanyjgm": {"stop": 0},
            "NonPackaged": {"C:#Apps#Zoom.exe": {"stop": 0}, "C:#Apps#Discord.exe": {"stop": 1}}}

    class Key:
        def __init__(self, data): self.data = data
        def __enter__(self): return self
        def __exit__(self, *_): pass

    def open_key(parent, name):
        return Key(tree) if parent == "current-user" else Key(parent.data[name])

    def children(key):
        return [name for name in key.data if name != "stop"]

    def value(key, name):
        if "stop" not in key.data:
            raise OSError("no activity")
        return key.data["stop"], 0

    registry = SimpleNamespace(HKEY_CURRENT_USER="current-user", OpenKey=open_key,
        QueryInfoKey=lambda key: (len(children(key)), 0, 0), EnumKey=lambda key, index: children(key)[index], QueryValueEx=value)
    monkeypatch.setattr(detection.platform, "system", lambda: "Windows")
    monkeypatch.setitem(sys.modules, "winreg", registry)
    assert detection._windows_active_apps() == {"whatsapp", "zoom"}
    assert detection._windows_active_apps(("whatsapp",)) == {"whatsapp"}
    assert detection._windows_active_apps(("discord", "other")) == set()


def test_stopping_previous_capture_does_not_skip_new_caller_prompt(app, monkeypatch):
    app.config.rules = RecordingRules(mode="ask")
    first = DetectedCall("whatsapp", Caller(name="Priya"))
    second = DetectedCall("whatsapp", Caller(name="Akash"))
    app.consent.observe(first, app.config.rules)
    app.consent.choose(app.consent.id, "record")
    app._auto_recording_key = (first.app_id, first.caller.key())
    app.consent.observe(second, app.config.rules)
    prompt_id = app.consent.id
    monkeypatch.setattr(app.recorder, "stop", lambda: None)
    app.stop_recording()
    assert app.consent.pending(app.config.rules)["id"] == prompt_id
    assert app.consent.decision == "ask"


def test_in_flight_detection_cannot_start_after_disable_or_shutdown(app, monkeypatch):
    monkeypatch.setattr(app.recorder, "start", lambda *_: pytest.fail("disabled detector opened mic"))
    app._observed_call = DetectedCall("whatsapp")
    app.consent.observe(app._observed_call, app.config.rules)
    app._auto_detect_enabled = False
    assert app._auto_start() is False
    app._auto_detect_enabled = True
    app._shutdown = True
    assert app._auto_start() is False
    app._shutdown = False
