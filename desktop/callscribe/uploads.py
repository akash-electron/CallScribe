"""Bounded streaming multipart uploads and content validation."""

from __future__ import annotations

from collections import deque
import json
from pathlib import Path
import subprocess
import tempfile
import threading
import time
from typing import Any, BinaryIO

from python_multipart import MultipartParser
from python_multipart.multipart import parse_options_header

from .audio import AUDIO_EXTENSIONS
from .media import has_audio, run_tool
from .privacy import private_dir


class UploadTooLarge(ValueError):
    pass


class UploadLimiter:
    def __init__(self) -> None:
        self._requests: dict[str, deque[float]] = {}
        self._lock = threading.Lock()

    def allow(self, ip: str, limit: int) -> bool:
        now = time.monotonic()
        with self._lock:
            self._requests = {key: values for key, values in self._requests.items() if values and values[-1] > now - 60}
            if ip not in self._requests and len(self._requests) >= 4096:
                return False
            times = self._requests.setdefault(ip, deque())
            while times and times[0] <= now - 60:
                times.popleft()
            if len(times) >= limit:
                return False
            times.append(now)
            return True


def probe_audio(path: Path) -> None:
    try:
        result = run_tool(
            ["ffprobe", "-v", "error", "-protocol_whitelist", "file,pipe", "-format_whitelist", "wav,mp3,mov,ogg,amr,aac,flac",
             "-show_entries", "stream=codec_type,codec_name", "-of", "json", str(path)],
            capture_output=True, timeout=15, check=False,
        )
    except FileNotFoundError as exc:
        try:
            if has_audio(path):
                return
        except ImportError:
            raise RuntimeError("Install ffmpeg (including ffprobe) to validate audio uploads.") from exc
        raise ValueError("The uploaded file does not contain supported audio.") from exc
    except subprocess.TimeoutExpired as exc:
        raise ValueError("Audio validation timed out. Choose a valid audio recording.") from exc
    try:
        streams = json.loads(result.stdout).get("streams", [])
        valid = any(stream.get("codec_type") == "audio" and stream.get("codec_name") not in {None, "unknown"} for stream in streams)
    except (ValueError, TypeError, AttributeError):
        valid = False
    if result.returncode or not valid:
        raise ValueError("The uploaded file does not contain supported audio.")


def receive_audio(stream: BinaryIO, length: int, content_type: str, directory: Path, max_bytes: int) -> tuple[Path, str]:
    """Memory stays bounded by a 64 KiB read plus small multipart headers."""
    media_type, options = parse_options_header(content_type)
    boundary = options.get(b"boundary", b"")
    if media_type != b"multipart/form-data" or not boundary or len(boundary) > 200:
        raise ValueError("multipart/form-data with a valid boundary is required.")
    private_dir(directory)
    temporary: Path | None = None
    found, complete = False, False
    filename, suffix = "", ""
    file_bytes, overhead = 0, 0
    part: dict[str, Any] = {}

    with tempfile.NamedTemporaryFile(dir=directory, suffix=".upload", delete=False) as output:
        temporary = Path(output.name)

        def begin() -> None:
            part.clear()
            part.update(headers={}, field=bytearray(), value=bytearray(), header_bytes=0, file=False)

        def header_field(data: bytes, start: int, end: int) -> None:
            part["header_bytes"] += end - start
            if part["header_bytes"] > 8192:
                raise ValueError("Multipart headers are too large.")
            part["field"].extend(data[start:end])

        def header_value(data: bytes, start: int, end: int) -> None:
            part["header_bytes"] += end - start
            if part["header_bytes"] > 8192:
                raise ValueError("Multipart headers are too large.")
            part["value"].extend(data[start:end])

        def header_end() -> None:
            part["headers"][bytes(part["field"]).lower()] = bytes(part["value"])
            part["field"].clear()
            part["value"].clear()

        def headers_finished() -> None:
            nonlocal found, filename, suffix
            disposition, params = parse_options_header(part["headers"].get(b"content-disposition", b""))
            if disposition != b"form-data":
                raise ValueError("Invalid multipart disposition.")
            if params.get(b"name") != b"file":
                return
            if found or not params.get(b"filename"):
                raise ValueError("Exactly one file field is required.")
            filename = Path(params[b"filename"].decode("utf-8").replace("\\", "/")).name
            suffix = Path(filename).suffix.lower()
            if suffix not in AUDIO_EXTENSIONS:
                raise ValueError("Unsupported audio type.")
            if part["headers"].get(b"content-transfer-encoding", b"binary").lower() not in {b"binary", b"8bit"}:
                raise ValueError("Encoded multipart files are not supported.")
            found = part["file"] = True

        def part_data(data: bytes, start: int, end: int) -> None:
            nonlocal file_bytes, overhead
            if part["file"]:
                file_bytes += end - start
                if file_bytes > max_bytes:
                    raise UploadTooLarge("The audio file exceeds the upload limit.")
                output.write(data[start:end])
            else:
                overhead += end - start
                if overhead > 64 * 1024:
                    raise ValueError("Multipart fields are too large.")

        def end() -> None:
            nonlocal complete
            complete = True

        parser = MultipartParser(boundary, {"on_part_begin": begin, "on_header_field": header_field,
            "on_header_value": header_value, "on_header_end": header_end, "on_headers_finished": headers_finished,
            "on_part_data": part_data, "on_end": end}, max_size=max_bytes + 64 * 1024)
        try:
            remaining = length
            while remaining:
                data = stream.read(min(64 * 1024, remaining))
                if not data:
                    raise ValueError("The audio upload was interrupted.")
                remaining -= len(data)
                parser.write(data)
            parser.finalize()
            if not found or not file_bytes or not complete:
                raise ValueError("A complete, non-empty file field is required.")
            output.flush()
            output.close()  # Windows cannot rename/delete an open upload file.
            temporary = temporary.replace(temporary.with_suffix(suffix))
            probe_audio(temporary)
            return temporary, filename
        except Exception:
            output.close()
            temporary.unlink(missing_ok=True)
            raise
