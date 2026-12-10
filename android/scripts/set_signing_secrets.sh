#!/bin/bash
# Asks for the keystore password once (hidden), checks it against the local
# keystore, and only then stores the GitHub Actions signing secrets.
# The password is never printed or written to disk.
set -euo pipefail

key="${1:-$HOME/CallScribe-keys/CallScribe-release.jks}"
alias_name="callscribe"

keytool_bin=""
for c in "${JAVA_HOME:+$JAVA_HOME/bin/keytool}" \
  "/Applications/Android Studio.app/Contents/jbr/Contents/Home/bin/keytool" \
  "/opt/homebrew/opt/openjdk/bin/keytool" "/usr/local/opt/openjdk/bin/keytool"; do
  if [[ -n "$c" && -x "$c" ]] && "$c" -help >/dev/null 2>&1; then keytool_bin="$c"; break; fi
done
[[ -n "$keytool_bin" ]] || { echo "No working keytool found (install Android Studio or a JDK)."; exit 1; }
[[ -f "$key" ]] || { echo "Keystore not found: $key"; exit 1; }

read -r -s -p "Keystore password: " pw; echo
if ! CALLSCRIBE_PW="$pw" "$keytool_bin" -list -keystore "$key" -alias "$alias_name" -storepass:env CALLSCRIBE_PW >/dev/null 2>&1; then
  echo "That password does not open $key (alias $alias_name). Nothing was changed. Try again."
  exit 1
fi
echo "Password is correct for the local keystore."

base64 < "$key" | tr -d '\n' | gh secret set CALLSCRIBE_KEYSTORE_BASE64
printf '%s' "$pw" | gh secret set CALLSCRIBE_KEYSTORE_PASSWORD
printf '%s' "$alias_name" | gh secret set CALLSCRIBE_KEY_ALIAS
printf '%s' "$pw" | gh secret set CALLSCRIBE_KEY_PASSWORD
unset pw
echo "All 4 GitHub signing secrets updated."
