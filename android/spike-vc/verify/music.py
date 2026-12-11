#!/usr/bin/env python3
"""Build and check music copy on emulator-5554 only; uses the standard library."""
import array
import math
import os
from pathlib import Path
import re
import subprocess
import sys
import wave

SPIKE = Path(__file__).resolve().parent.parent
SDK = Path(os.environ.get("ANDROID_SDK_ROOT", os.environ.get(
    "ANDROID_HOME", str(Path.home() / "Library/Android/sdk"))))
JDK = Path(os.environ.get("JAVA_HOME", "/Applications/Android Studio.app/Contents/jbr/Contents/Home"))
ADB = ["adb", "-s", "emulator-5554"]


def run(args, **kwargs):
    return subprocess.run([str(arg) for arg in args], check=True, timeout=30, **kwargs)


if run(ADB + ["shell", "getprop", "ro.kernel.qemu"], capture_output=True,
       text=True).stdout.strip() != "1":
    sys.exit("emulator-5554 is not an emulator; refusing to run")
print(run(ADB + ["shell", "getprop", "ro.build.fingerprint"], capture_output=True,
          text=True).stdout.strip(), flush=True)
run(["bash", SPIKE / "build.sh"])
platform = SDK / "platforms/android-36/android.jar"
if not platform.is_file():
    platform = max((SDK / "platforms").glob("android-*/android.jar"),
                   key=lambda p: tuple(map(int, re.findall(r"\d+", p.parent.name))))
evidence = SPIKE / "build/evidence"
evidence.mkdir(exist_ok=True)
classes = SPIKE / "build/tone-classes"
classes.mkdir(exist_ok=True)
tool = lambda name: JDK / "bin" / name if (JDK / "bin" / name).is_file() else name
run([tool("javac"), "--release", "11", "-cp", platform, "-d", classes,
     SPIKE / "verify/Tone.java"])
run([tool("jar"), "cf", SPIKE / "build/tone-classes.jar", "-C", classes, "."])
env = dict(os.environ, PATH=str(JDK / "bin") + os.pathsep + os.environ["PATH"])
run([SDK / "build-tools/36.0.0/d8", "--min-api", "34", "--lib", platform,
     "--output", SPIKE / "build/vcspike-tone.jar", SPIKE / "build/tone-classes.jar"], env=env)
for jar in ("vcspike.jar", "vcspike-tone.jar"):
    run(ADB + ["push", SPIKE / "build" / jar, "/data/local/tmp/" + jar])

tone = subprocess.Popen(ADB + ["shell",
    "CLASSPATH=/data/local/tmp/vcspike.jar:/data/local/tmp/vcspike-tone.jar",
    "app_process", "/", "Tone", "12", "1"], stdout=subprocess.PIPE,
    stderr=subprocess.STDOUT, text=True)
tone_log = ""
try:
    tone_log = tone.stdout.readline()
    if "route=BUILTIN_SPEAKER" not in tone_log:
        raise RuntimeError("Tone did not start: " + tone_log)
    for variant in ("a", "b"):
        result = run(ADB + ["shell", "CLASSPATH=/data/local/tmp/vcspike.jar",
                     "app_process", "/", "VcSpike", "3", variant],
                     capture_output=True, text=True)
        log = result.stdout + result.stderr
        (evidence / f"media-{variant}.txt").write_text(log)
        print(log, end="", flush=True)
        if log.count("second=") != 3 or "route=0x3 voiceCapture=true" not in log:
            raise RuntimeError("Unexpected capture diagnostics")
        path = evidence / f"media-{variant}.wav"
        run(ADB + ["pull", f"/data/local/tmp/vcspike-{variant}.wav", path], capture_output=True)
        with wave.open(str(path), "rb") as wav:
            if (wav.getnchannels(), wav.getsampwidth(), wav.getframerate(), wav.getnframes()) != (1, 2, 48000, 144000):
                raise RuntimeError("WAV format or duration mismatch")
            samples = array.array("h", wav.readframes(wav.getnframes()))
        if sys.byteorder != "little":
            samples.byteswap()
        rms = math.sqrt(sum(int(sample) ** 2 for sample in samples) / len(samples))
        if not (rms < 1 if variant == "a" else rms > 100):
            raise RuntimeError(f"Unexpected media RMS for {variant}: {rms}")
        if variant == "b":
            middle = samples[48000:96000]
            crossings = sum(x <= 0 < y for x, y in zip(middle, middle[1:]))
            if not 438 <= crossings <= 442:
                raise RuntimeError(f"Expected 440 Hz tone, got {crossings} crossings/second")
        print(f"PASS media-{variant}: PCM16/48000/mono, 3s, RMS={rms:.3f}", flush=True)
finally:
    rest, _ = tone.communicate(timeout=20)
    tone_log += rest
    (evidence / "tone-media.txt").write_text(tone_log)
    if tone.returncode != 0 or tone_log.count("route=BUILTIN_SPEAKER") != 12:
        raise RuntimeError("Tone did not keep playing on the speaker: " + tone_log)
print("PASS: tone stayed routed to BUILTIN_SPEAKER before, during and after both captures")
