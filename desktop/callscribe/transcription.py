"""Whisper transcription and lossless two-channel transcript merging."""

from __future__ import annotations

from dataclasses import dataclass, replace
from pathlib import Path
import re
from typing import Any, Iterable, Iterator

from .model_downloads import DownloadProgress, whisper_model_path


@dataclass(frozen=True, slots=True)
class Segment:
    """A piece of speech in seconds from one channel."""

    start: float
    end: float
    text: str
    channel: str = "Speaker"

    @property
    def speaker(self) -> str:
        """Alias used by a few transcript consumers."""

        return self.channel


def _coerce_segment(value: Any, channel: str) -> Segment:
    if isinstance(value, Segment):
        return value if value.channel != "Speaker" or channel == "Speaker" else replace(value, channel=channel)
    if isinstance(value, dict):
        text = value.get("text", "")
        label = value.get("channel", value.get("speaker", channel))
        return Segment(float(value.get("start", 0)), float(value.get("end", value.get("start", 0))), str(text), str(label))
    if isinstance(value, (tuple, list)):
        if len(value) == 2:
            start, text = value
            return Segment(float(start), float(start), str(text), channel)
        if len(value) >= 3:
            start, end, text = value[:3]
            return Segment(float(start), float(end), str(text), channel)
    # Accept faster-whisper's native segment objects and simple named tuples.
    return Segment(
        float(getattr(value, "start", 0)),
        float(getattr(value, "end", getattr(value, "start", 0))),
        str(getattr(value, "text", "")),
        channel,
    )


def _segments(values: Iterable[Any] | None, channel: str) -> list[Segment]:
    if values is None:
        return []
    return [_coerce_segment(item, channel) for item in values]


def format_timestamp(seconds: float) -> str:
    total = max(0, int(seconds))
    return f"{total // 60:02d}:{total % 60:02d}"


def merge_segments(
    you: Iterable[Any] | None,
    them: Iterable[Any] | None = None,
    *,
    single_channel: bool = False,
) -> list[Segment]:
    """Merge channel segments by start time without changing their text.

    Sorting is stable.  For equal timestamps the local/microphone channel is
    emitted first, which makes output deterministic while retaining every
    segment and every word.
    """

    if them is None and isinstance(you, dict):
        channels = you
        them = channels.get("Them") or channels.get("them")
        you = channels.get("You") or channels.get("you") or channels.get("Speaker") or channels.get("speaker")
        # A mapping containing both channels should retain their labels. A
        # mapping containing only one channel is the phone/single-speaker form.
        single_channel = them is None
    left = _segments(you, "Speaker" if single_channel else "You")
    right = _segments(them, "Them")
    all_segments = left + right
    order = {"You": 0, "Speaker": 0, "Them": 1}
    return [
        item
        for _, item in sorted(
            enumerate(all_segments),
            key=lambda pair: (pair[1].start, order.get(pair[1].channel, 2), pair[0]),
        )
    ]


def merge_transcripts(
    you: Iterable[Any] | None,
    them: Iterable[Any] | None = None,
    *,
    single_channel: bool = False,
) -> str:
    """Return the user-facing ``[mm:ss] Speaker: words`` transcript."""

    return "\n".join(
        f"[{format_timestamp(segment.start)}] {segment.channel}: {segment.text.strip()}"
        for segment in merge_segments(you, them, single_channel=single_channel)
        if segment.text.strip()
    )


# Friendly alias for callers that use the noun rather than the verb.
format_transcript = merge_transcripts


def _split_long_line(line: str, max_chars: int) -> Iterator[str]:
    remaining = line
    while len(remaining) > max_chars:
        split = remaining.rfind(" ", 1, max_chars + 1)
        if split <= 0:
            split = max_chars
        yield remaining[:split]
        remaining = remaining[split + 1 :] if split < len(remaining) and remaining[split] == " " else remaining[split:]
    if remaining:
        yield remaining


def chunk_transcript(text: str, max_chars: int = 12000) -> list[str]:
    """Split a transcript at line/word boundaries while retaining all content.

    Newline-separated speaker lines stay together where possible.  If one line
    is larger than the limit it is cut at whitespace (or at the limit for a
    single very long token); no words are summarised away or silently dropped.
    """

    if max_chars < 1:
        raise ValueError("max_chars must be positive")
    if not text:
        return []
    lines = text.splitlines(keepends=False)
    if not lines:
        return [text]
    chunks: list[str] = []
    current = ""
    for original_line in lines:
        for line in _split_long_line(original_line, max_chars):
            candidate = line if not current else current + "\n" + line
            if current and len(candidate) > max_chars:
                chunks.append(current)
                current = line
            else:
                current = candidate
    if current:
        chunks.append(current)
    return chunks


class WhisperTranscriber:
    """Lazy faster-whisper adapter with a small-model fallback."""

    def __init__(
        self,
        model_name: str = "large-v3-turbo",
        fallback_model: str = "small",
        language: str | None = None,
        model: Any = None,
        model_factory: Any = None,
    ) -> None:
        self.model_name = model_name
        self.fallback_model = fallback_model
        self.language = language
        self._model = model
        self._model_factory = model_factory
        self.loaded_model_name: str | None = None
        self.download = DownloadProgress()

    def _load(self, name: str) -> Any:
        if self._model_factory is not None:
            return self._model_factory(name)
        try:
            from faster_whisper import WhisperModel
        except ImportError as exc:
            raise RuntimeError("Install faster-whisper to transcribe audio") from exc
        self.download.start(name)
        try:
            path = whisper_model_path(name, self.download)
            self.download.update(status="loading", message=f"Loading Whisper {name}…")
            model = WhisperModel(path, device="auto", compute_type="auto", local_files_only=True)
            self.download.update(status="ready", message=f"Whisper {name} is ready.")
            return model
        except Exception:
            self.download.update(status="error", message=f"Could not download or load Whisper {name}. Check your connection and disk space.")
            raise

    def _get_model(self) -> Any:
        if self._model is not None:
            return self._model
        try:
            self._model = self._load(self.model_name)
            self.loaded_model_name = self.model_name
        except Exception:
            if self.fallback_model == self.model_name:
                raise
            self._model = self._load(self.fallback_model)
            self.loaded_model_name = self.fallback_model
        return self._model

    def transcribe_file(self, path: str | Path, channel: str = "Speaker") -> list[Segment]:
        model = self._get_model()
        kwargs: dict[str, Any] = {"vad_filter": False}
        if self.language:
            kwargs["language"] = self.language
        result = model.transcribe(str(path), **kwargs)
        segments = result[0] if isinstance(result, tuple) else result
        return [
            _coerce_segment(segment, channel)
            for segment in segments
            if str(getattr(segment, "text", "")).strip()
        ]

    def transcribe_channels(self, you_path: str | Path | None, them_path: str | Path | None) -> list[Segment]:
        you = self.transcribe_file(you_path, "You") if you_path else []
        them = self.transcribe_file(them_path, "Them") if them_path else []
        return merge_segments(you, them)


__all__ = [
    "Segment",
    "WhisperTranscriber",
    "chunk_transcript",
    "format_timestamp",
    "format_transcript",
    "merge_segments",
    "merge_transcripts",
]
