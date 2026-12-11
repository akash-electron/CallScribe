#!/usr/bin/env bash
set -euo pipefail

SPIKE_DIR="$(cd -- "$(dirname -- "${BASH_SOURCE[0]}")" && pwd)"
SDK="${ANDROID_SDK_ROOT:-${ANDROID_HOME:-$HOME/Library/Android/sdk}}"
JDK="${JAVA_HOME:-/Applications/Android Studio.app/Contents/jbr/Contents/Home}"
if [[ ! -x "$JDK/bin/javac" && -x /usr/libexec/java_home ]]; then
    JDK="$(/usr/libexec/java_home 2>/dev/null || true)"
fi
if [[ ! -x "$JDK/bin/javac" ]]; then
    echo 'Set JAVA_HOME to a JDK (11 or newer).' >&2
    exit 1
fi
export JAVA_HOME="$JDK" PATH="$JDK/bin:$PATH"
ANDROID_JAR="$(python3 - "$SDK" <<'PY'
import pathlib, re, sys
jars = list(pathlib.Path(sys.argv[1], 'platforms').glob('android-*/android.jar'))
print(max(jars, key=lambda p: tuple(map(int, re.findall(r'\d+', p.parent.name)))) if jars else '')
PY
)"
D8="$SDK/build-tools/36.0.0/d8"
NDK="${ANDROID_NDK_HOME:-$(python3 - "$SDK" <<'PY'
import pathlib, re, sys
paths = [p for p in pathlib.Path(sys.argv[1], 'ndk').glob('*') if p.is_dir()]
print(max(paths, key=lambda p: tuple(map(int, re.findall(r'\d+', p.name)))) if paths else '')
PY
)}"
case "$(uname -s)" in
    Darwin) HOST_TAG=darwin-x86_64;;
    Linux) HOST_TAG=linux-x86_64;;
    *) echo 'Build on macOS or Linux.' >&2; exit 1;;
esac
CLANG="$NDK/toolchains/llvm/prebuilt/$HOST_TAG/bin/clang"
if [[ ! -f "$ANDROID_JAR" || ! -x "$D8" || ! -x "$CLANG" ]]; then
    echo 'Install an Android platform, build-tools;36.0.0 and an Android NDK.' >&2
    exit 1
fi
mkdir -p "$SPIKE_DIR/build/classes" "$SPIKE_DIR/build/native/arm64-v8a" "$SPIKE_DIR/build/native/x86_64"
printf 'Platform: %s\nNDK: %s\n' "$ANDROID_JAR" "$NDK"
javac --release 11 -cp "$ANDROID_JAR" -d "$SPIKE_DIR/build/classes" "$SPIKE_DIR/PassThrough.java"
for ABI in arm64-v8a x86_64; do
    case "$ABI" in arm64-v8a) TARGET=aarch64-linux-android34;; x86_64) TARGET=x86_64-linux-android34;; esac
    "$CLANG" --target="$TARGET" -std=c11 -O2 -Wall -Wextra -Werror -fPIC -shared \
        -Wl,-z,max-page-size=16384 -Wl,-z,relro,-z,now \
        "$SPIKE_DIR/signals.c" -o "$SPIKE_DIR/build/native/$ABI/libptsignals.so"
done
jar cf "$SPIKE_DIR/build/classes.jar" -C "$SPIKE_DIR/build/classes" .
"$D8" --min-api 34 --lib "$ANDROID_JAR" --output "$SPIKE_DIR/build/passthrough.jar" "$SPIKE_DIR/build/classes.jar"
jar uf "$SPIKE_DIR/build/passthrough.jar" -C "$SPIKE_DIR/build" native
printf '%s\n' "$ANDROID_JAR" > "$SPIKE_DIR/build/platform.txt"
echo "Built: $SPIKE_DIR/build/passthrough.jar"
