#!/bin/bash
# Run explicitly once, then back up the same key for every future update.
set -euo pipefail
umask 077
repo_dir="$(cd "$(dirname "$0")/../.." && pwd -P)"
key_path="${1:-$HOME/CallScribe-keys/CallScribe-release.jks}"
python_bin="${PYTHON:-python3}"
key_path="$("$python_bin" - "$repo_dir" "$key_path" <<'PY'
from pathlib import Path
import sys
repo, key = Path(sys.argv[1]).resolve(), Path(sys.argv[2]).expanduser().resolve()
if key == repo or repo in key.parents:
    raise SystemExit("Refusing to create a keystore inside the repository.")
if key.exists():
    raise SystemExit("That path already exists. Keep the existing key for updates.")
key.parent.mkdir(parents=True, exist_ok=True, mode=0o700)
print(key)
PY
)"
keytool -genkeypair -keystore "$key_path" -storetype PKCS12 -alias callscribe \
  -keyalg RSA -keysize 4096 -validity 36500
chmod 600 "$key_path"
cat <<EOF
Keystore created outside the repository: $key_path
Back up this file and its password securely. Every update must use the SAME key.

To configure GitHub later, use Settings > Secrets and variables > Actions:
  CALLSCRIBE_KEYSTORE_BASE64    base64 of the entire keystore (keep it private)
  CALLSCRIBE_KEYSTORE_PASSWORD  the password you just entered
  CALLSCRIBE_KEY_ALIAS          callscribe
  CALLSCRIBE_KEY_PASSWORD       the same password (PKCS12)

If you choose to use GitHub CLI, run these yourself:
  base64 < "$key_path" | gh secret set CALLSCRIBE_KEYSTORE_BASE64
  gh secret set CALLSCRIBE_KEYSTORE_PASSWORD
  gh secret set CALLSCRIBE_KEY_ALIAS
  gh secret set CALLSCRIBE_KEY_PASSWORD

For local signed builds, set CALLSCRIBE_KEYSTORE_PATH and the three credential
variables, or create ~/CallScribe-keys/keystore.properties as documented.
This script never uploads or sets any secrets.
EOF
