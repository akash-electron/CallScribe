"""Configuration loading for CallScribe.

The configuration is deliberately small and uses only the Python standard
library.  Optional integrations are imported only when they are used, so a
fresh install can run its CLI and tests without audio devices or model files.
"""

from __future__ import annotations

from dataclasses import dataclass, field, replace
from pathlib import Path
import os
import json
import tomllib
import tempfile
from typing import Any


def _as_path(value: str | os.PathLike[str] | None, default: Path) -> Path:
    return Path(value).expanduser() if value else default


@dataclass(slots=True)
class Config:
    call_notes_dir: Path = field(default_factory=lambda: Path.home() / "CallNotes")
    app_name: str = "Call"
    model: str = "large-v3-turbo"
    fallback_model: str = "small"
    language: str | None = None
    summary_provider: str = "ollama"
    ollama_model: str = "qwen2.5:7b"
    ollama_url: str = "http://127.0.0.1:11434"
    claude_model: str = "claude-opus-5-5"
    chunk_chars: int = 12000
    # Bind on the LAN so the Android companion can reach the desktop. Set this
    # to 127.0.0.1 when the API should be desktop-only.
    server_host: str = "0.0.0.0"
    server_port: int = 8765
    upload_token: str | None = None
    watch_folders: list[Path] = field(default_factory=list)
    auto_detect: bool = False
    poll_seconds: float = 3.0
    silence_seconds: float = 60.0
    mic_device: str | int | None = None
    system_device: str | int | None = None
    sample_rate: int = 16000
    _source_path: Path | None = field(default=None, repr=False, compare=False)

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
        self.call_notes_dir.mkdir(parents=True, exist_ok=True)
        self.inbox_dir.mkdir(parents=True, exist_ok=True)
        self.working_dir.mkdir(parents=True, exist_ok=True)

    @classmethod
    def load(cls, path: str | os.PathLike[str] | None = None) -> "Config":
        """Load config.toml, returning safe defaults when it does not exist.

        Both the documented sectioned format and a few flat keys are accepted
        to make upgrades from early local configurations painless.
        """

        if path is None:
            path = Path.home() / "CallNotes" / "config.toml"
        path = Path(path).expanduser()
        if not path.exists():
            config = cls(_source_path=path)
            config.ensure_dirs()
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
        config = cls(
            call_notes_dir=_as_path(
                app.get("call_notes_dir", raw.get("call_notes_dir")),
                Path.home() / "CallNotes",
            ),
            app_name=str(app.get("name", raw.get("app_name", "Call"))),
            model=str(transcription.get("model", raw.get("model", "large-v3-turbo"))),
            fallback_model=str(transcription.get("fallback_model", "small")),
            language=transcription.get("language"),
            summary_provider=str(summary.get("provider", raw.get("provider", "ollama"))).lower(),
            ollama_model=str(summary.get("ollama_model", "qwen2.5:7b")),
            ollama_url=str(summary.get("ollama_url", "http://127.0.0.1:11434")),
            claude_model=str(summary.get("claude_model", "claude-opus-5-5")),
            chunk_chars=max(1, int(summary.get("chunk_chars", 12000))),
            server_host=str(server.get("host", "0.0.0.0")),
            server_port=int(server.get("port", 8765)),
            upload_token=server.get("token"),
            watch_folders=[Path(p).expanduser() for p in watch.get("folders", [])],
            auto_detect=bool(watch.get("auto_detect", False)),
            poll_seconds=float(watch.get("poll_seconds", 3.0)),
            silence_seconds=float(watch.get("silence_seconds", 60.0)),
            mic_device=audio.get("mic_device"),
            system_device=audio.get("system_device"),
            sample_rate=int(audio.get("sample_rate", 16000)),
            _source_path=path,
        )
        config.ensure_dirs()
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
# token = "change-me"

[watch]
auto_detect = false
poll_seconds = 3
silence_seconds = 60
folders = []

[audio]
sample_rate = 16000
# macOS: system_device = "BlackHole 2ch"
""",
                encoding="utf-8",
            )
        return target

    def settings(self) -> dict[str, Any]:
        """The editable window settings, using the same names as the config."""

        return {
            "model": self.model,
            "ollama_model": self.ollama_model,
            "summary_provider": self.summary_provider,
            "call_notes_dir": str(self.call_notes_dir),
            "watch_folders": [str(path) for path in self.watch_folders],
            "server_port": self.server_port,
            "upload_token": self.upload_token or "",
            "auto_detect": self.auto_detect,
        }

    def with_settings(self, values: dict[str, Any]) -> "Config":
        """Validate an entire update before touching the config or filesystem."""

        errors: dict[str, str] = {}
        unknown = values.keys() - self.settings().keys()
        for key in unknown:
            errors[key] = "Unknown setting."
        changes: dict[str, Any] = {}
        for key in ("model", "ollama_model", "summary_provider"):
            if key not in values:
                continue
            value = values[key]
            if not isinstance(value, str) or not value.strip() or len(value) > 200 or any(ord(c) < 32 for c in value):
                errors[key] = "Enter a non-empty model name." if key != "summary_provider" else "Choose ollama or claude."
            elif key == "summary_provider" and value not in {"ollama", "claude"}:
                errors[key] = "Choose ollama or claude."
            else:
                changes[key] = value.strip()
        if "server_port" in values:
            port = values["server_port"]
            if type(port) is not int or not 1 <= port <= 65535:
                errors["server_port"] = "Enter a whole number between 1 and 65535."
            else:
                changes["server_port"] = port
        if "auto_detect" in values:
            if type(values["auto_detect"]) is not bool:
                errors["auto_detect"] = "Choose on or off."
            else:
                changes["auto_detect"] = values["auto_detect"]
        if "upload_token" in values:
            token = values["upload_token"]
            if not isinstance(token, str) or len(token) > 512 or any(ord(c) < 32 or ord(c) > 126 for c in token):
                errors["upload_token"] = "Use up to 512 printable ASCII characters."
            else:
                changes["upload_token"] = token or None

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
        if errors:
            raise SettingsValidationError(errors)
        # Keep the original config location even when the notes folder changes.
        return replace(self, **changes, _source_path=self.config_path)

    def save(self) -> Path:
        """Atomically save all supported options, including non-UI settings."""

        quote = lambda value: json.dumps(value, ensure_ascii=False)
        lines = [
            "# CallScribe configuration", "[app]", f"name = {quote(self.app_name)}",
            f"call_notes_dir = {quote(str(self.call_notes_dir))}", "", "[transcription]",
            f"model = {quote(self.model)}", f"fallback_model = {quote(self.fallback_model)}",
        ]
        if self.language:
            lines.append(f"language = {quote(self.language)}")
        lines += [
            "", "[summary]", f"provider = {quote(self.summary_provider)}",
            f"ollama_model = {quote(self.ollama_model)}", f"ollama_url = {quote(self.ollama_url)}",
            f"claude_model = {quote(self.claude_model)}", f"chunk_chars = {self.chunk_chars}",
            "", "[server]", f"host = {quote(self.server_host)}", f"port = {self.server_port}",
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
        target = self.config_path
        target.parent.mkdir(parents=True, exist_ok=True)
        temporary: Path | None = None
        try:
            with tempfile.NamedTemporaryFile(mode="w", encoding="utf-8", dir=target.parent, delete=False) as fh:
                temporary = Path(fh.name)
                fh.write("\n".join(lines) + "\n")
            temporary.replace(target)
        finally:
            if temporary and temporary.exists():
                temporary.unlink()
        self._source_path = target
        return target


class SettingsValidationError(ValueError):
    def __init__(self, errors: dict[str, str]) -> None:
        self.errors = errors
        super().__init__("Check the highlighted settings.")
