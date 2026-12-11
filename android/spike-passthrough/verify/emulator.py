#!/usr/bin/env python3
"""Reproducible integration/fault checks. Every device command targets emulator-5554."""
import array
import math
import os
from pathlib import Path
import re
import subprocess
import sys
import time
import wave

SPIKE = Path(__file__).resolve().parent.parent
BUILD = SPIKE / "build"
EVIDENCE = BUILD / "evidence"
SDK = Path(os.environ.get("ANDROID_SDK_ROOT", os.environ.get("ANDROID_HOME", str(Path.home() / "Library/Android/sdk"))))
JDK = Path(os.environ.get("JAVA_HOME", "/Applications/Android Studio.app/Contents/jbr/Contents/Home"))
ADB = ["adb", "-s", "emulator-5554"]
PACKAGE = "dev.callscribe.passthrough.tone"
ENV = dict(os.environ, JAVA_HOME=str(JDK), PATH=str(JDK / "bin") + os.pathsep + os.environ["PATH"])


def run(args, **kwargs):
    return subprocess.run([str(x) for x in args], check=True, timeout=30, env=ENV, **kwargs)


def shell(*args, check=True):
    return subprocess.run(ADB + ["shell", *map(str, args)], check=check, timeout=15, capture_output=True, text=True)


def wait_text(path, text, process, timeout=5):
    end = time.monotonic() + timeout
    while time.monotonic() < end:
        content = path.read_text(errors="replace")
        if text in content:
            return content
        if process.poll() is not None:
            raise AssertionError(f"Process exited early ({process.returncode}): {content}")
        time.sleep(0.025)
    raise AssertionError(f"No {text!r}: {path.read_text()}")


def policy_snapshot(name):
    content = shell("dumpsys", "media.audio_policy").stdout
    (EVIDENCE / f"{name}-policy.txt").write_text(content)
    return content


def active_mix_count():
    # AudioService lists active mix configs before its historical policy events.
    content = shell("dumpsys", "audio").stdout
    active = content.split("# Audio Policies", 1)[1].split("## Dynamic policy events", 1)[0]
    counts = re.findall(r"^(\d+) AudioMix, reg:", active, re.M)
    assert counts, "AudioService policy dump format changed: " + active
    return sum(map(int, counts))


def wav_read(path, channels):
    with wave.open(str(path), "rb") as wav:
        assert (wav.getnchannels(), wav.getsampwidth(), wav.getframerate()) == (channels, 2, 48000)
        frames = wav.getnframes()
        data = array.array("h", wav.readframes(frames))
        assert len(data) == frames * channels
        assert path.stat().st_size == 44 + len(data) * 2
    if sys.byteorder != "little":
        data.byteswap()
    return data


def amplitude(samples, frequency):
    # Lock-in measurement over an integer-second window: excludes unrelated frequencies.
    n = len(samples)
    real = sum(v * math.cos(2 * math.pi * frequency * i / 48000) for i, v in enumerate(samples))
    imag = sum(v * math.sin(2 * math.pi * frequency * i / 48000) for i, v in enumerate(samples))
    return 2 * math.hypot(real, imag) / n


def build_fixtures(platform):
    tools = SDK / "build-tools/36.0.0"
    for name, source, classpath in (("tone", "ToneActivity.java", str(platform)),
                                    ("probe", "Probe.java", str(platform) + os.pathsep + str(BUILD / "classes"))):
        classes = BUILD / f"{name}-classes"
        classes.mkdir(exist_ok=True)
        run([JDK / "bin/javac", "--release", "11", "-cp", classpath, "-d", classes, SPIKE / "verify" / source])
        run([JDK / "bin/jar", "cf", BUILD / f"{name}-classes.jar", "-C", classes, "."])
        output = BUILD / f"{name}-dex"
        output.mkdir(exist_ok=True)
        run([tools / "d8", "--min-api", "34", "--lib", platform, "--classpath", BUILD / "classes.jar",
             "--output", output, BUILD / f"{name}-classes.jar"])
    apk = BUILD / "tone-unsigned.apk"
    run([tools / "aapt2", "link", "--manifest", SPIKE / "verify/AndroidManifest.xml", "-I", platform, "-o", apk])
    run([JDK / "bin/jar", "uf", apk, "-C", BUILD / "tone-dex", "classes.dex"])
    run([tools / "zipalign", "-f", "4", apk, BUILD / "tone-aligned.apk"])
    key = BUILD / "emulator-test.keystore"
    if not key.exists():
        run([JDK / "bin/keytool", "-genkeypair", "-keystore", key, "-storepass", "android", "-keypass", "android",
             "-alias", "emulator", "-dname", "CN=Emulator test only", "-keyalg", "RSA", "-validity", "3650"], capture_output=True)
    run([tools / "apksigner", "sign", "--ks", key, "--ks-pass", "pass:android", "--key-pass", "pass:android",
         "--out", BUILD / "tone.apk", BUILD / "tone-aligned.apk"])
    run([JDK / "bin/jar", "cf", BUILD / "probe.jar", "-C", BUILD / "probe-dex", "classes.dex"])
    run(ADB + ["install", "-r", BUILD / "tone.apk"])
    for name in ("passthrough.jar", "probe.jar"):
        run(ADB + ["push", BUILD / name, "/data/local/tmp/" + name])


def start_tool(name, seconds, uid, fault=None):
    log = EVIDENCE / f"{name}.txt"
    command = ADB + ["shell", "CLASSPATH=/data/local/tmp/passthrough.jar"]
    if fault:
        command += ["PT_TEST_FAULT=" + fault]
    command += ["app_process", "/", "PassThrough", str(seconds), str(uid)]
    stream = log.open("w")
    process = subprocess.Popen(command, stdout=stream, stderr=subprocess.STDOUT)
    stream.close()
    return process, log


def finish(process, log, expected):
    try:
        code = process.wait(timeout=10)
    except subprocess.TimeoutExpired:
        content = log.read_text()
        match = re.search(r"pid=(\d+) shell_uid", content)
        if match:
            shell("kill", "-TERM", match[1], check=False)
        raise AssertionError("Tool did not honor its hard limit: " + content)
    content = log.read_text()
    assert code == expected, (code, content)
    assert "policy_registered" in content, content
    assert "finished reason=" in content, content
    return content


def pull_outputs(name):
    paths = {}
    for label in ("other", "mic", "mix", "mix-mono"):
        path = EVIDENCE / f"{name}-{label}.wav"
        run(ADB + ["pull", f"/data/local/tmp/pt-{label}.wav", path], capture_output=True)
        paths[label] = path
    return paths


def main():
    assert shell("getprop", "ro.kernel.qemu").stdout.strip() == "1", "Refusing non-emulator target"
    EVIDENCE.mkdir(parents=True, exist_ok=True)
    fingerprint = shell("getprop", "ro.build.fingerprint").stdout.strip()
    (EVIDENCE / "fingerprint.txt").write_text(fingerprint + "\n")
    print(fingerprint, flush=True)
    run(["bash", SPIKE / "build.sh"])
    platform = Path((BUILD / "platform.txt").read_text().strip())
    build_fixtures(platform)
    listing = shell("cmd", "package", "list", "packages", "-U", PACKAGE).stdout
    uid = int(re.search(r"uid:(\d+)", listing).group(1))
    assert uid != 2000 and uid >= 10000
    baseline = active_mix_count()
    print(f"target_app_uid={uid} baseline_active_mixes={baseline}", flush=True)
    probe = None
    try:
        shell("am", "start", "-W", "-n", PACKAGE + "/.ToneActivity")
        time.sleep(0.5)
        probe_log = EVIDENCE / "probe.txt"
        with probe_log.open("w") as stream:
            probe = subprocess.Popen(ADB + ["shell", "CLASSPATH=/data/local/tmp/passthrough.jar:/data/local/tmp/probe.jar",
                                           "app_process", "/", "Probe", "10"], stdout=stream, stderr=subprocess.STDOUT)
        wait_text(probe_log, "probe frames=", probe)
        time.sleep(1.3)  # Keep a full observer second before replay begins.
        process, log = start_tool("normal", 5, uid)
        wait_text(log, "policy_registered", process)
        policy_snapshot("during")
        assert active_mix_count() == baseline + 2, "Missing target divert or independent output observer"
        content = finish(process, log, 0)
        assert "mode=3" in content, content
        assert "timestamp_samples=0 track_ms=unavailable" not in content.split("latency period=total", 1)[1]
        paths = pull_outputs("normal")
        other = wav_read(paths["other"], 1)
        mic = wav_read(paths["mic"], 1)
        stereo = wav_read(paths["mix"], 2)
        mono = wav_read(paths["mix-mono"], 1)
        assert 4 * 48000 < len(other) <= 5 * 48000
        a440 = amplitude(other[48000:96000], 440)
        a880 = amplitude(other[48000:96000], 880)
        assert a440 > 1000 and a880 < a440 * 0.02, (a440, a880)
        match = re.search(r"mic_offset_frames=(\d+) other_offset_frames=(\d+) mix_frames=(\d+)", content)
        left_offset, right_offset, frames = map(int, match.groups())
        assert len(stereo) == frames * 2 and len(mono) == frames
        for i in range(frames):
            left = mic[i - left_offset] if left_offset <= i < left_offset + len(mic) else 0
            right = other[i - right_offset] if right_offset <= i < right_offset + len(other) else 0
            assert (stereo[i * 2], stereo[i * 2 + 1]) == (left, right), i
            assert mono[i] == int((left + right) / 2), i
        assert probe.wait(timeout=12) == 0, probe_log.read_text()
        run(ADB + ["pull", "/data/local/tmp/pt-observed.wav", EVIDENCE / "observed.wav"], capture_output=True)
        observed = wav_read(EVIDENCE / "observed.wav", 1)
        window = observed[3 * 48000:4 * 48000]
        replay440, distractor880 = amplitude(window, 440), amplitude(window, 880)
        assert replay440 > 100 and distractor880 > 100, (replay440, distractor880)
        # Original target 440 Hz is absent from shell output before/after replay.
        before440 = amplitude(observed[:48000], 440)
        after440 = amplitude(observed[-48000:], 440)
        assert before440 < replay440 * 0.05 and after440 < replay440 * 0.05, (before440, after440, replay440)
        print(f"PASS tone capture 440Hz={a440:.1f}, excluded shell880Hz={a880:.1f}; physical-output observer replay440Hz={replay440:.1f}", flush=True)
        assert active_mix_count() == baseline
        for fault in ("exception", "track-start", "stall", "hard-limit"):
            process, log = start_tool(fault, 2, uid, fault)
            content = finish(process, log, 0 if fault == "hard-limit" else 1)
            if fault == "stall":
                assert "watchdog-no-write-500ms" in content, content
            pull_outputs(fault)
            assert active_mix_count() == baseline, fault
            print("PASS safety " + fault, flush=True)
        process, log = start_tool("sigterm", 10, uid)
        content = wait_text(log, "second=1", process)
        pid = re.search(r"pid=(\d+) shell_uid", content).group(1)
        shell("kill", "-TERM", pid)
        content = finish(process, log, 143)
        assert "SAFETY stop=signal-15" in content
        paths = pull_outputs("sigterm")
        for label, path in paths.items():
            wav_read(path, 2 if label == "mix" else 1)
        assert active_mix_count() == baseline
        print("PASS SIGTERM: explicit unregister, readable partial WAVs", flush=True)
        # No-source/shell-exclusion also exercises the bounded UID+VOICE retry.
        process, log = start_tool("uid-miss", 2, 19999)
        content = finish(process, log, 0)
        assert "retry=UID_AND_VOICE" in content
        paths = pull_outputs("uid-miss")
        assert all(v == 0 for v in wav_read(paths["other"], 1)), "Other UIDs leaked into capture"
        assert active_mix_count() == baseline
        for args in ([], ["0", str(uid)], ["601", str(uid)], ["1", "2000"], ["1", "-1"], ["x", str(uid)], ["1", str(uid), "extra"]):
            result = shell("CLASSPATH=/data/local/tmp/passthrough.jar", "app_process", "/", "PassThrough", *args, check=False)
            assert result.returncode == 2, result.stdout + result.stderr
        assert active_mix_count() == baseline
        policy_snapshot("after")
        tone_log = shell("logcat", "-d", "-s", "PTTone:I", "*:S").stdout
        (EVIDENCE / "target-tone.txt").write_text(tone_log)
        assert "device=25" in tone_log, "No evidence of diversion to REMOTE_SUBMIX"
        assert "device=2" in tone_log or "device=1" in tone_log, "No normal output before/after diversion"
        print("PASS UID-only and UID+VOICE feedback exclusion, stereo/mono samples, latency, invalid arguments, policy cleanup", flush=True)
    finally:
        # Only the verifier's own disposable app; never touch other packages or devices.
        shell("am", "force-stop", PACKAGE, check=False)
        if probe is not None and probe.poll() is None:
            probe.wait(timeout=12)


if __name__ == "__main__":
    main()
