"""Replace the installed app with a verified update after CallScribe quits, then reopen it."""

from __future__ import annotations

import os
from pathlib import Path
import plistlib
import shutil
import subprocess
import sys

# Runs after this process has gone: a failed swap always puts the old app back.
_MAC_SWAP = r"""
pid=$1 app=$2 staged=$3 previous=$4 image=$5
tries=0
while kill -0 "$pid" 2>/dev/null; do
  tries=$((tries + 1))
  if [ "$tries" -ge 600 ]; then rm -rf "$staged"; exit 1; fi
  sleep 0.1
done
if mv "$app" "$previous" && mv "$staged" "$app"; then
  open "$app"
  rm -rf "$previous" "$(dirname "$image")"
else
  [ -e "$app" ] || mv "$previous" "$app"
  rm -rf "$staged"
  open "$image"
  open "$app"
  osascript -e 'display dialog "CallScribe could not replace itself. Quit it, then drag CallScribe from the open disk image to Applications." with title "CallScribe update" buttons {"OK"} default button "OK"'
fi
"""


def child_environment() -> dict[str, str]:
    """The reopened app must not inherit this PyInstaller process's private state."""
    env = {key: value for key, value in os.environ.items() if not key.startswith(("_PYI_", "_MEI"))}
    env["PYINSTALLER_RESET_ENVIRONMENT"] = "1"
    return env


def installed_mac_app() -> Path | None:
    """This app's bundle, unless it runs from source, a disk image or a translocated copy."""
    if not getattr(sys, "frozen", False):
        return None
    executable = Path(sys.executable).resolve()
    app = executable.parents[2] if len(executable.parents) > 2 else executable
    if app.suffix != ".app" or "AppTranslocation" in app.parts or not os.access(app.parent, os.W_OK):
        return None
    return app


def installed_windows_folder() -> Path | None:
    """The Setup-installed folder; the portable ZIP has no uninstaller beside it."""
    folder = Path(sys.executable).resolve().parent
    return folder if getattr(sys, "frozen", False) and (folder / "unins000.exe").is_file() else None


def _info(app: Path) -> dict:
    return plistlib.loads((app / "Contents" / "Info.plist").read_bytes())


def mount(image: Path) -> str:
    mounted = subprocess.run(["hdiutil", "attach", "-readonly", "-nobrowse", "-plist", str(image)],
                             check=True, capture_output=True, timeout=60)
    volumes = [entity["mount-point"] for entity in plistlib.loads(mounted.stdout).get("system-entities", [])
               if entity.get("mount-point")]
    if not volumes:
        raise RuntimeError("The update disk image could not be mounted.")
    return volumes[0]


def replace_mac_app(image: Path, tag: str, app: Path) -> None:
    """Copy and check the new app beside the old one, then swap them once this process exits."""
    staged, previous = app.with_name(".CallScribe-update.app"), app.with_name(".CallScribe-previous.app")
    for leftover in (staged, previous):
        if leftover.exists():
            shutil.rmtree(leftover)
    volume = mount(image)
    try:
        subprocess.run(["ditto", str(Path(volume) / "CallScribe.app"), str(staged)],
                       check=True, capture_output=True, timeout=300)
        subprocess.run(["codesign", "--verify", "--deep", "--strict", str(staged)],
                       check=True, capture_output=True, timeout=120)
        new = _info(staged)
        if (new["CFBundleIdentifier"] != _info(app)["CFBundleIdentifier"]
                or new["CFBundleShortVersionString"] != tag.removeprefix("v")):
            raise ValueError("The disk image does not contain this update.")
        subprocess.Popen(["/bin/sh", "-c", _MAC_SWAP, "callscribe-update", str(os.getpid()), str(app),
                          str(staged), str(previous), str(image)], env=child_environment(), start_new_session=True,
                         stdin=subprocess.DEVNULL, stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL)
    except BaseException:
        shutil.rmtree(staged, ignore_errors=True)
        raise
    finally:
        subprocess.run(["hdiutil", "detach", volume, "-force"], check=False, capture_output=True, timeout=60)


def run_windows_setup(setup: Path) -> None:
    """Update in place with only a progress window; the portable copy keeps the normal wizard."""
    command, folder = [str(setup)], installed_windows_folder()
    if folder:
        # CallScribe.iss waits for this process, then starts the new version.
        command += ["/SILENT", "/NORESTART", f"/DIR={folder}", f"/UPDATEPID={os.getpid()}", "/RELAUNCH=1"]
    subprocess.Popen(command, cwd=str(setup.parent), env=child_environment())
