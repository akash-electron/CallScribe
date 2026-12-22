"""Whisper transcription and lossless two-channel transcript merging."""

from __future__ import annotations

from dataclasses import dataclass, replace
from array import array
from contextlib import contextmanager
import math
from pathlib import Path
import re
import sys
import tempfile
import wave
from typing import Any, Iterable, Iterator

from .model_downloads import DownloadProgress, whisper_model_path
from .cloud import OpenAICompatibleClient
from .privacy import private_file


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


@dataclass(frozen=True, slots=True)
class AudioLevel:
    rms: float
    peak: float

    @property
    def silent(self) -> bool:
        return self.rms < 0.001 and self.peak < 0.01

    @property
    def quiet(self) -> bool:
        return self.rms < 0.02


def wav_level(path: str | Path) -> AudioLevel | None:
    """Inspect PCM in bounded blocks, without loading Whisper or amplifying noise."""
    try:
        with wave.open(str(path), "rb") as source:
            if source.getsampwidth() != 2:
                return None
            total = count = peak = 0
            while data := source.readframes(8192):
                samples = array("h", data)
                if sys.byteorder != "little":
                    samples.byteswap()
                peak = max(peak, max((abs(value) for value in samples), default=0))
                total += sum(value * value for value in samples)
                count += len(samples)
            return AudioLevel(math.sqrt(total / max(1, count)) / 32768, peak / 32768)
    except (OSError, EOFError, wave.Error):
        return None


@contextmanager
def prepared_audio(path: str | Path):
    """Peak-normalize quiet speech by at most 20 dB; retain the original audio."""
    level = wav_level(path)
    if level is None or level.silent or not level.quiet or level.peak >= 0.5:
        yield Path(path), level
        return
    gain = min(10.0, 0.8 / max(level.peak, 1e-12))
    with tempfile.TemporaryDirectory(prefix="callscribe-normalize-") as directory:
        normalized = Path(directory) / "speech.wav"
        with wave.open(str(path), "rb") as source, wave.open(str(normalized), "wb") as output:
            output.setparams(source.getparams())
            while data := source.readframes(8192):
                samples = array("h", data)
                if sys.byteorder != "little":
                    samples.byteswap()
                scaled = array("h", (max(-32768, min(32767, round(value * gain))) for value in samples))
                if sys.byteorder != "little":
                    scaled.byteswap()
                output.writeframes(scaled.tobytes())
        normalized.chmod(0o600)
        yield normalized, level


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
        self.language = "hi" if language == "hinglish" else language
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
            conservative = name in {"tiny", "base", "small"}
            model = WhisperModel(path, device="cpu" if conservative else "auto",
                                 compute_type="int8" if conservative else "auto", local_files_only=True)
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
        with prepared_audio(path) as (source, level):
            # Silence must never trigger model download/inference or invented text.
            if level is not None and level.silent:
                return []
            model = self._get_model()
            kwargs: dict[str, Any] = {
                "task": "transcribe", "vad_filter": True,
                "vad_parameters": {"min_silence_duration_ms": 500},
                "condition_on_previous_text": False, "no_speech_threshold": 0.6,
                "log_prob_threshold": -1.0, "compression_ratio_threshold": 2.4,
            }
            if self.language:
                kwargs["language"] = self.language
            result = model.transcribe(str(source), **kwargs)
            segments, info = result if isinstance(result, tuple) else (result, None)
            # Some compatible adapters still auto-detect despite an explicit hint.
            # Retry uncertain/wrong-language output with the configured language.
            if (self.language and info is not None and getattr(info, "language", self.language) != self.language
                    and (getattr(info, "language_probability", 1.0) < 0.6 or (level and level.quiet))):
                result = model.transcribe(str(source), **{**kwargs, "language": self.language})
                segments = result[0] if isinstance(result, tuple) else result
            output = []
            for segment in segments:
                value = segment if isinstance(segment, dict) else vars(segment) if hasattr(segment, "__dict__") else None
                no_speech = float((value.get("no_speech_prob", 0) if value else getattr(segment, "no_speech_prob", 0)) or 0)
                logprob = float((value.get("avg_logprob", 0) if value else getattr(segment, "avg_logprob", 0)) or 0)
                if no_speech >= 0.6 or logprob < -1.0:
                    continue
                coerced = _coerce_segment(segment, channel)
                if coerced.text.strip():
                    output.append(coerced)
            return output

    def transcribe_channels(self, you_path: str | Path | None, them_path: str | Path | None) -> list[Segment]:
        you = self.transcribe_file(you_path, "You") if you_path else []
        them = self.transcribe_file(them_path, "Them") if them_path else []
        return merge_segments(you, them)


class OpenAICompatibleTranscriber:
    PART_SECONDS = 300

    def __init__(self, base_url: str, model: str = "whisper-1", language: str | None = None, client: Any = None) -> None:
        self.client = client or OpenAICompatibleClient(base_url, model)
        self.language = "hi" if language == "hinglish" else language
        self.loaded_model_name = model

    def transcribe_file(self, path: str | Path, channel: str = "Speaker") -> list[Segment]:
        level = wav_level(path)
        if level is not None and level.silent:
            return []
        output = []
        with tempfile.TemporaryDirectory(prefix="callscribe-cloud-") as directory:
            for start, end, part in self._parts(Path(path), Path(directory)):
                level = wav_level(part)
                text = "" if level is not None and level.silent else self.client.transcribe(part, self.language)
                if text.strip():
                    output.append(Segment(start, end, text, channel))
        return output

    def _parts(self, path: Path, directory: Path) -> Iterator[tuple[float, float, Path]]:
        """Providers commonly reject files over 25 MB, about 13 minutes of our WAV."""
        try:
            source = wave.open(str(path), "rb")
        except (EOFError, wave.Error):
            yield 0, 0, path
            return
        with source:
            rate, position = source.getframerate(), 0
            if source.getnframes() <= rate * self.PART_SECONDS:
                yield 0, 0, path
                return
            part = directory / "part.wav"
            while data := source.readframes(rate * self.PART_SECONDS):
                with private_file(part) as raw, wave.open(raw, "wb") as output:
                    output.setparams(source.getparams())
                    output.writeframes(data)
                start, position = position, position + len(data) // (source.getsampwidth() * source.getnchannels())
                yield start / rate, position / rate, part

    def transcribe_channels(self, you_path: str | Path | None, them_path: str | Path | None) -> list[Segment]:
        you = self.transcribe_file(you_path, "You") if you_path else []
        them = self.transcribe_file(them_path, "Them") if them_path else []
        return merge_segments(you, them)


def transcriber_for_config(config: Any) -> Any:
    if getattr(config, "transcription_provider", "local") == "cloud":
        return OpenAICompatibleTranscriber(config.openai_base_url, config.openai_transcription_model, config.language)
    return WhisperTranscriber(config.model, config.fallback_model, config.language)


__all__ = [
    "Segment",
    "WhisperTranscriber",
    "OpenAICompatibleTranscriber",
    "transcriber_for_config",
    "chunk_transcript",
    "format_timestamp",
    "format_transcript",
    "merge_segments",
    "merge_transcripts",
]
