"""Build distributable macOS DMG/ZIP or Windows onedir ZIP with free tools."""

from __future__ import annotations

import argparse
import os
from pathlib import Path
import platform
import shutil
import subprocess
import sys
import tempfile

from smoke import smoke


def run(*args: str) -> None:
    subprocess.run(args, check=True)


def main() -> None:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--window-check", action="store_true", help="verify the native window too (needs a desktop session)")
    args = parser.parse_args()
    system = platform.system()
    if system not in {"Darwin", "Windows"}:
        parser.error("Build on macOS or Windows; PyInstaller does not cross-compile.")
    arch = {"AMD64": "x86_64", "aarch64": "arm64"}.get(platform.machine(), platform.machine())
    project = Path(__file__).resolve().parents[1]
    target = ("macOS-" + arch) if system == "Darwin" else "Windows"
    work = project / "build/pyinstaller" / target
    output = project / "dist/pyinstaller" / target
    releases = project / "dist/releases"
    work.mkdir(parents=True, exist_ok=True)
    releases.mkdir(parents=True, exist_ok=True)

    from PIL import Image, ImageDraw

    image = Image.new("RGB", (1024, 1024), "#202124")
    draw = ImageDraw.Draw(image)
    draw.rounded_rectangle((160, 110, 864, 914), radius=180, fill="#37d67a")
    for x, height in ((330, 180), (420, 330), (510, 480), (600, 330), (690, 180)):
        draw.line((x, 512 - height // 2, x, 512 + height // 2), fill="#202124", width=42)
    icon = work / ("CallScribe.icns" if system == "Darwin" else "CallScribe.ico")
    image.save(icon)
    env = {**os.environ, "CALLSCRIBE_ICON": str(icon), "CALLSCRIBE_BUILD_ARCH": arch}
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
    else:
        run("ditto", "-c", "-k", "--sequesterRsrc", "--keepParent", str(bundle),
            str(releases / f"CallScribe-{target}.zip"))
        dmg = releases / f"CallScribe-{target}.dmg"
        with tempfile.TemporaryDirectory(prefix="callscribe-dmg-") as scratch:
            stage = Path(scratch) / "stage"
            stage.mkdir()
            shutil.copytree(bundle, stage / bundle.name, symlinks=True)
            (stage / "Applications").symlink_to("/Applications", target_is_directory=True)
            (stage / "INSTALL.txt").write_text(
                "Drag CallScribe to Applications. Right-click > Open on first launch.\n"
                "This free build is ad-hoc signed, not notarized. Installation help:\n"
                "https://github.com/akash-electron/CallScribe#download\n", encoding="utf-8")
            run("hdiutil", "create", "-ov", "-volname", "CallScribe", "-srcfolder", str(stage),
                "-format", "UDZO", str(dmg))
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
