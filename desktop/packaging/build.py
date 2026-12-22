"""Build distributable macOS DMG/ZIP or Windows onedir ZIP/installer with free tools."""

from __future__ import annotations

import argparse
import os
from pathlib import Path
import platform
import re
import shutil
import subprocess
import sys
import tempfile
import time

from smoke import smoke


WINDOWS_INSTALLER_NAME = "CallScribe-Windows-Setup.exe"


def run(*args: str) -> None:
    subprocess.run(args, check=True)


def build_mac_audio_helper(project: Path, arch: str, output: Path | None = None) -> Path:
    """Compile the dependency-free process-tap/SCKit helper before PyInstaller."""
    source = project / "native" / "callscribe-audiotap.swift"
    output = output or project / "native" / "callscribe-audiotap"
    if not source.is_file():
        raise RuntimeError(f"Missing macOS audio helper source: {source}")
    output.parent.mkdir(parents=True, exist_ok=True)
    run("swiftc", "-O", "-target", f"{arch}-apple-macos13.0",
        "-framework", "CoreAudio", "-framework", "AudioToolbox", "-framework", "ScreenCaptureKit",
        "-framework", "AVFoundation", "-framework", "CoreMedia", "-framework", "Foundation",
        str(source), "-o", str(output))
    output.chmod(0o755)
    return output


def find_inno_compiler() -> Path:
    """Return ISCC.exe from the environment, PATH, or a standard install path."""
    candidates: list[Path] = []
    configured = os.environ.get("ISCC") or os.environ.get("ISCC_PATH")
    if configured:
        candidates.append(Path(configured))
    for name in ("ISCC.exe", "ISCC"):
        located = shutil.which(name)
        if located:
            candidates.append(Path(located))
    for root in (os.environ.get("ProgramFiles(x86)"), os.environ.get("ProgramFiles")):
        if root:
            candidates.append(Path(root) / "Inno Setup 6" / "ISCC.exe")
    for candidate in candidates:
        if candidate.is_file():
            return candidate
    raise RuntimeError(
        "Inno Setup compiler not found. Install the pinned Inno Setup package "
        "or set ISCC to the full path to ISCC.exe."
    )


def windows_app_version() -> str:
    """Get the release tag supplied by Actions, with a local-build fallback."""
    version = os.environ.get("CALLSCRIBE_APP_VERSION", "").strip()
    if version.startswith("v") and len(version) > 1 and version[1].isdigit():
        version = version[1:]
    return version or source_version()


def source_version() -> str:
    source = (Path(__file__).resolve().parents[1] / "callscribe" / "__init__.py").read_text(encoding="utf-8")
    return re.search(r'^__version__ = "([^"]+)"$', source, re.M)[1]


def check_release_version() -> None:
    """An app older than its tag would offer users the same update forever."""
    if os.environ.get("CALLSCRIBE_APP_VERSION", "").strip() and windows_app_version() != source_version():
        raise SystemExit(f"Release {windows_app_version()} contains version {source_version()}. "
                         "Update desktop/callscribe/__init__.py and desktop/pyproject.toml, then tag again.")


def check_windows_update(installer: Path, install_dir: Path) -> None:
    """Run Setup as an in-app update does: wait for the old app, replace it, reopen it."""
    # Reopening starts the real app, so only do that on a disposable CI computer.
    relaunch = bool(os.environ.get("GITHUB_ACTIONS"))
    marker = install_dir / "CallScribe.exe"
    os.utime(marker, (0, 0))
    old_app = subprocess.Popen([sys.executable, "-c", "import time; time.sleep(8)"])
    run(str(installer), "/VERYSILENT", "/SUPPRESSMSGBOXES", "/NORESTART", f"/DIR={install_dir}",
        f"/UPDATEPID={old_app.pid}", f"/RELAUNCH={int(relaunch)}")
    if old_app.poll() is None:
        old_app.kill()
        raise RuntimeError("Setup did not wait for the running app to quit")
    if marker.stat().st_mtime < 86400 * 365:
        raise RuntimeError("Setup did not replace the installed app")
    if not relaunch:
        return
    for _ in range(60):
        tasks = subprocess.run(["tasklist", "/FI", "IMAGENAME eq CallScribe.exe"], capture_output=True, text=True).stdout
        if "CallScribe.exe" in tasks:
            break
        time.sleep(1)
    else:
        raise RuntimeError("Setup did not reopen CallScribe after the update")
    print("Windows in-app update check passed", flush=True)
    subprocess.run(["taskkill", "/F", "/T", "/IM", "CallScribe.exe"], check=False)
    time.sleep(5)  # Windows releases the files shortly after the process ends.


def build_windows_installer(bundle: Path, releases: Path) -> Path:
    """Compile and smoke-test the per-user Inno Setup installer."""
    script = Path(__file__).with_name("windows") / "CallScribe.iss"
    installer = releases / WINDOWS_INSTALLER_NAME
    compiler = find_inno_compiler()
    # The source path in the .iss file is relative to that .iss file,
    # so only the release tag needs to cross the compiler command-line boundary.
    run(str(compiler), f"/DAppVersion={windows_app_version()}", f"/O{releases}", str(script))
    if not installer.is_file() or not installer.stat().st_size:
        raise RuntimeError(f"Inno Setup did not create {installer}")

    with tempfile.TemporaryDirectory(prefix="callscribe-installer-") as scratch:
        install_dir = Path(scratch) / "CallScribe"
        uninstaller = install_dir / "unins000.exe"
        try:
            run(str(installer), "/VERYSILENT", "/SUPPRESSMSGBOXES", "/CURRENTUSER",
                "/NORESTART", f"/DIR={install_dir}")
            executable = install_dir / "CallScribe.exe"
            if not executable.is_file():
                raise RuntimeError(f"Installer did not create {executable}")
            # This uses a fresh HOME and file-backed diagnostics, just like the
            # direct onedir smoke above, and never starts the listener on 8765.
            smoke(install_dir)
            check_windows_update(installer, install_dir)
        finally:
            if uninstaller.is_file():
                run(str(uninstaller), "/VERYSILENT", "/SUPPRESSMSGBOXES", "/NORESTART")
    return installer


def main() -> None:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--window-check", action="store_true", help="verify the native window too (needs a desktop session)")
    parser.add_argument("--build-root", type=Path, help="put all build and release outputs in this isolated directory")
    args = parser.parse_args()
    system = platform.system()
    if system not in {"Darwin", "Windows"}:
        parser.error("Build on macOS or Windows; PyInstaller does not cross-compile.")
    check_release_version()
    arch = {"AMD64": "x86_64", "aarch64": "arm64"}.get(platform.machine(), platform.machine())
    project = Path(__file__).resolve().parents[1]
    build_root = args.build_root.expanduser().resolve() if args.build_root else project
    target = ("macOS-" + arch) if system == "Darwin" else "Windows"
    work = build_root / "build/pyinstaller" / target
    output = build_root / "dist/pyinstaller" / target
    releases = build_root / "dist/releases"
    work.mkdir(parents=True, exist_ok=True)
    releases.mkdir(parents=True, exist_ok=True)

    helper = build_mac_audio_helper(project, arch, work / "callscribe-audiotap") if system == "Darwin" else None

    icon = project.parent / "assets" / ("CallScribe.icns" if system == "Darwin" else "CallScribe.ico")
    if not icon.is_file():
        raise RuntimeError("Missing branding assets; run scripts/generate_logo_assets.py from the repository root.")
    env = {**os.environ, "CALLSCRIBE_ICON": str(icon), "CALLSCRIBE_BUILD_ARCH": arch,
           "CALLSCRIBE_BUNDLE_VERSION": source_version()}
    if helper:
        env["CALLSCRIBE_AUDIO_HELPER"] = str(helper)
    subprocess.run([sys.executable, "-m", "PyInstaller", "--noconfirm", "--clean",
                    "--workpath", str(work), "--distpath", str(output),
                    str(project / "packaging/callscribe.spec")], env=env, check=True)
    bundle = output / ("CallScribe.app" if system == "Darwin" else "CallScribe")
    if system == "Darwin":
        run("codesign", "--force", "--deep", "--sign", "-", str(bundle))
        run("codesign", "--verify", "--deep", "--strict", str(bundle))
    smoke(bundle, window=args.window_check)
    if system == "Windows":
        shutil.make_archive(str(releases / "CallScribe-Windows"), "zip", output, "CallScribe")
        build_windows_installer(bundle, releases)
    else:
        run("ditto", "-c", "-k", "--sequesterRsrc", "--keepParent", str(bundle),
            str(releases / f"CallScribe-{target}.zip"))
        dmg = releases / f"CallScribe-{target}.dmg"
        with tempfile.TemporaryDirectory(prefix="callscribe-dmg-") as scratch:
            stage = Path(scratch) / "stage"
            stage.mkdir()
            shutil.copytree(bundle, stage / bundle.name, symlinks=True)
            shutil.copyfile(icon, stage / ".VolumeIcon.icns")
            setfile = shutil.which("SetFile")
            (stage / "Applications").symlink_to("/Applications", target_is_directory=True)
            (stage / "INSTALL.txt").write_text(
                "Drag CallScribe to Applications. Right-click > Open on first launch.\n"
                "This free build is ad-hoc signed, not notarized. Installation help:\n"
                "https://github.com/akash-electron/CallScribe#download\n", encoding="utf-8")
            writable = Path(scratch) / "CallScribe-writable.dmg"
            run("hdiutil", "create", "-ov", "-volname", "CallScribe", "-srcfolder", str(stage),
                "-format", "UDRW", str(writable))
            if setfile:
                # APFS image creation drops the source folder's Finder flags.
                # Set the custom-icon flag on the actual volume before compression.
                icon_mount = Path(scratch) / "icon-volume"
                icon_mount.mkdir()
                run("hdiutil", "attach", "-readwrite", "-nobrowse", "-mountpoint", str(icon_mount), str(writable))
                try:
                    run(setfile, "-a", "C", str(icon_mount))
                finally:
                    run("hdiutil", "detach", str(icon_mount))
            run("hdiutil", "convert", str(writable), "-ov", "-format", "UDZO", "-o", str(dmg))
        run("hdiutil", "verify", str(dmg))
        # Test the actual download, on a read-only mounted volume, outside the repo.
        with tempfile.TemporaryDirectory(prefix="callscribe-mount-") as scratch:
            mount = Path(scratch) / "volume"
            mount.mkdir()
            run("hdiutil", "attach", "-readonly", "-nobrowse", "-mountpoint", str(mount), str(dmg))
            try:
                smoke(mount / "CallScribe.app", window=args.window_check)
            finally:
                run("hdiutil", "detach", str(mount))
    print(f"Downloads: {releases}", flush=True)


if __name__ == "__main__":
    main()
