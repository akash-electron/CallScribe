"""Run the bundled FFmpeg tools, with PyAV when they cannot start on this system."""

from __future__ import annotations

from pathlib import Path
import subprocess
from typing import Any
import wave

# Uploads are untrusted: never let their content pick another demuxer.
_FORMATS = {".m4a": "mp4", ".mp3": "mp3", ".wav": "wav", ".ogg": "ogg", ".aac": "aac", ".amr": "amr"}


def run_tool(args: list[str], *, check: bool = False, **options: Any) -> subprocess.CompletedProcess:
    """A windowed Windows app would otherwise flash a console for every call."""
    result = subprocess.run(args, creationflags=getattr(subprocess, "CREATE_NO_WINDOW", 0), check=False, **options)
    if result.returncode < 0:
        # For example, dyld aborts a build host's FFmpeg on an older macOS.
        raise FileNotFoundError(f"{args[0]} cannot run on this system")
    if check:
        result.check_returncode()
    return result


def has_audio(path: Path) -> bool:
    import av

    try:
        # An open file, not its path, so FFmpeg protocols are never involved.
        with path.open("rb") as stream, av.open(stream, format=_FORMATS[path.suffix.lower()]) as container:
            return next(container.decode(audio=0), None) is not None
    except (av.error.FFmpegError, KeyError, IndexError, ValueError):
        return False


def decode_wav(source: Path, destination: Any, sample_rate: int) -> None:
    import av

    resampler = av.AudioResampler(format="s16", layout="mono", rate=sample_rate)
    with source.open("rb") as stream, av.open(stream, format=_FORMATS[source.suffix.lower()]) as container, wave.open(destination, "wb") as output:
        output.setnchannels(1)
        output.setsampwidth(2)
        output.setframerate(sample_rate)
        for frame in _frames(container):
            for converted in resampler.resample(frame):
                output.writeframes(converted.to_ndarray().tobytes())


def _frames(container: Any):
    yield from container.decode(audio=0)
    yield None  # Flush the resampler.
