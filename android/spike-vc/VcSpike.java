import android.app.Application;
import android.app.Instrumentation;
import android.content.AttributionSource;
import android.content.Context;
import android.content.ContextWrapper;
import android.media.AudioAttributes;
import android.media.AudioFormat;
import android.media.AudioManager;
import android.media.AudioRecord;
import android.os.Build;
import android.os.Looper;
import android.os.Process;
import android.os.SystemClock;

import java.io.IOException;
import java.io.RandomAccessFile;
import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.util.Locale;
import java.util.Set;
import java.util.TreeSet;

/** Shell-only experiment. Always copies playback using LOOP_BACK_RENDER. */
public final class VcSpike implements AutoCloseable {
    private static final int RATE = 48000;
    private static final int SHELL_UID = 2000;
    private static final String PACKAGE = "com.android.shell";
    private final Class<?> policyClass = Class.forName("android.media.audiopolicy.AudioPolicy");
    private Object policy;
    private boolean registered;
    private AudioRecord recorder;
    private RandomAccessFile wav;
    private long dataBytes;
    private boolean closed;

    private VcSpike() throws ClassNotFoundException { }

    public static void main(String[] args) {
        int status = 0;
        try {
            if (args.length != 2 || !("a".equals(args[1]) || "b".equals(args[1]))) {
                throw new IllegalArgumentException("Expected seconds and variant a or b");
            }
            int seconds = Integer.parseInt(args[0]);
            if (seconds < 1 || seconds > (0xffffffffL - 36) / (RATE * 2L)) {
                throw new IllegalArgumentException("Seconds must be positive and fit a RIFF/WAV file");
            }
            if (Process.myUid() != SHELL_UID || Build.VERSION.SDK_INT < 34) {
                throw new IllegalStateException("Run as adb shell uid 2000 on Android 14+");
            }
            if (Looper.getMainLooper() == null) {
                Looper.prepareMainLooper();
            }
            try (VcSpike spike = new VcSpike()) {
                spike.capture(seconds, args[1]);
            }
        } catch (IllegalArgumentException e) {
            System.err.println(e.getMessage());
            System.err.println("Usage: VcSpike <seconds> <a|b>");
            status = 2;
        } catch (Exception e) {
            e.printStackTrace(System.err);
            status = 1;
        }
        // Framework Binder threads may otherwise keep this command alive.
        System.exit(status);
    }

    private void createSink(Context context, String variant) throws Exception {
        Class<?> ruleClass = Class.forName("android.media.audiopolicy.AudioMixingRule");
        Class<?> ruleBuilderClass = Class.forName("android.media.audiopolicy.AudioMixingRule$Builder");
        Object ruleBuilder = ruleBuilderClass.getConstructor().newInstance();
        ruleBuilderClass.getMethod("setTargetMixRole", int.class).invoke(ruleBuilder,
                ruleClass.getField("MIX_ROLE_PLAYERS").getInt(null));
        ruleBuilderClass.getMethod("voiceCommunicationCaptureAllowed", boolean.class)
                .invoke(ruleBuilder, true);

        Set<Integer> usages = new TreeSet<>();
        usages.add(AudioAttributes.USAGE_VOICE_COMMUNICATION);
        if ("b".equals(variant)) {
            // Include every usage exposed by the running framework, including signalling,
            // deprecated notification usages, virtual source and privileged system usages.
            for (Field field : AudioAttributes.class.getFields()) {
                if (field.getName().startsWith("USAGE_") && field.getType() == int.class) {
                    usages.add(field.getInt(null));
                }
            }
        }
        Method isSystemUsage = AudioAttributes.class.getMethod("isSystemUsage", int.class);
        Method setSystemUsage = AudioAttributes.Builder.class.getMethod("setSystemUsage", int.class);
        Method addRule = ruleBuilderClass.getMethod("addMixRule", int.class, Object.class);
        int matchUsage = ruleClass.getField("RULE_MATCH_ATTRIBUTE_USAGE").getInt(null);
        for (int usage : usages) {
            AudioAttributes.Builder attributes = new AudioAttributes.Builder();
            if ((boolean) isSystemUsage.invoke(null, usage)) {
                setSystemUsage.invoke(attributes, usage);
            } else {
                attributes.setUsage(usage);
            }
            addRule.invoke(ruleBuilder, matchUsage, attributes.build());
        }
        Object rule = ruleBuilderClass.getMethod("build").invoke(ruleBuilder);

        AudioFormat format = new AudioFormat.Builder().setSampleRate(RATE)
                .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                .setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build();
        Class<?> mixClass = Class.forName("android.media.audiopolicy.AudioMix");
        Class<?> mixBuilderClass = Class.forName("android.media.audiopolicy.AudioMix$Builder");
        Object mixBuilder = mixBuilderClass.getConstructor(ruleClass).newInstance(rule);
        mixBuilderClass.getMethod("setFormat", AudioFormat.class).invoke(mixBuilder, format);
        int route = mixClass.getField("ROUTE_FLAG_LOOP_BACK_RENDER").getInt(null);
        mixBuilderClass.getMethod("setRouteFlags", int.class).invoke(mixBuilder, route);
        Object mix = mixBuilderClass.getMethod("build").invoke(mixBuilder);

        Class<?> builderClass = Class.forName("android.media.audiopolicy.AudioPolicy$Builder");
        Object builder = builderClass.getConstructor(Context.class).newInstance(context);
        builderClass.getMethod("addMix", mixClass).invoke(builder, mix);
        policy = builderClass.getMethod("build").invoke(builder);
        Method register = AudioManager.class.getDeclaredMethod("registerAudioPolicyStatic", policyClass);
        register.setAccessible(true);
        int result = (int) register.invoke(null, policy);
        if (result != 0) {
            throw new IllegalStateException("registerAudioPolicyStatic returned " + result);
        }
        registered = true;
        System.out.printf(Locale.ROOT,
                "uid=%d package=%s sdk=%d variant=%s usages=%s route=0x%x voiceCapture=true%n",
                Process.myUid(), context.getOpPackageName(), Build.VERSION.SDK_INT, variant, usages, route);
        recorder = (AudioRecord) policyClass.getMethod("createAudioRecordSink", mixClass).invoke(policy, mix);
        if (recorder == null || recorder.getState() != AudioRecord.STATE_INITIALIZED) {
            throw new IllegalStateException("AudioPolicy could not create an initialized AudioRecord sink");
        }
        if (recorder.getSampleRate() != RATE || recorder.getChannelCount() != 1
                || recorder.getAudioFormat() != AudioFormat.ENCODING_PCM_16BIT) {
            throw new IllegalStateException("Sink format is not PCM16 / 48000 Hz / mono");
        }
    }

    private void capture(int seconds, String variant) throws Exception {
        createSink(ShellContext.create(), variant);
        String output = "/data/local/tmp/vcspike-" + variant + ".wav";
        wav = new RandomAccessFile(output, "rw");
        wav.setLength(0);
        writeHeader();
        recorder.startRecording();
        if (recorder.getRecordingState() != AudioRecord.RECORDSTATE_RECORDING) {
            throw new IllegalStateException("AudioRecord did not start recording");
        }
        short[] samples = new short[RATE / 10];
        byte[] bytes = new byte[samples.length * 2];
        long remaining = seconds * (long) RATE;
        long deadline = SystemClock.elapsedRealtime() + seconds * 1000L + 5000;
        long squares = 0;
        int inSecond = 0;
        int second = 0;
        while (remaining > 0) {
            if (SystemClock.elapsedRealtime() > deadline) {
                throw new IOException("Timed out waiting for PCM from AudioRecord");
            }
            int count = recorder.read(samples, 0,
                    (int) Math.min(Math.min(samples.length, RATE - inSecond), remaining),
                    AudioRecord.READ_NON_BLOCKING);
            if (count < 0) {
                throw new IOException("AudioRecord.read returned " + count);
            }
            if (count == 0) {
                Thread.sleep(10);
                continue;
            }
            for (int i = 0; i < count; i++) {
                int value = samples[i];
                bytes[i * 2] = (byte) value;
                bytes[i * 2 + 1] = (byte) (value >> 8);
                squares += (long) value * value;
            }
            wav.write(bytes, 0, count * 2);
            dataBytes += count * 2L;
            // app_process may terminate on SIGINT/SIGTERM without running Java hooks.
            writeHeader();
            remaining -= count;
            inSecond += count;
            if (inSecond == RATE) {
                double rms = Math.sqrt(squares / (double) RATE);
                System.out.printf(Locale.ROOT, "second=%d rms=%.3f rms_fs=%.6f dBFS=%.2f%n",
                        ++second, rms, rms / 32768.0, 20 * Math.log10(rms / 32768.0));
                inSecond = 0;
                squares = 0;
            }
        }
        close();
        System.out.printf(Locale.ROOT, "Saved %s: %d PCM bytes (%.3f seconds)%n",
                output, dataBytes, dataBytes / (RATE * 2.0));
    }

    private void writeHeader() throws IOException {
        ByteBuffer header = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN);
        header.put("RIFF".getBytes(StandardCharsets.US_ASCII)).putInt((int) (36 + dataBytes));
        header.put("WAVEfmt ".getBytes(StandardCharsets.US_ASCII)).putInt(16);
        header.putShort((short) 1).putShort((short) 1).putInt(RATE).putInt(RATE * 2);
        header.putShort((short) 2).putShort((short) 16);
        header.put("data".getBytes(StandardCharsets.US_ASCII)).putInt((int) dataBytes);
        wav.seek(0);
        wav.write(header.array());
        wav.seek(44 + dataBytes);
    }

    @Override
    public void close() throws Exception {
        if (closed) {
            return;
        }
        closed = true;
        try {
            if (recorder != null) {
                recorder.release();
            }
        } finally {
            try {
                if (registered) {
                    Method unregister = AudioManager.class.getDeclaredMethod(
                            "unregisterAudioPolicyAsyncStatic", policyClass);
                    unregister.setAccessible(true);
                    unregister.invoke(null, policy);
                }
            } finally {
                if (wav != null) {
                    try {
                        writeHeader();
                    } finally {
                        wav.close();
                    }
                }
            }
        }
    }

    /** Give AudioPolicy and AudioRecord the real shell package and uid attribution. */
    private static final class ShellContext extends ContextWrapper {
        ShellContext(Context base) { super(base); }

        static Context create() throws Exception {
            Class<?> threadClass = Class.forName("android.app.ActivityThread");
            Object thread = threadClass.getMethod("currentActivityThread").invoke(null);
            if (thread == null) {
                thread = threadClass.getMethod("systemMain").invoke(null);
            }
            Context system = (Context) threadClass.getMethod("getSystemContext").invoke(thread);
            ShellContext context = new ShellContext(system.createPackageContext(PACKAGE, 0));
            Class<?> bindClass = Class.forName("android.app.ActivityThread$AppBindData");
            Constructor<?> constructor = bindClass.getDeclaredConstructor();
            constructor.setAccessible(true);
            Object bound = constructor.newInstance();
            setField(bindClass, bound, "appInfo", context.getApplicationInfo());
            setField(threadClass, thread, "mBoundApplication", bound);
            setField(threadClass, thread, "mInitialApplication",
                    Instrumentation.newApplication(Application.class, context));
            return context;
        }

        private static void setField(Class<?> type, Object target, String name, Object value) throws Exception {
            Field field = type.getDeclaredField(name);
            field.setAccessible(true);
            field.set(target, value);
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
