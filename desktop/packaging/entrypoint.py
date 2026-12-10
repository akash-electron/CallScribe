"""Frozen launcher: Finder/Explorer opens the app; CLI commands still work."""

from contextlib import ExitStack, redirect_stderr, redirect_stdout
import os
from pathlib import Path
import sys


def bundle_check() -> None:
    """Check the payload without initializing native UI/audio or starting services."""
    import importlib
    from importlib.resources import files
    from importlib.util import find_spec

    # Import the inference/data libraries, but never construct a model. Native
    # UI/audio imports are different: sounddevice initializes PortAudio, soundcard
    # initializes Windows COM, and pystray selects a platform GUI backend. Verify
    # their bundled modules through the importer without executing those imports.
    for name in ("callscribe", "faster_whisper", "ctranslate2", "av", "tokenizers",
                 "phonenumbers", "cryptography", "qrcode", "keyring"):
        importlib.import_module(name)
    for name in ("webview", "pystray", "sounddevice", "soundcard"):
        if find_spec(name) is None:
            raise ImportError(f"Missing bundled module: {name}")
    backend = "keyring.backends.macOS" if sys.platform == "darwin" else "keyring.backends.Windows"
    if find_spec(backend) is None:
        raise ImportError(f"Missing native credential backend: {backend}")
    for name in ("index.html", "app.js", "i18n.js", "setup.js", "styles.css", "logo.png", "favicon.ico"):
        if not files("callscribe").joinpath("web", name).read_bytes():
            raise RuntimeError(f"Empty bundled web asset: {name}")
    for name in ("tray.png", "tray-template.png"):
        if not files("callscribe").joinpath("icons", name).read_bytes():
            raise RuntimeError(f"Empty bundled tray asset: {name}")

    root = Path(sys._MEIPASS)
    header = "mediafoundation.py.h" if sys.platform == "win32" else "coreaudio.py.h"
    data = [root / "soundcard" / header,
            root / "faster_whisper" / "assets" / "silero_vad_v6.onnx"]
    for name in ("ffmpeg", "ffprobe"):
        data.append(root / "bin" / (name + (".exe" if sys.platform == "win32" else "")))
    for path in data:
        if not path.is_file() or not path.stat().st_size:
            raise RuntimeError(f"Missing or empty bundled file: {path.relative_to(root)}")
    if sys.platform == "darwin":
        helper = root / "callscribe-audiotap"
        if not helper.is_file() or not os.access(helper, os.X_OK):
            raise RuntimeError("Missing executable bundled macOS audio helper: callscribe-audiotap")
    print("CallScribe bundle dependencies, web assets and data OK", flush=True)


def launch(args: list[str]) -> int:
    import multiprocessing

    multiprocessing.freeze_support()
    if getattr(sys, "frozen", False):
        # ffmpeg/ffprobe and their libraries travel with the app, including when
        # Finder starts it without Homebrew or a Python installation on PATH.
        bundled_bin = Path(sys._MEIPASS) / "bin"
        os.environ["PATH"] = str(bundled_bin) + os.pathsep + os.environ.get("PATH", "")
    if not args or args[0] not in {"app", "run", "serve", "process", "init"}:
        args.insert(0, "app")
    from callscribe.cli import main

    return main(args)


def main() -> int:
    args = [arg for arg in sys.argv[1:] if not arg.startswith("-psn_")]
    with ExitStack() as stack:
        if args == ["--bundle-check"] or "--check" in args:
            # PyInstaller's Windows windowed bootloader sets these to None even
            # when its parent redirects OS handles. The smoke runner supplies
            # explicit files so Python diagnostics survive without a console.
            for name, redirect in (("stdout", redirect_stdout), ("stderr", redirect_stderr)):
                if getattr(sys, name) is None:
                    target = os.environ.get(f"CALLSCRIBE_CHECK_{name.upper()}", os.devnull)
                    stream = stack.enter_context(open(target, "a", encoding="utf-8", buffering=1))
                    stack.enter_context(redirect(stream))
        if args == ["--bundle-check"]:
            try:
                bundle_check()
            except Exception:
                # An unhandled exception in a windowed exe can display a modal
                # bootloader error dialog and wait forever on a CI runner.
                import traceback

                traceback.print_exc()
                return 1
            return 0
        return launch(args)


if __name__ == "__main__":
    raise SystemExit(main())
