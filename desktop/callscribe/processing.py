"""The end-to-end audio-to-note pipeline."""

from __future__ import annotations

from dataclasses import dataclass
from datetime import datetime
import json
import logging
import os
from pathlib import Path
import subprocess
import threading
import time
from typing import Callable

from .audio import AUDIO_EXTENSIONS, RecordingFiles
from .config import Config
from .media import decode_wav, run_tool
from .notes import audio_duration, split_markdown, write_metadata, read_metadata, write_text_atomic
from .notifications import notify
from .privacy import private_copy, private_dir, private_file
from .summarizer import SummaryGenerator
from .transcription import Segment, WhisperTranscriber, merge_segments, merge_transcripts, transcriber_for_config

logger = logging.getLogger(__name__)


@dataclass(frozen=True, slots=True)
class ProcessResult:
    note_id: str
    markdown_path: Path
    transcript: str
    summary_ready: bool
    error: str | None = None


def _safe_app_name(name: str) -> str:
    safe = "".join(c if c.isalnum() or c in "-_" else "_" for c in name)
    return safe.strip("_")[:100] or "Call"


class CallProcessor:
    """Process recordings and phone uploads into durable Markdown notes."""

    def __init__(
        self,
        config: Config,
        transcriber: WhisperTranscriber | None = None,
        summarizer: SummaryGenerator | None = None,
        ffmpeg: str = "ffmpeg",
        notify_fn: Callable[[str, str], None] = notify,
        on_stage: Callable[[str, str], None] | None = None,
    ) -> None:
        self.config = config
        self.config.ensure_dirs()
        self.transcriber = transcriber or transcriber_for_config(config)
        self.summarizer = summarizer or SummaryGenerator(config)
        self.ffmpeg = ffmpeg
        self.notify = notify_fn
        self.on_stage = on_stage or (lambda _stage, _app: None)

    def _note_path(self, app_name: str, now: datetime | None = None) -> Path:
        now = now or datetime.now()
        stem = f"{now:%Y-%m-%d_%H-%M}_{_safe_app_name(app_name)}"
        path = self.config.call_notes_dir / f"{stem}.md"
        index = 2
        while path.exists() or path.with_suffix(".json").exists():
            path = self.config.call_notes_dir / f"{stem}_{index}.md"
            index += 1
        return path

    def _convert_to_wav(self, source: Path, destination: Path) -> Path:
        if source.suffix.lower() == ".wav":
            return source
        private_dir(destination.parent)
        with private_file(destination):
            pass
        try:
            run_tool(
                [
                    self.ffmpeg,
                    "-y",
                    "-protocol_whitelist", "file,pipe",
                    "-format_whitelist", "wav,mp3,mov,ogg,amr,aac,flac",
                    "-i",
                    str(source),
                    "-ac",
                    "1",
                    "-ar",
                    str(self.config.sample_rate),
                    "-sample_fmt",
                    "s16",
                    str(destination),
                ],
                check=True,
                stdout=subprocess.DEVNULL,
                stderr=subprocess.PIPE,
            )
        except FileNotFoundError as exc:
            try:
                with private_file(destination) as output:
                    decode_wav(source, output, self.config.sample_rate)
            except ImportError:
                raise RuntimeError("ffmpeg is required for non-WAV phone recordings") from exc
        return destination

    def _markdown(self, summary: str, transcript: str, pending: bool = False) -> str:
        state = "\n\n> Summary is pending. The full transcript is preserved below.\n" if pending else "\n"
        return f"# Call notes\n{state}\n## Summary\n\n{summary}\n\n## Full transcript\n\n{transcript or '_No speech detected._'}\n"

    def process_channels(
        self,
        files: RecordingFiles,
        *,
        app_name: str | None = None,
        note_id: str | None = None,
        notify_when_ready: bool = True,
    ) -> ProcessResult:
        app_name = app_name or self.config.app_name
        created_at = files.created_at or datetime.now()
        self.on_stage("transcribing", app_name)
        segments = self.transcriber.transcribe_channels(files.you, None if files.mic_only else files.them)
        # ``transcribe_channels`` has already attached You/Them labels. Do not
        # pass single_channel=True here or those labels would be flattened to
        # Speaker in the final Markdown.
        transcript = merge_transcripts(segments)
        path = self._note_path(app_name, created_at)
        # Recordings remain useful for re-transcription, so keep all three
        # channel files beside the Markdown note rather than only in .working.
        retained_files = []
        for channel, audio_path in (("mixed", files.mixed), ("you", files.you), ("them", files.them)):
            if audio_path.exists():
                retained = path.with_name(f"{path.stem}_{channel}.wav")
                if audio_path.resolve() != retained.resolve():
                    private_copy(audio_path, retained)
                retained_files.append(retained.name)
        duration = audio_duration(files.mixed)
        return self._finish(path, transcript, app_name, note_id, retained_files,
                            duration if duration is not None else max((s.end for s in segments), default=0), notify_when_ready,
                            created_at, warning=files.warning)

    def _finish(
        self, path: Path, transcript: str, app_name: str, note_id: str | None,
        audio_files: list[str], duration: float, notify_when_ready: bool,
        created_at: datetime, warning: str | None = None,
    ) -> ProcessResult:
        metadata = {
            "note_id": note_id or path.stem, "app_name": app_name,
            "created_at": created_at.isoformat(), "duration": round(duration, 3),
            "audio_files": audio_files, "summary_ready": False,
            "recording_warning": warning,
        }
        write_metadata(path, metadata)
        def markdown(summary: str, pending: bool) -> str:
            text = self._markdown(summary, transcript, pending)
            return text.replace("# Call notes\n", f"# Call notes\n\n> {warning}\n", 1) if warning else text

        write_text_atomic(path, markdown("_Summary pending._", True))
        self.on_stage("summarizing", app_name)
        summary = self.summarizer.generate(transcript)
        write_text_atomic(path, markdown(summary.text, not summary.ready))
        metadata["summary_ready"] = summary.ready
        write_metadata(path, metadata)
        if notify_when_ready:
            self.notify("CallScribe", "Call notes are ready" if summary.ready else "Transcript saved; summary pending")
        return ProcessResult(note_id or path.stem, path, transcript, summary.ready, summary.error)

    def process_file(
        self,
        source: str | os.PathLike[str],
        *,
        app_name: str | None = None,
        note_id: str | None = None,
        notify_when_ready: bool = True,
        created_at: datetime | None = None,
    ) -> ProcessResult:
        """Process a single-channel recording, labelling its speaker ``Speaker``."""

        source = Path(source).expanduser()
        if not source.is_file():
            raise FileNotFoundError(source)
        app_name = app_name or source.stem
        created_at = created_at or datetime.now()
        self.on_stage("transcribing", app_name)
        work = self.config.working_dir / (note_id or source.stem)
        wav = self._convert_to_wav(source, work.with_suffix(".wav"))
        segments = self.transcriber.transcribe_file(wav, "Speaker")
        transcript = merge_transcripts(segments, single_channel=True)
        path = self._note_path(app_name, created_at)
        # Keep the source audio next to the note, as requested. Avoid copying a
        # file onto itself when an input already lives in CallNotes.
        retained = path.with_suffix(source.suffix.lower())
        if source.resolve() != retained.resolve():
            private_copy(source, retained)
        retained_files = [retained.name]
        # WAV playback also works for phone formats such as AMR that the
        # platform webview cannot decode itself. Keep the original as well.
        if source.suffix.lower() != ".wav":
            playback = path.with_suffix(".wav")
            private_copy(wav, playback)
            retained_files.insert(0, playback.name)
        duration = audio_duration(wav)
        return self._finish(path, transcript, app_name, note_id, retained_files,
                            duration if duration is not None else max((s.end for s in segments), default=0), notify_when_ready, created_at)

    def resummarize(self, path: Path) -> ProcessResult:
        """Retry only the summary; preserve the full transcript and audio."""

        metadata = read_metadata(path)
        _, transcript = split_markdown(path.read_text(encoding="utf-8"))
        self.on_stage("summarizing", str(metadata.get("app_name", "Call")))
        summary = self.summarizer.generate(transcript)
        text = self._markdown(summary.text, transcript, not summary.ready)
        if metadata.get("recording_warning"):
            text = text.replace("# Call notes\n", f"# Call notes\n\n> {metadata['recording_warning']}\n", 1)
        write_text_atomic(path, text)
        metadata["summary_ready"] = summary.ready
        metadata.pop("checked_actions", None)
        metadata.pop("unchecked_actions", None)
        write_metadata(path, metadata)
        return ProcessResult(str(metadata.get("note_id", path.stem)), path, transcript, summary.ready, summary.error)

    def process_recording(
        self,
        files: RecordingFiles,
        *,
        app_name: str | None = None,
        notify_when_ready: bool = True,
    ) -> ProcessResult:
        return self.process_channels(files, app_name=app_name, notify_when_ready=notify_when_ready)


class InboxWatcher:
    """Poll inbox and configured folders for new phone recordings."""

    def __init__(self, config: Config, processor: CallProcessor, interval: float = 3.0) -> None:
        self.config = config
        self.processor = processor
        self.interval = interval
        self._stop = threading.Event()
        self._seen: dict[str, str] = {}
        self._seen_path: Path | None = None
        self._waiting: dict[str, str] = {}
        self._failures: dict[str, tuple[int, float]] = {}

    def _load_seen(self) -> None:
        """Remember processed files across launches, separately for each notes folder."""
        path = self.config.working_dir / "inbox-seen.json"
        if path == self._seen_path:
            return
        try:
            value = json.loads(path.read_text(encoding="utf-8"))
        except (OSError, ValueError):
            value = {}
        self._seen = value if isinstance(value, dict) else {}
        self._seen_path = path

    def _mark_seen(self, key: str, signature: str) -> None:
        self._seen[key] = signature
        try:
            write_text_atomic(self._seen_path, json.dumps(self._seen, ensure_ascii=False) + "\n")
        except OSError:
            logger.exception("Could not save the processed inbox files")

    def scan_once(self) -> list[ProcessResult]:
        self._load_seen()
        folders = [self.config.inbox_dir, *self.config.watch_folders]
        results: list[ProcessResult] = []
        for folder in folders:
            if not folder.exists():
                continue
            for source in sorted(folder.iterdir()):
                if source.suffix.lower() not in AUDIO_EXTENSIONS or not source.is_file():
                    continue
                key = str(source.resolve())
                try:
                    stat = source.stat()
                except OSError:
                    continue
                signature = f"{stat.st_mtime_ns}:{stat.st_size}"
                if self._seen.get(key) == signature:
                    continue
                if self._waiting.get(key) != signature:
                    # New or still being copied: process it once a scan finds it unchanged.
                    self._waiting[key] = signature
                    self._failures.pop(key, None)
                    continue
                count, retry_at = self._failures.get(key, (0, 0.0))
                if count and time.monotonic() < retry_at:
                    continue
                try:
                    result = self.processor.process_file(source)
                except Exception:
                    # Retry transient ffmpeg/model errors, less often each time.
                    self._failures[key] = (count + 1, time.monotonic() + min(3600, 30 * 2 ** min(count, 10)))
                    continue
                self._waiting.pop(key, None)
                self._failures.pop(key, None)
                self._mark_seen(key, signature)
                results.append(result)
        return results

    def run(self) -> None:
        while not self._stop.is_set():
            self.scan_once()
            self._stop.wait(self.interval)

    def stop(self) -> None:
        self._stop.set()


__all__ = ["AUDIO_EXTENSIONS", "CallProcessor", "InboxWatcher", "ProcessResult"]
