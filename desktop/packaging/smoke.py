"""Exercise a frozen build with isolated data and OS-assigned ports only."""

from __future__ import annotations

import argparse
import os
from pathlib import Path
import subprocess
import sys
import tempfile


CHECK_TIMEOUT = 90


def smoke(bundle: Path, *, window: bool = False) -> None:
    executable = bundle / "Contents/MacOS/CallScribe" if bundle.suffix == ".app" else bundle / "CallScribe.exe"
    env = os.environ.copy()
    for key in ("VIRTUAL_ENV", "PYTHONHOME", "PYTHONPATH"):
        env.pop(key, None)
    env["HF_HUB_OFFLINE"] = "1"
    env["HF_HUB_DISABLE_TELEMETRY"] = "1"
    if bundle.suffix == ".app":
        env["PATH"] = "/usr/bin:/bin:/usr/sbin:/sbin"
    with tempfile.TemporaryDirectory(prefix="callscribe-smoke-") as scratch:
        # A stranger's first run has no developer config or model cache. Never
        # inherit the build account's HOME, even for bundle dependency checks.
        fresh_home = Path(scratch) / "home"
        fresh_home.mkdir()
        env.update(HOME=str(fresh_home), USERPROFILE=str(fresh_home),
                   APPDATA=str(fresh_home / "AppData" / "Roaming"),
                   LOCALAPPDATA=str(fresh_home / "AppData" / "Local"),
                   XDG_CONFIG_HOME=str(fresh_home / ".config"), XDG_CACHE_HOME=str(fresh_home / ".cache"),
                    HF_HOME=str(fresh_home / ".cache" / "huggingface"))
        for index, args in enumerate((["--bundle-check"], ["app", "--headless", "--check"],
                                      *([["app", "--check"]] if window else []))):
            stdout_path = Path(scratch) / f"check-{index}.stdout"
            stderr_path = Path(scratch) / f"check-{index}.stderr"
            env.update(CALLSCRIBE_CHECK_STDOUT=str(stdout_path), CALLSCRIBE_CHECK_STDERR=str(stderr_path))
            timeout_error = None
            # Files also capture native-library diagnostics and cannot deadlock
            # on a full pipe or wait for an inherited pipe handle to close.
            with stdout_path.open("ab", buffering=0) as stdout, stderr_path.open("ab", buffering=0) as stderr:
                try:
                    result = subprocess.run([str(executable.resolve()), *args], cwd=scratch, env=env,
                                            stdin=subprocess.DEVNULL, stdout=stdout, stderr=stderr,
                                            timeout=CHECK_TIMEOUT)
                except subprocess.TimeoutExpired as exc:
                    timeout_error = exc
            output = stdout_path.read_text(encoding="utf-8", errors="replace")
            errors = stderr_path.read_text(encoding="utf-8", errors="replace")
            if timeout_error is not None:
                print(f"stdout:\n{output}\nstderr:\n{errors}", file=sys.stderr, flush=True)
                raise RuntimeError(f"Frozen check timed out after {CHECK_TIMEOUT}s: {args}\n"
                                   f"stdout:\n{output}\nstderr:\n{errors}") from timeout_error
            if result.returncode:
                raise RuntimeError(f"Frozen check failed ({result.returncode}): {args}\n"
                                   f"stdout:\n{output}\nstderr:\n{errors}")
            print(f"PASS {' '.join(args)}: {output.strip()}", flush=True)


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("bundle", type=Path)
    parser.add_argument("--window", action="store_true", help="also open, verify and close a native window")
    args = parser.parse_args()
    smoke(args.bundle, window=args.window)
