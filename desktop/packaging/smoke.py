"""Exercise a frozen build with isolated data and OS-assigned ports only."""

from __future__ import annotations

import argparse
import os
from pathlib import Path
import subprocess
import tempfile


def smoke(bundle: Path, *, window: bool = False) -> None:
    executable = bundle / "Contents/MacOS/CallScribe" if bundle.suffix == ".app" else bundle / "CallScribe.exe"
    env = os.environ.copy()
    for key in ("VIRTUAL_ENV", "PYTHONHOME", "PYTHONPATH"):
        env.pop(key, None)
    env["HF_HUB_OFFLINE"] = "1"
    if bundle.suffix == ".app":
        env["PATH"] = "/usr/bin:/bin:/usr/sbin:/sbin"
    with tempfile.TemporaryDirectory(prefix="callscribe-smoke-") as scratch:
        # A stranger's first run has no developer config or model cache. Never
        # inherit the build account's HOME, even for bundle dependency checks.
        fresh_home = Path(scratch) / "home"
        fresh_home.mkdir()
        env.update(HOME=str(fresh_home), USERPROFILE=str(fresh_home),
                   XDG_CONFIG_HOME=str(fresh_home / ".config"), XDG_CACHE_HOME=str(fresh_home / ".cache"),
                   HF_HOME=str(fresh_home / ".cache" / "huggingface"))
        for args in (["--bundle-check"], ["app", "--headless", "--check"],
                     *([["app", "--check"]] if window else [])):
            result = subprocess.run([str(executable.resolve()), *args], cwd=scratch, env=env,
                                    capture_output=True, text=True, timeout=90)
            if result.returncode:
                raise RuntimeError(f"Frozen check failed ({result.returncode}): {args}\n{result.stdout}\n{result.stderr}")
            print(f"PASS {' '.join(args)}: {result.stdout.strip()}", flush=True)


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("bundle", type=Path)
    parser.add_argument("--window", action="store_true", help="also open, verify and close a native window")
    args = parser.parse_args()
    smoke(args.bundle, window=args.window)
