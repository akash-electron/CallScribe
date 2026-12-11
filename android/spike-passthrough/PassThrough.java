import android.app.Application;
import android.app.Instrumentation;
import android.content.AttributionSource;
import android.content.Context;
import android.content.ContextWrapper;
import android.media.AudioAttributes;
import android.media.AudioDeviceInfo;
import android.media.AudioFormat;
import android.media.AudioManager;
import android.media.AudioRecord;
import android.media.AudioTimestamp;
import android.media.AudioTrack;
import android.media.MediaRecorder;
import android.os.Build;
import android.os.Looper;
import android.os.Process;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.RandomAccessFile;
import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.channels.FileChannel;
import java.nio.channels.FileLock;
import java.nio.charset.StandardCharsets;
import java.util.Locale;
import java.util.concurrent.atomic.AtomicBoolean;

/** Standalone shell-uid experiment. No AudioManager mode, focus, volume or device changes. */
public final class PassThrough {
    static final int RATE = 48000;
    static final int CHUNK = RATE / 200; // 5 ms; never wait for a whole second before replay.
    static final int SHELL_UID = 2000;
    static final String DIRECTORY = "/data/local/tmp/";
    private static final long STALL_NS = 500_000_000L;
    private static final int MAX_SECONDS = 600;
    private final AtomicBoolean stopping = new AtomicBoolean();
    private volatile int status;
    private volatile String stopReason = "complete";
    private volatile Lease lease;
    private volatile long lastWriteNs;
    private volatile long deadlineNs = Long.MAX_VALUE;
    private volatile boolean diverting;
    private volatile boolean nativeReady;
    private AudioTrack track;
    private AudioRecord mic;
    private Source otherSource;
    private Source micSource;
    private Thread micThread;
    private long writtenFrames;
    private int minTrackFrames;
    private int maxTrackFrames;
    private int lastUnderruns;
    private final Latency latency = new Latency();
    private final Fault fault = new Fault();

    private static native boolean nativeInstall();
    private static native int nativeWaitSignal();
    private static native void nativeArm(long deadline);
    private static native void nativeHeartbeat();
    private static native void nativeDisarm();
    private static native void nativeStopping();

    public static void main(String[] args) {
        int code = 1;
        PassThrough session = new PassThrough();
        try {
            if (args.length < 1 || args.length > 2) throw new IllegalArgumentException("Expected seconds [whatsappUid]");
            int seconds = Integer.parseInt(args[0]);
            if (seconds < 1 || seconds > MAX_SECONDS) throw new IllegalArgumentException("Seconds must be 1.." + MAX_SECONDS);
            if (Process.myUid() != SHELL_UID || Build.VERSION.SDK_INT < 34) {
                throw new IllegalArgumentException("Requires adb shell uid 2000 on Android 14+");
            }
            if (Looper.getMainLooper() == null) Looper.prepareMainLooper();
            Context context = ShellContext.create();
            int targetUid = args.length == 2 ? Integer.parseInt(args[1])
                    : context.getPackageManager().getApplicationInfo("com.whatsapp", 0).uid;
            if (targetUid < 10000 || targetUid == Process.myUid()) {
                throw new IllegalArgumentException("Target must be an app uid, different from the replay/shell uid");
            }
            // Prevent concurrent invocations from corrupting fixed output files or sharing diversion.
            try (RandomAccessFile lockFile = new RandomAccessFile(DIRECTORY + "pt.lock", "rw");
                 FileChannel channel = lockFile.getChannel(); FileLock lock = channel.tryLock()) {
                if (lock == null) throw new IllegalStateException("Another PassThrough session is running");
                session.run(context, seconds, targetUid);
            }
            code = session.status;
        } catch (IllegalArgumentException e) {
            session.stop("invalid-argument", 2); // Restoration always precedes diagnostics.
            System.err.println(e.getMessage());
            System.err.println("Usage: PassThrough <seconds:1..600> [whatsappUid]");
            code = 2;
        } catch (Throwable e) {
            session.stop("exception:" + e.getClass().getSimpleName(), 1);
            e.printStackTrace(System.err);
        } finally {
            session.stop("complete", 0);
            session.close();
            if (session.status != 0) code = session.status;
        }
        System.exit(code); // app_process Binder/Looper threads otherwise keep the process alive.
    }

    private void run(Context context, int seconds, int targetUid) throws Exception {
        installSafety(); // Fail before constructing/registering any policy if signals are unavailable.
        fault.validate();
        AudioManager manager = (AudioManager) context.getSystemService(Context.AUDIO_SERVICE);
        System.out.printf(Locale.ROOT, "pid=%d shell_uid=%d target_uid=%d sdk=%d mode=%d hard_limit_s=%d%n",
                Process.myPid(), Process.myUid(), targetUid, Build.VERSION.SDK_INT, manager.getMode(), seconds);
        System.out.println("feedback_guard=UID_MATCH replay_uid=" + SHELL_UID + " target_uid=" + targetUid);
        if (manager.getMode() != AudioManager.MODE_IN_COMMUNICATION) {
            System.out.println("NOTE mode is not MODE_IN_COMMUNICATION; replay follows current voice routing");
        }
        otherSource = new Source("other", new Wav(DIRECTORY + "pt-other.wav", 1));
        micSource = new Source("mic", new Wav(DIRECTORY + "pt-mic.wav", 1));
        // A native emergency exit must never leave mix files from an earlier session.
        try (Wav stereo = new Wav(DIRECTORY + "pt-mix.wav", 2);
             Wav mono = new Wav(DIRECTORY + "pt-mix-mono.wav", 1)) { /* empty valid headers */ }
        prepareTrack(context);
        prepareMic(context);
        // Start and validate both physical streams before the call can be diverted.
        track.play();
        if (track.getPlayState() != AudioTrack.PLAYSTATE_PLAYING) throw new IOException("AudioTrack failed to start");
        mic.startRecording();
        if (mic.getRecordingState() != AudioRecord.RECORDSTATE_RECORDING) throw new IOException("Mic failed to start");
        micSource.startNs = System.nanoTime();
        micThread = new Thread(() -> {
            try {
                Process.setThreadPriority(Process.THREAD_PRIORITY_AUDIO);
                short[] samples = new short[CHUNK];
                while (!stopping.get()) {
                    int n = mic.read(samples, 0, samples.length, AudioRecord.READ_NON_BLOCKING);
                    if (n < 0) throw new IOException("mic.read=" + n);
                    if (n == 0) { pause(); continue; }
                    micSource.accept(samples, n, mic);
                }
            } catch (Throwable e) {
                stop("mic-exception", 1);
                e.printStackTrace(System.err);
            }
        }, "pt-mic");
        micThread.start();
        Process.setThreadPriority(Process.THREAD_PRIORITY_AUDIO);
        deadlineNs = System.nanoTime() + seconds * 1_000_000_000L;
        startLease(context, targetUid, false);
        short[] samples = new short[CHUNK];
        long maxFrames = seconds * (long) RATE;
        long nextReport = System.nanoTime() + 1_000_000_000L;
        long nextTune = System.nanoTime() + 200_000_000L;
        long initialSquares = 0;
        long retryAt = System.nanoTime() + 200_000_000L;
        boolean retried = false;
        int second = 0;
        while (!stopping.get() && System.nanoTime() < deadlineNs && otherSource.frames < maxFrames) {
            fault.beforeRead(this);
            if (stopping.get()) break;
            if (!retried && initialSquares == 0 && System.nanoTime() >= retryAt) {
                // Retry even when UID-only produces NO frames. Keep the original 500 ms
                // watchdog deadline; a retry is not a successful replay write.
                restore();
                lease.releaseSink();
                if (stopping.get()) break;
                System.out.println("retry=UID_AND_VOICE reason=initial-silence (may be a silent caller)");
                startLease(context, targetUid, true);
                retried = true;
            }
            AudioRecord sink = lease.sink;
            int n = sink.read(samples, 0, (int) Math.min(samples.length, maxFrames - otherSource.frames), AudioRecord.READ_NON_BLOCKING);
            long readNs = System.nanoTime();
            if (n < 0) throw new IOException("sink.read=" + n);
            if (n == 0) { pause(); continue; }
            int offset = 0;
            while (offset < n && !stopping.get() && System.nanoTime() < deadlineNs) {
                int written = track.write(samples, offset, n - offset, AudioTrack.WRITE_NON_BLOCKING);
                long writeNs = System.nanoTime();
                if (written < 0) throw new IOException("track.write=" + written);
                if (written == 0) { pause(); continue; }
                offset += written;
                writtenFrames += written;
                lastWriteNs = writeNs; // Only actual successful writes feed either watchdog.
                nativeHeartbeat();
                latency.add(track, writtenFrames, readNs, writeNs, written);
            }
            if (stopping.get()) break;
            otherSource.accept(samples, n, sink); // Disk work is deliberately after replay.
            for (int i = 0; i < n; i++) initialSquares += (long) samples[i] * samples[i];
            long now = System.nanoTime();
            if (now >= nextTune) {
                tuneBuffer();
                nextTune = now + 200_000_000L;
            }
            if (now >= nextReport) {
                report(++second, manager);
                nextReport += 1_000_000_000L;
            }
        }
        stop("hard-time-limit", 0);
        joinMic();
        if (second < seconds) report(second + 1, manager);
        latency.report("total");
    }

    private void prepareTrack(Context context) throws Exception {
        AudioFormat format = format(AudioFormat.CHANNEL_OUT_MONO);
        int minBytes = AudioTrack.getMinBufferSize(RATE, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_16BIT);
        if (minBytes <= 0) throw new IOException("AudioTrack min buffer=" + minBytes);
        minTrackFrames = Math.max(CHUNK, (minBytes + 1) / 2);
        maxTrackFrames = Math.max(minTrackFrames, Math.min(RATE / 5, minTrackFrames * 4));
        AudioTrack.Builder builder = new AudioTrack.Builder().setAudioAttributes(new AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_VOICE_COMMUNICATION).setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                .setAllowedCapturePolicy(AudioAttributes.ALLOW_CAPTURE_BY_ALL).build())
                .setAudioFormat(format).setTransferMode(AudioTrack.MODE_STREAM)
                .setPerformanceMode(AudioTrack.PERFORMANCE_MODE_LOW_LATENCY).setBufferSizeInBytes(maxTrackFrames * 2);
        AudioTrack.Builder.class.getMethod("setContext", Context.class).invoke(builder, context);
        track = builder.build();
        if (track.getState() != AudioTrack.STATE_INITIALIZED) throw new IOException("AudioTrack not initialized");
        int actual = track.setBufferSizeInFrames(minTrackFrames);
        if (actual < 0) throw new IOException("setBufferSizeInFrames=" + actual);
        System.out.printf(Locale.ROOT, "track usage=VOICE_COMMUNICATION content=SPEECH requested_performance=LOW_LATENCY actual_performance=%d buffer_frames=%d capacity_frames=%d%n",
                track.getPerformanceMode(), actual, track.getBufferCapacityInFrames());
    }

    private void prepareMic(Context context) throws Exception {
        int minBytes = AudioRecord.getMinBufferSize(RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT);
        if (minBytes <= 0) throw new IOException("Mic min buffer=" + minBytes);
        AudioRecord.Builder builder = new AudioRecord.Builder().setAudioSource(MediaRecorder.AudioSource.VOICE_RECOGNITION)
                .setAudioFormat(format(AudioFormat.CHANNEL_IN_MONO)).setBufferSizeInBytes(Math.max(minBytes, CHUNK * 4));
        AudioRecord.Builder.class.getMethod("setContext", Context.class).invoke(builder, context);
        mic = builder.build();
        requireFormat(mic);
        System.out.println("mic source=VOICE_RECOGNITION(6) rate=48000 channels=1 pcm=16");
    }

    private void startLease(Context context, int targetUid, boolean voice) throws Exception {
        Lease next = new Lease(context, targetUid, voice);
        if (stopping.get()) return;
        lease = next; // Publish before registration so the safety threads can restore it.
        if (lastWriteNs == 0) lastWriteNs = System.nanoTime();
        diverting = true;
        nativeArm(deadlineNs);
        try {
            next.register(this);
            if (stopping.get()) { restore(); return; }
            System.out.println("policy_registered target_uid=" + targetUid + " replay_uid=" + SHELL_UID
                    + " rule=" + (voice ? "UID_AND_VOICE" : "UID") + " role=PLAYERS route=0x2 voiceCapture=true");
            if (fault.is("track-start")) throw new IOException("injected AudioTrack start failure");
            next.sink = next.createSink();
            next.sink.startRecording();
            if (next.sink.getRecordingState() != AudioRecord.RECORDSTATE_RECORDING) throw new IOException("Sink failed to start");
            if (otherSource.startNs == 0) otherSource.startNs = System.nanoTime();
            System.out.println("sink_started rate=48000 channels=1 pcm=16");
        } catch (Throwable e) {
            stop("policy-exception", 1);
            throw e;
        }
    }

    private void tuneBuffer() throws IOException {
        if (track.getPlayState() != AudioTrack.PLAYSTATE_PLAYING) throw new IOException("AudioTrack stopped unexpectedly");
        int underruns = track.getUnderrunCount();
        if (underruns > lastUnderruns) {
            int current = track.getBufferSizeInFrames();
            int wanted = Math.min(track.getBufferCapacityInFrames(), current + CHUNK);
            if (wanted > current) {
                int actual = track.setBufferSizeInFrames(wanted);
                if (actual < 0) throw new IOException("Cannot grow track buffer=" + actual);
                System.out.println("buffer_grow frames=" + actual + " underruns=" + underruns);
            } else if (underruns - lastUnderruns > 2) {
                throw new IOException("Playback remains unstable at maximum buffer");
            }
        }
        lastUnderruns = underruns;
    }

    private void report(int second, AudioManager manager) {
        System.out.printf(Locale.ROOT, "second=%d mic_rms=%.3f other_rms=%.3f mic_frames=%d other_frames=%d written_frames=%d route=%s mode=%d underruns=%d%n",
                second, micSource.takeRms(), otherSource.takeRms(), micSource.frames, otherSource.frames,
                writtenFrames, device(track.getRoutedDevice()), manager.getMode(), track.getUnderrunCount());
        latency.report("second-" + second);
    }

    private void installSafety() throws Exception {
        String abi = Build.SUPPORTED_ABIS[0];
        if (!("arm64-v8a".equals(abi) || "x86_64".equals(abi))) throw new IOException("Unsupported ABI=" + abi);
        // A private directory prevents another uid replacing the extracted executable.
        File directory = new File(DIRECTORY + "pt-native-" + Process.myPid());
        if (!directory.mkdir()) throw new IOException("Cannot create " + directory);
        android.system.Os.chmod(directory.getPath(), 0700);
        File library = new File(directory, "libptsignals.so");
        try (InputStream in = PassThrough.class.getResourceAsStream("/native/" + abi + "/libptsignals.so");
             FileOutputStream out = new FileOutputStream(library)) {
            if (in == null) throw new IOException("Embedded signal helper missing");
            byte[] buffer = new byte[8192];
            int n;
            while ((n = in.read(buffer)) >= 0) out.write(buffer, 0, n);
        }
        android.system.Os.chmod(library.getPath(), 0500);
        System.load(library.getPath());
        if (!library.delete() || !directory.delete()) throw new IOException("Cannot remove extracted signal helper");
        if (!nativeInstall()) throw new IOException("Cannot install native signal safety");
        nativeReady = true;
        Runtime.getRuntime().addShutdownHook(new Thread(() -> stop("shutdown-hook", 0), "pt-shutdown"));
        Thread signals = new Thread(() -> {
            int signal = nativeWaitSignal();
            stop("signal-" + signal, signal > 0 ? 128 + signal : 1);
        }, "pt-signals");
        signals.setDaemon(true);
        signals.start();
        Thread watchdog = new Thread(() -> {
            try {
                while (!stopping.get()) {
                    long now = System.nanoTime();
                    if (now >= deadlineNs) { stop("hard-time-limit", 0); break; }
                    if (diverting && now - lastWriteNs >= STALL_NS) {
                        stop("watchdog-no-write-500ms", 1);
                        break;
                    }
                    Thread.sleep(5);
                }
            } catch (Throwable e) {
                stop("watchdog-exception", 1);
            }
        }, "pt-watchdog");
        watchdog.setDaemon(true);
        watchdog.start();
    }

    /** No file I/O, track stop/release, thread join, or logging before unregistering. */
    private void stop(String reason, int code) {
        boolean first = stopping.compareAndSet(false, true);
        if (first) {
            stopReason = reason;
            status = code;
            if (nativeReady) nativeStopping();
        } else if (code != 0 && status == 0) status = code;
        restore();
        if (first) System.err.println("SAFETY stop=" + reason + " status=" + status);
    }

    private void restore() {
        Lease active = lease;
        if (active == null) return;
        try {
            if (active.restore()) {
                diverting = false;
                if (nativeReady) nativeDisarm();
            }
        } catch (Throwable e) {
            status = 1;
            System.err.println("SAFETY unregister failed; exiting for Binder death cleanup: " + e);
            Runtime.getRuntime().halt(1);
        }
    }

    private void joinMic() {
        if (micThread == null || micThread == Thread.currentThread()) return;
        try { micThread.join(200); } catch (InterruptedException e) { Thread.currentThread().interrupt(); }
    }

    private void close() {
        restore();
        joinMic();
        release(() -> { if (lease != null) lease.releaseSink(); });
        release(() -> { if (mic != null) mic.release(); });
        release(() -> { if (track != null) track.release(); });
        release(() -> { if (otherSource != null) otherSource.wav.close(); });
        release(() -> { if (micSource != null) micSource.wav.close(); });
        if (otherSource != null && micSource != null && (micThread == null || !micThread.isAlive())) {
            release(() -> mix(micSource, otherSource));
        }
        System.out.println("finished reason=" + stopReason + " status=" + status);
    }

    private void release(CheckedAction action) {
        try { action.run(); } catch (Throwable e) {
            stop("cleanup-exception", 1);
            System.err.println("Cleanup: " + e);
        }
    }

    private interface CheckedAction { void run() throws Exception; }
    private static void pause() throws InterruptedException { Thread.sleep(1); }
    static AudioFormat format(int mask) {
        return new AudioFormat.Builder().setSampleRate(RATE).setChannelMask(mask).setEncoding(AudioFormat.ENCODING_PCM_16BIT).build();
    }
    private static void requireFormat(AudioRecord record) throws IOException {
        if (record == null || record.getState() != AudioRecord.STATE_INITIALIZED || record.getSampleRate() != RATE
                || record.getChannelCount() != 1 || record.getAudioFormat() != AudioFormat.ENCODING_PCM_16BIT) {
            throw new IOException("AudioRecord is not initialized PCM16/48k/mono");
        }
    }
    static String device(AudioDeviceInfo info) {
        return info == null ? "unavailable" : "type:" + info.getType() + ",id:" + info.getId();
    }

    /** Owns only the policy. Binder restoration never takes an AudioRecord/AudioTrack lock. */
    static final class Lease {
        final Class<?> policyClass = Class.forName("android.media.audiopolicy.AudioPolicy");
        final Class<?> mixClass = Class.forName("android.media.audiopolicy.AudioMix");
        final Object policy;
        final Object mix;
        final Object service;
        final Object callback;
        final Method unregisterAsync;
        final Method unregisterSync;
        volatile boolean attempted;
        volatile boolean registering;
        volatile boolean restored;
        volatile AudioRecord sink;

        Lease(Context context, int uid, boolean voice) throws Exception { this(context, uid, voice, false); }

        // copy=true is only used by the separate emulator output observer, never by PassThrough.
        Lease(Context context, int uid, boolean voice, boolean copy) throws Exception {
            Class<?> ruleClass = Class.forName("android.media.audiopolicy.AudioMixingRule");
            Class<?> ruleBuilderClass = Class.forName("android.media.audiopolicy.AudioMixingRule$Builder");
            Object builder = ruleBuilderClass.getConstructor().newInstance();
            ruleBuilderClass.getMethod("setTargetMixRole", int.class).invoke(builder, ruleClass.getField("MIX_ROLE_PLAYERS").getInt(null));
            ruleBuilderClass.getMethod("voiceCommunicationCaptureAllowed", boolean.class).invoke(builder, true);
            Method add = ruleBuilderClass.getMethod("addMixRule", int.class, Object.class);
            add.invoke(builder, ruleClass.getField("RULE_MATCH_UID").getInt(null), uid);
            if (voice) add.invoke(builder, ruleClass.getField("RULE_MATCH_ATTRIBUTE_USAGE").getInt(null),
                    new AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_VOICE_COMMUNICATION).build());
            Object rule = ruleBuilderClass.getMethod("build").invoke(builder);
            // Assert the actual framework criteria, including the absence of any second UID.
            @SuppressWarnings("unchecked")
            java.util.List<Object> criteria = (java.util.List<Object>) ruleClass.getMethod("getCriteria").invoke(rule);
            int uidRules = 0;
            for (Object criterion : criteria) {
                Class<?> type = criterion.getClass();
                int flag = (int) type.getMethod("getRule").invoke(criterion);
                if (flag == ruleClass.getField("RULE_MATCH_UID").getInt(null)) {
                    if ((int) type.getMethod("getIntProp").invoke(criterion) != uid) throw new IOException("UID rule changed");
                    uidRules++;
                }
            }
            if (uidRules != 1 || criteria.size() != (voice ? 2 : 1)) throw new IOException("Unsafe mixing criteria");
            Class<?> mixBuilderClass = Class.forName("android.media.audiopolicy.AudioMix$Builder");
            Object mixBuilder = mixBuilderClass.getConstructor(ruleClass).newInstance(rule);
            mixBuilderClass.getMethod("setFormat", AudioFormat.class).invoke(mixBuilder, format(AudioFormat.CHANNEL_OUT_MONO));
            mixBuilderClass.getMethod("setRouteFlags", int.class).invoke(mixBuilder,
                    mixClass.getField(copy ? "ROUTE_FLAG_LOOP_BACK_RENDER" : "ROUTE_FLAG_LOOP_BACK").getInt(null));
            mix = mixBuilderClass.getMethod("build").invoke(mixBuilder);
            Class<?> policyBuilderClass = Class.forName("android.media.audiopolicy.AudioPolicy$Builder");
            Object policyBuilder = policyBuilderClass.getConstructor(Context.class).newInstance(context);
            policyBuilderClass.getMethod("addMix", mixClass).invoke(policyBuilder, mix);
            policy = policyBuilderClass.getMethod("build").invoke(policyBuilder);
            Method getService = AudioManager.class.getDeclaredMethod("getService");
            getService.setAccessible(true);
            service = getService.invoke(null);
            Method cb = policyClass.getDeclaredMethod("cb");
            cb.setAccessible(true);
            callback = cb.invoke(policy);
            Class<?> serviceClass = Class.forName("android.media.IAudioService");
            Class<?> callbackClass = Class.forName("android.media.audiopolicy.IAudioPolicyCallback");
            unregisterAsync = serviceClass.getMethod("unregisterAudioPolicyAsync", callbackClass);
            unregisterSync = serviceClass.getMethod("unregisterAudioPolicy", callbackClass);
        }

        void register(PassThrough owner) throws Exception {
            registering = true;
            attempted = true; // Registration may succeed server-side even if the reply throws.
            try {
                if (owner != null && owner.stopping.get()) return;
                Method register = AudioManager.class.getDeclaredMethod("registerAudioPolicyStatic", policyClass);
                register.setAccessible(true);
                int result = (int) register.invoke(null, policy);
                if (result != 0) throw new IOException("registerAudioPolicyStatic=" + result);
            } finally {
                registering = false;
                if (owner != null && owner.stopping.get()) {
                    restored = false; // Handle cancellation racing an in-flight registration reply.
                    owner.restore();
                }
            }
        }

        AudioRecord createSink() throws Exception {
            AudioRecord result = (AudioRecord) policyClass.getMethod("createAudioRecordSink", mixClass).invoke(policy, mix);
            sink = result; // Keep the resource reachable even when format validation throws.
            requireFormat(result);
            return result;
        }

        boolean restore() throws Exception {
            if (!attempted || (restored && !registering)) return !registering;
            // Issue the one-way request FIRST, then confirm removal synchronously. Unlike
            // AudioManager.unregisterAudioPolicy, this does not release captors before restoring.
            unregisterAsync.invoke(service, callback);
            unregisterSync.invoke(service, callback);
            restored = !registering;
            return restored;
        }

        void releaseSink() { if (sink != null) sink.release(); }
    }

    static final class Source {
        final String name;
        final Wav wav;
        volatile long frames;
        volatile long startNs;
        boolean timestampOrigin;
        long squares;
        long rmsFrames;
        final AudioTimestamp timestamp = new AudioTimestamp();
        Source(String name, Wav wav) { this.name = name; this.wav = wav; }
        void accept(short[] samples, int n, AudioRecord record) throws IOException {
            // Use the same MONOTONIC clock for both tracks and their eventual stereo alignment.
            if (!timestampOrigin && record.getTimestamp(timestamp, AudioTimestamp.TIMEBASE_MONOTONIC) == AudioRecord.SUCCESS
                    && timestamp.framePosition > 0) {
                startNs = timestamp.nanoTime - timestamp.framePosition * 1_000_000_000L / RATE;
                timestampOrigin = true;
            }
            wav.write(samples, n);
            synchronized (this) {
                for (int i = 0; i < n; i++) squares += (long) samples[i] * samples[i];
                rmsFrames += n;
                frames += n;
            }
        }
        synchronized double takeRms() {
            double result = rmsFrames == 0 ? 0 : Math.sqrt(squares / (double) rmsFrames);
            squares = 0;
            rmsFrames = 0;
            return result;
        }
    }

    static final class Latency {
        final AudioTimestamp timestamp = new AudioTimestamp();
        long samples;
        long timestampSamples;
        double handoffTotal;
        double handoffMax;
        double outputTotal;
        double total;
        double totalMax;
        void add(AudioTrack track, long framesWritten, long readNs, long writeNs, int frames) {
            double handoff = (writeNs - readNs) / 1e6;
            samples++;
            handoffTotal += handoff;
            handoffMax = Math.max(handoffMax, handoff);
            // Timestamp predicts when the midpoint of THIS write reaches the output.
            // Playback head alone cannot account for HAL/device presentation delay.
            if (track.getTimestamp(timestamp) && timestamp.nanoTime > 0) {
                double frame = framesWritten - frames / 2.0;
                double presentNs = timestamp.nanoTime + (frame - timestamp.framePosition) * 1e9 / RATE;
                double output = (presentNs - writeNs) / 1e6;
                if (output >= 0 && output < 2000 && Math.abs(writeNs - timestamp.nanoTime) < 2_000_000_000L) {
                    timestampSamples++;
                    outputTotal += output;
                    total += handoff + output;
                    totalMax = Math.max(totalMax, handoff + output);
                }
            }
        }
        void report(String period) {
            System.out.printf(Locale.ROOT, "latency period=%s handoff_avg_ms=%.3f handoff_max_ms=%.3f writes=%d timestamp_samples=%d",
                    period, samples == 0 ? 0 : handoffTotal / samples, handoffMax, samples, timestampSamples);
            if (timestampSamples == 0) System.out.println(" track_ms=unavailable estimated_total_ms=unavailable");
            else System.out.printf(Locale.ROOT, " track_avg_ms=%.3f estimated_total_avg_ms=%.3f estimated_total_max_ms=%.3f%n",
                    outputTotal / timestampSamples, total / timestampSamples, totalMax);
        }
    }

    static final class Wav implements AutoCloseable {
        final RandomAccessFile file;
        final String path;
        final int channels;
        long bytes;
        boolean closed;
        final byte[] pcm = new byte[CHUNK * 4];
        Wav(String path, int channels) throws IOException {
            this.path = path;
            this.channels = channels;
            file = new RandomAccessFile(path, "rw");
            try { file.setLength(0); header(); } catch (IOException e) { file.close(); throw e; }
        }
        void write(short[] samples, int count) throws IOException {
            for (int i = 0; i < count; i++) {
                pcm[i * 2] = (byte) samples[i];
                pcm[i * 2 + 1] = (byte) (samples[i] >> 8);
            }
            file.write(pcm, 0, count * 2);
            bytes += count * 2L;
            header(); // Every chunk leaves a readable partial WAV, even on native _exit.
        }
        void header() throws IOException {
            ByteBuffer header = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN);
            header.put("RIFF".getBytes(StandardCharsets.US_ASCII)).putInt((int) (36 + bytes));
            header.put("WAVEfmt ".getBytes(StandardCharsets.US_ASCII)).putInt(16);
            header.putShort((short) 1).putShort((short) channels).putInt(RATE).putInt(RATE * channels * 2);
            header.putShort((short) (channels * 2)).putShort((short) 16);
            header.put("data".getBytes(StandardCharsets.US_ASCII)).putInt((int) bytes);
            file.seek(0);
            file.write(header.array());
            file.seek(44 + bytes);
        }
        @Override public void close() throws IOException {
            if (closed) return;
            closed = true;
            try { header(); } finally { file.close(); }
        }
    }

    private static void mix(Source mic, Source other) throws IOException {
        long micStart = mic.frames == 0 ? other.startNs : mic.startNs;
        long otherStart = other.frames == 0 ? micStart : other.startNs;
        long origin = Math.min(micStart, otherStart);
        long micOffset = Math.max(0, Math.round((micStart - origin) * RATE / 1e9));
        long otherOffset = Math.max(0, Math.round((otherStart - origin) * RATE / 1e9));
        long frames = Math.max(micOffset + mic.frames, otherOffset + other.frames);
        if (frames > (MAX_SECONDS + 2L) * RATE) throw new IOException("Invalid capture clock alignment");
        try (RandomAccessFile left = new RandomAccessFile(mic.wav.path, "r");
             RandomAccessFile right = new RandomAccessFile(other.wav.path, "r");
             Wav stereo = new Wav(DIRECTORY + "pt-mix.wav", 2);
             Wav mono = new Wav(DIRECTORY + "pt-mix-mono.wav", 1)) {
            left.seek(44);
            right.seek(44);
            short[] pair = new short[CHUNK * 2];
            short[] combined = new short[CHUNK];
            for (long frame = 0; frame < frames; frame += CHUNK) {
                int count = (int) Math.min(CHUNK, frames - frame);
                for (int i = 0; i < count; i++) {
                    long at = frame + i;
                    short a = at >= micOffset && at < micOffset + mic.frames ? Short.reverseBytes(left.readShort()) : 0;
                    short b = at >= otherOffset && at < otherOffset + other.frames ? Short.reverseBytes(right.readShort()) : 0;
                    pair[i * 2] = a;
                    pair[i * 2 + 1] = b;
                    combined[i] = (short) (((int) a + b) / 2); // Equal gains, no clipping/overflow.
                }
                stereo.write(pair, count * 2);
                mono.write(combined, count);
            }
        }
        System.out.printf(Locale.ROOT, "outputs other=%s mic=%s stereo=%s mono=%s mic_offset_frames=%d other_offset_frames=%d mix_frames=%d alignment=%s/%s%n",
                other.wav.path, mic.wav.path, DIRECTORY + "pt-mix.wav", DIRECTORY + "pt-mix-mono.wav",
                micOffset, otherOffset, frames, mic.timestampOrigin ? "timestamp" : "start-call", other.timestampOrigin ? "timestamp" : "start-call");
    }

    /** Deterministic failure injection; impossible to enable on a physical device. */
    private static final class Fault {
        final String mode = System.getenv("PT_TEST_FAULT");
        boolean fired;
        void validate() throws Exception {
            if (mode == null) return;
            Class<?> props = Class.forName("android.os.SystemProperties");
            if (!"1".equals(props.getMethod("get", String.class).invoke(null, "ro.kernel.qemu"))) {
                throw new IllegalArgumentException("PT_TEST_FAULT is emulator-only");
            }
            if (!(is("stall") || is("exception") || is("track-start") || is("hard-limit"))) {
                throw new IllegalArgumentException("Unknown emulator test fault");
            }
        }
        boolean is(String value) { return value.equals(mode); }
        void beforeRead(PassThrough owner) throws Exception {
            if (fired) return;
            if (is("stall") || is("exception")) {
                fired = true;
                if (is("exception")) throw new IOException("injected capture exception");
                while (!owner.stopping.get()) Thread.sleep(5);
            } else if (is("hard-limit")) {
                // Keep main busy, but allow real replay writes until the watchdog's hard deadline.
                if (System.nanoTime() >= owner.deadlineNs - 50_000_000L) {
                    fired = true;
                    while (!owner.stopping.get()) Thread.sleep(1);
                }
            }
        }
    }

    /** Give framework recorders/tracks the real shell package and uid attribution. */
    static final class ShellContext extends ContextWrapper {
        private static final String PACKAGE = "com.android.shell";
        ShellContext(Context base) { super(base); }
        static Context create() throws Exception {
            Class<?> type = Class.forName("android.app.ActivityThread");
            Object thread = type.getMethod("currentActivityThread").invoke(null);
            if (thread == null) thread = type.getMethod("systemMain").invoke(null);
            Context system = (Context) type.getMethod("getSystemContext").invoke(thread);
            ShellContext context = new ShellContext(system.createPackageContext(PACKAGE, 0));
            Class<?> bind = Class.forName("android.app.ActivityThread$AppBindData");
            Constructor<?> constructor = bind.getDeclaredConstructor();
            constructor.setAccessible(true);
            Object bound = constructor.newInstance();
            set(bind, bound, "appInfo", context.getApplicationInfo());
            set(type, thread, "mBoundApplication", bound);
            set(type, thread, "mInitialApplication", Instrumentation.newApplication(Application.class, context));
            return context;
        }
        private static void set(Class<?> type, Object object, String name, Object value) throws Exception {
            Field field = type.getDeclaredField(name);
            field.setAccessible(true);
            field.set(object, value);
        }
        @Override public String getPackageName() { return PACKAGE; }
        @Override public String getOpPackageName() { return PACKAGE; }
        @Override public Context getApplicationContext() { return this; }
        @Override public int getDeviceId() { return 0; }
        @Override public AttributionSource getAttributionSource() {
            return new AttributionSource.Builder(SHELL_UID).setPackageName(PACKAGE).build();
        }
    }
}
