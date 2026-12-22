# PyInstaller onedir bundle. Build on each target OS/architecture; no model cache.
import os
from pathlib import Path
import shutil
import sys

from PyInstaller.utils.hooks import collect_data_files, collect_dynamic_libs, collect_submodules, copy_metadata

project = Path(SPECPATH).parent
icon = os.environ.get("CALLSCRIBE_ICON") or str(project.parent / "assets" / (
    "CallScribe.icns" if sys.platform == "darwin" else "CallScribe.ico"))
datas = collect_data_files("callscribe", includes=["web/*", "icons/*.png"])
binaries = []
if sys.platform == "darwin":
    helper = Path(os.environ.get("CALLSCRIBE_AUDIO_HELPER", str(project / "native" / "callscribe-audiotap")))
    if not helper.is_file():
        raise SystemExit("Compile native/callscribe-audiotap.swift before packaging.")
    binaries.append((str(helper), "."))
hiddenimports = []
for package in ("faster_whisper", "ctranslate2", "av", "tokenizers", "soundcard", "qrcode", "phonenumbers"):
    datas += collect_data_files(package)
    binaries += collect_dynamic_libs(package)
    hiddenimports += collect_submodules(package, filter=lambda name: not any(
        part in {"tests", "__pyinstaller", "converters"} for part in name.split(".")))
for distribution in ("faster-whisper", "ctranslate2", "huggingface-hub", "tokenizers", "pywebview"):
    datas += copy_metadata(distribution)
for program in ("ffmpeg", "ffprobe"):
    path = shutil.which(program)
    if path is None:
        raise SystemExit(f"Install {program} on the build host before packaging.")
    binaries.append((path, "bin"))

if sys.platform == "darwin":
    hiddenimports += ["webview.platforms.cocoa", "pystray._darwin", "Quartz", "keyring.backends.macOS"]
else:
    hiddenimports += ["webview.platforms.winforms", "pystray._win32", "keyring.backends.Windows"]

a = Analysis(
    [str(Path(SPECPATH) / "entrypoint.py")],
    pathex=[str(project)],
    binaries=binaries,
    datas=datas,
    hiddenimports=hiddenimports,
    excludes=["pytest", "tkinter", "torch", "tensorflow", "matplotlib", "IPython",
              "PyQt5", "PyQt6", "PySide2", "PySide6"],
    noarchive=False,
)
pyz = PYZ(a.pure)
exe = EXE(
    pyz, a.scripts, [], exclude_binaries=True, name="CallScribe",
    debug=False, strip=False, upx=False, console=False,
    icon=icon,
    target_arch=os.environ.get("CALLSCRIBE_BUILD_ARCH") if sys.platform == "darwin" else None,
    codesign_identity="-" if sys.platform == "darwin" else None,
)
collection = COLLECT(exe, a.binaries, a.datas, strip=False, upx=False, name="CallScribe")
if sys.platform == "darwin":
    app = BUNDLE(
        collection, name="CallScribe.app", icon=icon,
        bundle_identifier="com.callscribe.desktop",
        info_plist={
            "CFBundleDisplayName": "CallScribe",
            "CFBundleShortVersionString": os.environ.get("CALLSCRIBE_BUNDLE_VERSION", "0.0.0"),
            "CFBundleVersion": os.environ.get("CALLSCRIBE_BUNDLE_VERSION", "0.0.0"),
            "NSHighResolutionCapable": True,
             "NSMicrophoneUsageDescription": "CallScribe records your side of calls after you choose to record.",
             "NSAudioCaptureUsageDescription": "CallScribe captures the selected calling app audio after you choose to record.",
              "NSScreenCaptureUsageDescription": "CallScribe captures only calling-app audio as a fallback and reads caller window titles when you enable contact rules. No screen images are saved.",
            "LSUIElement": False,
        },
    )
