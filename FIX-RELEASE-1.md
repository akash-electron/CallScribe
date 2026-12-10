# Fix: Windows job of the v0.1.0 release workflow failed (run 48499061289)

The Windows packaging job runs the desktop tests and 3 failed there (they passed in ci.yml on windows-latest, so check what differs between ci.yml and release.yml, e.g. env, Python, node, ordering):
1. tests/test_onboarding.py::test_loopback_test_verifies_generated_tone_only_on_them[Darwin-0] and [Darwin-None]: the test patches the platform to Darwin, then callscribe/platform_defaults.py:84 memory_gb() (called from recommended_model at :104) uses ctypes to load the macOS libc, which on a real Windows host raises "TypeError: argument of type 'NoneType' is not iterable" in ctypes/__init__.py. memory_gb must never crash: guard the OS-specific ctypes calls by the real host OS (or wrap in try/except returning None) and fall back to a safe default; the test must mock memory_gb or the OS call instead of touching ctypes.
2. tests/test_security.py::test_javascript_renders_transcript_xss_as_escaped_text: subprocess `node -e ...` hit TimeoutExpired on Windows. Give it a longer timeout in CI, make sure node is installed in the release workflow (actions/setup-node pinned) the same way ci.yml does, and skip with a clear reason if node is not available.
Make release.yml run tests exactly like ci.yml for each OS.

Do not commit, push or tag. Done when local pytest passes and actionlint passes.
