"""Frozen launcher: Finder/Explorer opens the app; CLI commands still work."""

import multiprocessing
import os
from pathlib import Path
import sys


if __name__ == "__main__":
    multiprocessing.freeze_support()
    if getattr(sys, "frozen", False):
        # ffmpeg/ffprobe and their libraries travel with the app, including when
        # Finder starts it without Homebrew or a Python installation on PATH.
        bundled_bin = Path(sys._MEIPASS) / "bin"
        os.environ["PATH"] = str(bundled_bin) + os.pathsep + os.environ.get("PATH", "")
    args = [arg for arg in sys.argv[1:] if not arg.startswith("-psn_")]
    if args == ["--bundle-check"]:
        import importlib
        from importlib.resources import files
        import subprocess

        for name in ("webview", "pystray", "sounddevice", "soundcard", "faster_whisper",
                     "ctranslate2", "av", "tokenizers", "phonenumbers", "cryptography", "qrcode"):
            importlib.import_module(name)
        for name in ("index.html", "app.js", "i18n.js", "setup.js", "styles.css"):
            assert files("callscribe").joinpath("web", name).read_bytes(), name
        for name in ("ffmpeg", "ffprobe"):
            subprocess.run([str(bundled_bin / (name + (".exe" if sys.platform == "win32" else ""))),
                            "-version"], check=True, capture_output=True)
        print("CallScribe bundle dependencies and web assets OK", flush=True)
        raise SystemExit(0)
    if not args or args[0] not in {"app", "run", "serve", "process", "init"}:
        args.insert(0, "app")
    from callscribe.cli import main

    raise SystemExit(main(args))
