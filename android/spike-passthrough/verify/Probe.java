import android.content.Context;
import android.media.AudioAttributes;
import android.media.AudioFormat;
import android.media.AudioRecord;
import android.media.AudioTrack;
import android.os.Looper;
import android.os.Process;
import java.util.Locale;

/** Emulator-only shell-uid 880 Hz distractor + independent copy observer of replay uid. */
public final class Probe {
    public static void main(String[] args) {
        PassThrough.Lease lease = null;
        AudioTrack distractor = null;
        PassThrough.Wav wav = null;
        int code = 1;
        try {
            Class<?> props = Class.forName("android.os.SystemProperties");
            if (Process.myUid() != 2000 || !"1".equals(props.getMethod("get", String.class).invoke(null, "ro.kernel.qemu"))) {
                throw new IllegalArgumentException("Emulator shell only");
            }
            Looper.prepareMainLooper();
            Context context = PassThrough.ShellContext.create();
            lease = new PassThrough.Lease(context, 2000, true, true);
            lease.register(null);
            AudioRecord sink = lease.createSink();
            sink.startRecording();
            short[] tone = new short[PassThrough.RATE];
            for (int i = 0; i < tone.length; i++) tone[i] = (short) (5000 * Math.sin(2 * Math.PI * 880 * i / tone.length));
            AudioTrack.Builder builder = new AudioTrack.Builder().setAudioAttributes(new AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_VOICE_COMMUNICATION).setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                    .setAllowedCapturePolicy(AudioAttributes.ALLOW_CAPTURE_BY_ALL).build())
                    .setAudioFormat(PassThrough.format(AudioFormat.CHANNEL_OUT_MONO)).setTransferMode(AudioTrack.MODE_STATIC)
                    .setBufferSizeInBytes(tone.length * 2);
            AudioTrack.Builder.class.getMethod("setContext", Context.class).invoke(builder, context);
            distractor = builder.build();
            distractor.write(tone, 0, tone.length);
            distractor.setLoopPoints(0, tone.length, -1);
            distractor.play();
            wav = new PassThrough.Wav("/data/local/tmp/pt-observed.wav", 1);
            short[] samples = new short[PassThrough.CHUNK];
            long deadline = System.nanoTime() + Integer.parseInt(args[0]) * 1_000_000_000L;
            long frames = 0;
            long reportAt = System.nanoTime();
            while (System.nanoTime() < deadline) {
                int n = sink.read(samples, 0, samples.length, AudioRecord.READ_NON_BLOCKING);
                if (n < 0) throw new IllegalStateException("Probe read=" + n);
                if (n == 0) { Thread.sleep(1); continue; }
                wav.write(samples, n);
                frames += n;
                if (System.nanoTime() >= reportAt) {
                    System.out.printf(Locale.ROOT, "probe frames=%d shell_route=%s%n", frames, PassThrough.device(distractor.getRoutedDevice()));
                    reportAt += 1_000_000_000L;
                }
            }
            code = 0;
        } catch (Throwable e) {
            e.printStackTrace();
        } finally {
            try { if (lease != null) lease.restore(); } catch (Exception e) { e.printStackTrace(); }
            if (lease != null) lease.releaseSink();
            if (distractor != null) distractor.release();
            try { if (wav != null) wav.close(); } catch (Exception e) { e.printStackTrace(); }
        }
        System.exit(code);
    }
}
