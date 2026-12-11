"""Configuration loading for CallScribe.

Optional capture and model integrations are imported only when used, so a fresh
install can run its CLI and tests without audio devices or model files.
"""

from __future__ import annotations

from dataclasses import dataclass, field, replace
from pathlib import Path
import os
import json
import secrets
import tomllib
import tempfile
from typing import Any

from .privacy import private_dir, secure_tree
from .rules import RecordingRules
from .platform_defaults import default_config_path, default_notes_folder, default_ui_language, recommended_model


def _as_path(value: str | os.PathLike[str] | None, default: Path) -> Path:
    return Path(value).expanduser() if value else default


@dataclass(slots=True)
class Config:
    call_notes_dir: Path = field(default_factory=default_notes_folder)
    app_name: str = "Call"
    model: str = field(default_factory=recommended_model)
    fallback_model: str = "small"
    language: str | None = None
    summary_provider: str = "ollama"
    ollama_model: str = "qwen2.5:7b"
    ollama_url: str = "http://127.0.0.1:11434"
    claude_model: str = "claude-opus-5-5"
    openai_base_url: str = ""
    openai_model: str = "gpt-6.1-sol"
    openai_transcription_model: str = "whisper-1"
    transcription_provider: str = "local"
    chunk_chars: int = 12000
    # Bind on the LAN so the Android companion can reach the desktop. Set this
    # to 127.0.0.1 when the API should be desktop-only.
    server_host: str = "0.0.0.0"
    server_port: int = 8765
    upload_token: str | None = field(default=None, repr=False)
    ui_port: int = 0
    upload_max_mb: int = 200
    upload_rate_per_minute: int = 10
    audio_retention_days: int = 0
    rules: RecordingRules = field(default_factory=RecordingRules)
    watch_folders: list[Path] = field(default_factory=list)
    auto_detect: bool = False
    poll_seconds: float = 3.0
    silence_seconds: float = 60.0
    mic_device: str | int | None = None
    system_device: str | int | None = None
    sample_rate: int = 16000
    ui_language: str = field(default_factory=default_ui_language)
    setup_step: str = "language"
    setup_complete: bool = False
    setup_skipped: list[str] = field(default_factory=list)
    setup_verified: list[str] = field(default_factory=list)
    auto_update_check: bool = True
    update_last_checked: float = 0.0
    _source_path: Path | None = field(default=None, repr=False, compare=False)
    _secured_directory: Path | None = field(default=None, repr=False, compare=False)

    def __post_init__(self) -> None:
        if not isinstance(self.upload_token, str) or not self.upload_token.strip():
            self.upload_token = secrets.token_urlsafe(32)

    @property
    def config_path(self) -> Path:
        return self._source_path or self.call_notes_dir / "config.toml"

    @property
    def inbox_dir(self) -> Path:
        return self.call_notes_dir / "inbox"

    @property
    def working_dir(self) -> Path:
        return self.call_notes_dir / ".working"

    def ensure_dirs(self) -> None:
        if self._secured_directory != self.call_notes_dir:
            secure_tree(self.call_notes_dir)
            self._secured_directory = self.call_notes_dir
        private_dir(self.inbox_dir)
        private_dir(self.working_dir)

    @classmethod
    def load(cls, path: str | os.PathLike[str] | None = None) -> "Config":
        """Load config.toml, returning safe defaults when it does not exist.

        Both the documented sectioned format and a few flat keys are accepted
        to make upgrades from early local configurations painless.
        """

        if path is None:
            path = default_config_path()
        path = Path(path).expanduser()
        if not path.exists():
            config = cls(call_notes_dir=path.parent, _source_path=path)
            config.ensure_dirs()
            config.save()
            return config

        with path.open("rb") as fh:
            raw: dict[str, Any] = tomllib.load(fh)

        def section(name: str) -> dict[str, Any]:
            value = raw.get(name, {})
            return value if isinstance(value, dict) else {}

        app = section("app")
        transcription = section("transcription")
        summary = section("summary")
        server = section("server")
        watch = section("watch")
        audio = section("audio")
        privacy = section("privacy")
        rules = section("rules")
        setup = section("setup")
        updates = section("updates")
        # Entries are stored as TOML tables; older configs have no rules section.
        config = cls(
            call_notes_dir=_as_path(
                app.get("call_notes_dir", raw.get("call_notes_dir")),
                path.parent,
            ),
            app_name=str(app.get("name", raw.get("app_name", "Call"))),
            model=str(transcription.get("model", raw.get("model", "large-v3-turbo"))),
            fallback_model=str(transcription.get("fallback_model", "small")),
            language=transcription.get("language"),
            summary_provider=str(summary.get("provider", raw.get("provider", "ollama"))).lower(),
            ollama_model=str(summary.get("ollama_model", "qwen2.5:7b")),
            ollama_url=str(summary.get("ollama_url", "http://127.0.0.1:11434")),
            claude_model=str(summary.get("claude_model", "claude-opus-5-5")),
            openai_base_url=str(summary.get("openai_base_url", "")),
            openai_model=str(summary.get("openai_model", "gpt-6.1-sol")),
            openai_transcription_model=str(transcription.get("cloud_model", "whisper-1")),
            transcription_provider=str(transcription.get("provider", "local")).lower(),
            chunk_chars=max(1, int(summary.get("chunk_chars", 12000))),
            server_host=str(server.get("host", "0.0.0.0")),
            server_port=int(server.get("port", 8765)),
            upload_token=server.get("token"),
            ui_port=int(server.get("ui_port", 0)),
            upload_max_mb=int(server.get("upload_max_mb", 200)),
            upload_rate_per_minute=int(server.get("upload_rate_per_minute", 10)),
            audio_retention_days=int(privacy.get("audio_retention_days", 0)),
            rules=RecordingRules.from_dict(rules),
            watch_folders=[Path(p).expanduser() for p in watch.get("folders", [])],
            auto_detect=bool(watch.get("auto_detect", False)),
            poll_seconds=float(watch.get("poll_seconds", 3.0)),
            silence_seconds=float(watch.get("silence_seconds", 60.0)),
            mic_device=audio.get("mic_device"),
            system_device=audio.get("system_device"),
            sample_rate=int(audio.get("sample_rate", 16000)),
            ui_language=setup.get("language") if setup.get("language") in {"en", "hi"} else default_ui_language(),
            setup_step=str(setup.get("step", "language")),
            setup_complete=setup.get("complete") is True,
            setup_skipped=[step for step in setup.get("skipped", []) if step in {"microphone", "system", "whisper", "ollama", "test"}],
            setup_verified=[step for step in setup.get("verified", []) if step in {"microphone", "system", "whisper", "ollama", "test"}],
            auto_update_check=updates.get("automatic", True) is not False,
            update_last_checked=float(updates.get("last_checked", 0.0)),
            _source_path=path,
        )
        config.ensure_dirs()
        if not server.get("token") or not str(server["token"]).strip():
            config.save()
        return config

    def write_example(self, path: str | os.PathLike[str] | None = None) -> Path:
        """Write a commented starter config without overwriting an existing file."""

        target = Path(path).expanduser() if path else self.config_path
        target.parent.mkdir(parents=True, exist_ok=True)
        if not target.exists():
            target.write_text(
                f"""# CallScribe configuration
[app]
name = "Call"
call_notes_dir = {json.dumps(str(self.call_notes_dir))}

[transcription]
model = "large-v3-turbo"
fallback_model = "small"
# language = "hi"  # leave unset for Hindi/English/Hinglish auto-detection

[summary]
provider = "ollama"
ollama_model = "qwen2.5:7b"
ollama_url = "http://127.0.0.1:11434"

[server]
host = "0.0.0.0"
port = 8765
token = {json.dumps(self.upload_token)}
# ui_port = 0 # separate loopback-only HTTP listener; 0 picks an available port
upload_max_mb = 200
upload_rate_per_minute = 10

[privacy]
audio_retention_days = 0 # off; notes and transcripts are always kept

[watch]
auto_detect = false
poll_seconds = 3
silence_seconds = 60
folders = []

[audio]
sample_rate = 16000
# macOS: system_device = "BlackHole 2ch"

[updates]
automatic = true
""",
                encoding="utf-8",
            )
            target.chmod(0o600)
        return target

    def settings(self) -> dict[str, Any]:
        """The editable window settings, using the same names as the config."""

        from .credentials import has_key
        return {
            "model": self.model,
            "ollama_model": self.ollama_model,
            "summary_provider": self.summary_provider,
            "openai_base_url": self.openai_base_url,
            "openai_model": self.openai_model,
            "openai_transcription_model": self.openai_transcription_model,
            "transcription_provider": self.transcription_provider,
            "language": self.language or "",
            "mic_device": self.mic_device,
            "api_key_present": has_key(self.openai_base_url) if self.openai_base_url else False,
            "call_notes_dir": str(self.call_notes_dir),
            "watch_folders": [str(path) for path in self.watch_folders],
            "server_port": self.server_port,
            "upload_token": self.upload_token or "",
            "auto_detect": self.auto_detect,
            "auto_update_check": self.auto_update_check,
            "upload_max_mb": self.upload_max_mb,
            "upload_rate_per_minute": self.upload_rate_per_minute,
            "audio_retention_days": self.audio_retention_days,
        }

    def with_settings(self, values: dict[str, Any]) -> "Config":
        """Validate an entire update before touching the config or filesystem."""

        errors: dict[str, str] = {}
        unknown = values.keys() - (self.settings().keys() - {"api_key_present"})
        for key in unknown:
            errors[key] = "Unknown setting."
        changes: dict[str, Any] = {}
        for key in ("model", "ollama_model", "summary_provider", "openai_base_url", "openai_model", "openai_transcription_model", "transcription_provider", "language"):
            if key not in values:
                continue
            value = values[key]
            if not isinstance(value, str) or (not value.strip() and key not in {"language", "openai_base_url"}) or len(value) > 500 or any(ord(c) < 32 for c in value):
                errors[key] = "Enter a non-empty value." if key not in {"summary_provider", "transcription_provider", "language"} else "Choose a supported option."
            elif key == "summary_provider" and value not in {"ollama", "claude", "openai_compatible", "none"}:
                errors[key] = "Choose Ollama, Cloud API, Claude or Transcript only."
            elif key == "transcription_provider" and value not in {"local", "cloud"}:
                errors[key] = "Choose local or cloud transcription."
            elif key == "language" and value not in {"", "hi", "en", "hinglish"}:
                errors[key] = "Choose Auto, Hindi, English or Hinglish."
            elif key == "openai_base_url" and value:
                from .credentials import validate_base_url
                try:
                    changes[key] = validate_base_url(value)
                except ValueError as exc:
                    errors[key] = str(exc)
            else:
                changes[key] = (value.strip() or None) if key == "language" else value.strip()
        if "mic_device" in values:
            device = values["mic_device"]
            if device is None or (type(device) is int and device >= 0) or (isinstance(device, str) and 0 < len(device) <= 200 and not any(ord(c) < 32 for c in device)):
                changes["mic_device"] = device
            else:
                errors["mic_device"] = "Choose an available microphone."
        if "server_port" in values:
            port = values["server_port"]
            if type(port) is not int or not 1 <= port <= 65535:
                errors["server_port"] = "Enter a whole number between 1 and 65535."
            else:
                changes["server_port"] = port
        for key in ("auto_detect", "auto_update_check"):
            if key in values:
                if type(values[key]) is not bool:
                    errors[key] = "Choose on or off."
                else:
                    changes[key] = values[key]
        if "upload_token" in values:
            token = values["upload_token"]
            if not isinstance(token, str) or not token.strip() or len(token) > 512 or any(ord(c) < 33 or ord(c) > 126 for c in token):
                errors["upload_token"] = "A non-empty token of up to 512 printable ASCII characters is required."
            else:
                changes["upload_token"] = token
        for key, minimum, maximum in (("upload_max_mb", 1, 2048), ("upload_rate_per_minute", 1, 1000), ("audio_retention_days", 0, 36500)):
            if key in values:
                value = values[key]
                if type(value) is not int or not minimum <= value <= maximum:
                    errors[key] = f"Enter a whole number between {minimum} and {maximum}."
                else:
                    changes[key] = value

        def folder(value: Any, key: str) -> Path | None:
            if not isinstance(value, str) or not value.strip() or "\x00" in value:
                errors[key] = "Enter an absolute folder path."
                return None
            path = Path(value.strip()).expanduser()
            if not path.is_absolute():
                errors[key] = "Enter an absolute folder path (or use ~/)."
            elif path.exists() and not path.is_dir():
                errors[key] = "This path is a file. Choose a folder."
            else:
                return path
            return None

        if "call_notes_dir" in values:
            path = folder(values["call_notes_dir"], "call_notes_dir")
            if path:
                changes["call_notes_dir"] = path
        if "watch_folders" in values:
            folders = values["watch_folders"]
            if not isinstance(folders, list) or len(folders) > 50:
                errors["watch_folders"] = "Enter a list of up to 50 folders."
            else:
                paths = [folder(value, "watch_folders") for value in folders]
                if all(path is not None for path in paths):
                    changes["watch_folders"] = list(dict.fromkeys(paths))
        candidate_provider = changes.get("summary_provider", self.summary_provider)
        candidate_transcription = changes.get("transcription_provider", self.transcription_provider)
        candidate_base_url = changes.get("openai_base_url", self.openai_base_url)
        if candidate_provider == "openai_compatible" and not candidate_base_url:
            errors["openai_base_url"] = "Enter the Cloud API base URL before choosing Cloud API."
        if candidate_transcription == "cloud" and not candidate_base_url:
            errors["openai_base_url"] = "Enter the Cloud API base URL before choosing cloud transcription."
        if errors:
            raise SettingsValidationError(errors)
        # A successful check describes the settings it actually tested. Changing
        # a device, model or provider must not leave a stale green check behind.
        invalidated = set()
        for key, steps in {
            "mic_device": {"microphone", "test"}, "model": {"whisper", "test"},
            "language": {"test"}, "transcription_provider": {"whisper", "test"},
            "summary_provider": {"ollama"}, "ollama_model": {"ollama"},
            "openai_base_url": {"ollama", "test"}, "openai_model": {"ollama"},
            "openai_transcription_model": {"test"},
        }.items():
            if key in changes and changes[key] != getattr(self, key):
                invalidated.update(steps)
        changes["setup_verified"] = [step for step in self.setup_verified if step not in invalidated]
        # Keep the original config location even when the notes folder changes.
        return replace(self, **changes, _source_path=self.config_path)

    def save(self) -> Path:
        """Atomically save all supported options, including non-UI settings."""

        if not self.upload_token or not self.upload_token.strip():
            self.upload_token = secrets.token_urlsafe(32)
        quote = lambda value: json.dumps(value, ensure_ascii=False)
        lines = [
            "# CallScribe configuration", "[app]", f"name = {quote(self.app_name)}",
            f"call_notes_dir = {quote(str(self.call_notes_dir))}", "", "[transcription]",
            f"model = {quote(self.model)}", f"fallback_model = {quote(self.fallback_model)}",
            f"provider = {quote(self.transcription_provider)}",
            f"cloud_model = {quote(self.openai_transcription_model)}",
        ]
        if self.language:
            lines.append(f"language = {quote(self.language)}")
        lines += [
            "", "[summary]", f"provider = {quote(self.summary_provider)}",
            f"ollama_model = {quote(self.ollama_model)}", f"ollama_url = {quote(self.ollama_url)}",
            f"claude_model = {quote(self.claude_model)}", f"openai_base_url = {quote(self.openai_base_url)}",
            f"openai_model = {quote(self.openai_model)}", f"chunk_chars = {self.chunk_chars}",
            "", "[server]", f"host = {quote(self.server_host)}", f"port = {self.server_port}",
            f"ui_port = {self.ui_port}", f"upload_max_mb = {self.upload_max_mb}",
            f"upload_rate_per_minute = {self.upload_rate_per_minute}",
        ]
        if self.upload_token:
            lines.append(f"token = {quote(self.upload_token)}")
        lines += [
            "", "[watch]", f"auto_detect = {str(self.auto_detect).lower()}",
            f"poll_seconds = {self.poll_seconds}", f"silence_seconds = {self.silence_seconds}",
            f"folders = {quote([str(path) for path in self.watch_folders])}",
            "", "[audio]", f"sample_rate = {self.sample_rate}",
        ]
        for key in ("mic_device", "system_device"):
            value = getattr(self, key)
            if value is not None:
                lines.append(f"{key} = {quote(value)}")
        lines += ["", "[setup]", f"language = {quote(self.ui_language)}", f"step = {quote(self.setup_step)}",
                   f"complete = {str(self.setup_complete).lower()}", f"skipped = {quote(self.setup_skipped)}",
                   f"verified = {quote(self.setup_verified)}",
                   "", "[updates]", f"automatic = {str(self.auto_update_check).lower()}",
                   f"last_checked = {self.update_last_checked}",
                   "", "[privacy]", f"audio_retention_days = {self.audio_retention_days}", "", "[rules]"]
        for key, value in self.rules.as_dict().items():
            if key != "entries":
                lines.append(f"{key} = {quote(value) if type(value) is not bool else str(value).lower()}")
        # TOML inline tables keep an empty list and mixed name/number entries simple.
        entries = ["{ " + ", ".join(f"{key} = {quote(value)}" for key, value in entry.items()) + " }" for entry in self.rules.entries]
        lines.append("entries = [" + ", ".join(entries) + "]")
        target = self.config_path
        target.parent.mkdir(parents=True, exist_ok=True)
        temporary: Path | None = None
        try:
            with tempfile.NamedTemporaryFile(mode="w", encoding="utf-8", dir=target.parent, delete=False) as fh:
                temporary = Path(fh.name)
                fh.write("\n".join(lines) + "\n")
            temporary.replace(target)
            target.chmod(0o600)
        finally:
            if temporary and temporary.exists():
                temporary.unlink()
        self._source_path = target
        return target


class SettingsValidationError(ValueError):
    def __init__(self, errors: dict[str, str]) -> None:
        self.errors = errors
        super().__init__("Check the highlighted settings.")
