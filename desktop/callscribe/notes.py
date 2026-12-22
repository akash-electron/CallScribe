"""Read existing Markdown notes and retain structured metadata alongside them."""

from __future__ import annotations

from datetime import datetime
import json
from pathlib import Path
import re
import shutil
import tempfile
from typing import Any
from urllib.parse import quote
import uuid
import wave

from .config import Config
from .audio import AUDIO_EXTENSIONS
from .privacy import private_dir


TRANSCRIPT_LINE = re.compile(r"^\[(\d+:\d{2}(?::\d{2})?(?:\.\d+)?)\]\s*(You|Them|Speaker):\s?(.*)$")
NOTE_NAME = re.compile(r"^(\d{4}-\d{2}-\d{2})_(\d{2}-\d{2})(?:-\d{2})?_(.+)$")


def write_text_atomic(path: Path, text: str) -> None:
    temporary: Path | None = None
    try:
        with tempfile.NamedTemporaryFile(mode="w", encoding="utf-8", newline="\n", dir=path.parent, delete=False) as fh:
            temporary = Path(fh.name)
            fh.write(text)
        temporary.replace(path)
    finally:
        if temporary and temporary.exists():
            temporary.unlink()


def read_metadata(path: Path) -> dict[str, Any]:
    if path.with_suffix(".json").is_symlink():
        return {}
    try:
        value = json.loads(path.with_suffix(".json").read_text(encoding="utf-8"))
        return value if isinstance(value, dict) else {}
    except (OSError, ValueError):
        return {}


def write_metadata(path: Path, metadata: dict[str, Any]) -> None:
    write_text_atomic(path.with_suffix(".json"), json.dumps(metadata, ensure_ascii=False, indent=2) + "\n")


def audio_duration(path: Path | None) -> float | None:
    if path and path.suffix.lower() == ".wav":
        try:
            with wave.open(str(path), "rb") as wav:
                return round(wav.getnframes() / wav.getframerate(), 3)
        except (OSError, EOFError, wave.Error, ZeroDivisionError):
            pass
    return None


def split_markdown(markdown: str) -> tuple[str, str]:
    parts = re.split(r"^##\s+Full transcript\s*$", markdown, maxsplit=1, flags=re.M | re.I)
    summary = re.split(r"^##\s+Summary\s*$", parts[0], maxsplit=1, flags=re.M | re.I)
    body = summary[-1] if len(summary) > 1 else re.sub(r"^#\s+[^\n]*\n?", "", parts[0], count=1)
    return body.strip(), parts[1].strip() if len(parts) > 1 else ""


def transcript_segments(transcript: str) -> list[dict[str, Any]]:
    segments: list[dict[str, Any]] = []
    for line in transcript.splitlines():
        match = TRANSCRIPT_LINE.match(line)
        if match:
            timestamp, speaker, text = match.groups()
            seconds = 0.0
            for component in timestamp.split(":"):
                seconds = seconds * 60 + float(component)
            segments.append({"timestamp": timestamp, "start": seconds, "speaker": speaker, "text": text})
        elif segments:
            segments[-1]["text"] += "\n" + line
        elif line.strip():
            segments.append({"timestamp": "00:00", "start": 0, "speaker": "Speaker", "text": line})
    return segments


def summary_sections(summary: str, checked: list[int], unchecked: list[int] | None = None) -> list[dict[str, Any]]:
    sections: list[dict[str, Any]] = []
    action_index = 0
    for part in re.split(r"^#{2,6}\s+", summary, flags=re.M):
        if not part.strip():
            continue
        title, separator, body = part.partition("\n")
        if not sections and not summary.lstrip().startswith("##"):
            title, body = "Short summary", part
        elif not separator:
            body = ""
        key = "actions" if "action item" in title.lower() else "text"
        items = []
        if key == "actions":
            for line in body.splitlines():
                match = re.match(r"^\s*(?:[-*+] |\d+[.)] )(?:\[([ xX])\]\s*)?(.+)$", line)
                if match:
                    is_checked = action_index in checked or (
                        match[1] in {"x", "X"} and action_index not in (unchecked or [])
                    )
                    items.append({"index": action_index, "text": match[2], "checked": is_checked})
                    action_index += 1
                elif line.strip() and items:
                    items[-1]["text"] += "\n" + line
        sections.append({"title": title.strip(), "body": body.strip(), "kind": key, "items": items})
    return sections


class NotesRepository:
    def __init__(self, config: Config) -> None:
        self.config = config

    def _paths(self) -> list[Path]:
        return [path for path in self.config.call_notes_dir.glob("*.md") if path.is_file() and not path.is_symlink()]

    def find(self, note_id: str) -> Path:
        if not note_id or Path(note_id).name != note_id or note_id in {".", ".."} or "\\" in note_id:
            raise FileNotFoundError("Unknown call.")
        for path in self._paths():
            metadata = read_metadata(path)
            if str(metadata.get("note_id", path.stem)) == note_id:
                return path
        raise FileNotFoundError("Unknown call.")

    def audio_files(self, path: Path, metadata: dict[str, Any] | None = None) -> list[Path]:
        metadata = read_metadata(path) if metadata is None else metadata
        names = metadata.get("audio_files", [])
        files: list[Path] = []
        for name in names if isinstance(names, list) else []:
            if not isinstance(name, str) or Path(name).name != name:
                continue
            candidate = path.parent / name
            if candidate.is_file() and not candidate.is_symlink() and candidate.suffix.lower() in AUDIO_EXTENSIONS:
                files.append(candidate)
        if files:
            return files
        # Notes made before the window UI had no sidecar. Match their timestamp
        # and app, or their original imported filename, without guessing a file.
        match = NOTE_NAME.match(path.stem)
        stems = {path.stem, path.stem + "_mixed", path.stem + "_you", path.stem + "_them"}
        if match:
            stems.add(match[3])
        for candidate in path.parent.iterdir():
            if not candidate.is_file() or candidate.is_symlink() or candidate.suffix.lower() not in AUDIO_EXTENSIONS:
                continue
            legacy_recording = bool(match and re.fullmatch(
                re.escape(f"{match[1]}_{match[2]}") + r"-\d{2}_" + re.escape(match[3]) + r"_(mixed|you|them)", candidate.stem
            ))
            if candidate.stem in stems or legacy_recording:
                files.append(candidate)
        return sorted(files, key=lambda p: (0 if p.stem.endswith("_mixed") else 1, p.name))

    def read(self, path: Path) -> dict[str, Any]:
        markdown = path.read_text(encoding="utf-8")
        metadata = read_metadata(path)
        summary, transcript = split_markdown(markdown)
        segments = transcript_segments(transcript)
        match = NOTE_NAME.match(path.stem)
        created = str(metadata.get("created_at") or (
            f"{match[1]}T{match[2].replace('-', ':')}:00" if match else datetime.fromtimestamp(path.stat().st_mtime).isoformat()
        ))
        app = str(metadata.get("app_name") or (match[3].replace("_", " ") if match else "Call"))
        title_match = re.search(r"^#\s+(.+)$", markdown, flags=re.M)
        title = str(metadata.get("title") or (title_match[1] if title_match and title_match[1].lower() != "call notes" else f"{app} call"))
        files = self.audio_files(path, metadata)
        duration = metadata.get("duration")
        if not isinstance(duration, (int, float)):
            duration = audio_duration(files[0] if files else None)
        if duration is None:
            duration = max((segment["start"] for segment in segments), default=0)
        sections = summary_sections(summary, metadata.get("checked_actions", []), metadata.get("unchecked_actions", []))
        short = next((section["body"] for section in sections if "short summary" in section["title"].lower()), summary)
        preview = re.sub(r"[\s]+", " ", re.sub(r"[#*_>`\[\]]", "", short)).strip()[:220]
        note_id = str(metadata.get("note_id", path.stem))
        header = re.split(r"^##\s+Full transcript\s*$", markdown, maxsplit=1, flags=re.M | re.I)[0]
        if "summary_ready" in metadata:
            pending = metadata["summary_ready"] is False
        else:
            pending = bool(re.search(r"^\s*(?:>\s*Summary is pending\.|_Summary pending[:.])", header, flags=re.M | re.I))
        return {
            "id": note_id, "title": title, "app_name": app, "created_at": created,
            "date": created[:10], "time": created[11:16], "duration": duration,
            "status": "summary_pending" if pending else "ready",
            "summary_preview": preview, "summary": summary, "sections": sections,
            "transcript": transcript, "segments": segments,
            "audio_url": f"/api/calls/{quote(note_id, safe='')}/audio" if files else None,
            "markdown": markdown,
            "recording_warning": metadata.get("recording_warning"),
        }

    def get(self, note_id: str) -> dict[str, Any]:
        return self.read(self.find(note_id))

    def list(self, search: str = "") -> list[dict[str, Any]]:
        calls = []
        terms = search.casefold().split()
        for path in self._paths():
            try:
                call = self.read(path)
            except (OSError, UnicodeError, ValueError):
                continue
            haystack = " ".join(str(call[key]) for key in ("title", "summary", "transcript", "app_name")).casefold()
            if all(term in haystack for term in terms):
                calls.append({key: value for key, value in call.items() if key not in {"markdown", "summary", "sections", "transcript", "segments"}})
        return sorted(calls, key=lambda call: (call["created_at"], call["id"]), reverse=True)

    def set_action(self, note_id: str, index: int, checked: bool) -> dict[str, Any]:
        path = self.find(note_id)
        call = self.read(path)
        items = [item for section in call["sections"] for item in section["items"]]
        if type(index) is not int or index < 0 or index >= len(items) or type(checked) is not bool:
            raise ValueError("Choose an existing action item and a checked state.")
        metadata = read_metadata(path)
        selected = {item["index"] for item in items if item["checked"]}
        selected.add(index) if checked else selected.discard(index)
        metadata["checked_actions"] = sorted(selected)
        unchecked = set(metadata.get("unchecked_actions", []))
        unchecked.discard(index) if checked else unchecked.add(index)
        metadata["unchecked_actions"] = sorted(unchecked)
        write_metadata(path, metadata)
        return self.get(note_id)

    def trash(self, note_id: str) -> Path:
        path = self.find(note_id)
        files = self.audio_files(path)
        # Old versions sometimes shared one imported source between notes.
        # Retain any audio still referenced by another note.
        shared = set()
        for other in self._paths():
            if other != path:
                shared.update(self.audio_files(other))
        trash = path.parent / ".trash"
        if trash.is_symlink():
            raise ValueError("The .trash folder must be inside the notes folder, not a symbolic link.")
        destination = trash / f"{path.stem}_{uuid.uuid4().hex[:10]}"
        private_dir(trash)
        private_dir(destination)
        moving = [path, path.with_suffix(".json"), *(audio for audio in files if audio not in shared)]
        moved: list[tuple[Path, Path]] = []
        try:
            for source in moving:
                if source.is_file() and not source.is_symlink():
                    target = destination / source.name
                    shutil.move(str(source), str(target))
                    moved.append((target, source))
        except OSError:
            for source, target in reversed(moved):
                shutil.move(str(source), str(target))
            raise
        return destination
