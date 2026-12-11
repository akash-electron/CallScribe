#!/usr/bin/env bash
set -euo pipefail

SPIKE_DIR="$(cd -- "$(dirname -- "${BASH_SOURCE[0]}")" && pwd)"
SDK="${ANDROID_SDK_ROOT:-${ANDROID_HOME:-$HOME/Library/Android/sdk}}"
if [[ ! -d "$SDK" ]]; then
    echo 'Set ANDROID_SDK_ROOT to your Android SDK directory.' >&2
    exit 1
fi

JDK="${JAVA_HOME:-}"
if [[ -z "$JDK" && -x '/Applications/Android Studio.app/Contents/jbr/Contents/Home/bin/javac' ]]; then
    JDK='/Applications/Android Studio.app/Contents/jbr/Contents/Home'
elif [[ -z "$JDK" && -x /usr/libexec/java_home ]]; then
    JDK="$(/usr/libexec/java_home 2>/dev/null || true)"
fi
if [[ -n "$JDK" ]]; then
    export PATH="$JDK/bin:$PATH"
fi
javac -version

ANDROID_JAR="$SDK/platforms/android-36/android.jar"
if [[ ! -f "$ANDROID_JAR" ]]; then
    ANDROID_JAR="$(python3 - "$SDK" <<'PY'
import pathlib, re, sys
jars = list(pathlib.Path(sys.argv[1], 'platforms').glob('android-*/android.jar'))
def version(path):
    return tuple(map(int, re.findall(r'\d+', path.parent.name)))
print(max(jars, key=version) if jars else '')
PY
)"
fi
D8="$SDK/build-tools/36.0.0/d8"
if [[ ! -f "$ANDROID_JAR" || ! -x "$D8" ]]; then
    echo 'An Android platform and build-tools;36.0.0 are required.' >&2
    exit 1
fi

mkdir -p "$SPIKE_DIR/build/classes"
echo "Platform: $ANDROID_JAR"
javac --release 11 -cp "$ANDROID_JAR" -d "$SPIKE_DIR/build/classes" "$SPIKE_DIR/VcSpike.java"
jar cf "$SPIKE_DIR/build/classes.jar" -C "$SPIKE_DIR/build/classes" .
"$D8" --min-api 34 --lib "$ANDROID_JAR" --output "$SPIKE_DIR/build/vcspike.jar" "$SPIKE_DIR/build/classes.jar"
echo "Built: $SPIKE_DIR/build/vcspike.jar"
