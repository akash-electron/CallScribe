#!/bin/bash
set -euo pipefail
project_dir="$(cd "$(dirname "$0")/.." && pwd)"
exec "$project_dir/.venv/bin/python" "$project_dir/packaging/build.py" "$@"
