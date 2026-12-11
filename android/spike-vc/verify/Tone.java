import android.content.Context;
import android.media.AudioAttributes;
import android.media.AudioDeviceInfo;
import android.media.AudioFormat;
import android.media.AudioTrack;

import java.lang.reflect.Method;

/** Emulator-only synthetic player for testing media/voice/signalling usage matching. */
public final class Tone {
    public static void main(String[] args) {
        try {
            play(args);
            System.exit(0);
        } catch (Exception e) {
            e.printStackTrace(System.err);
            System.exit(1);
        }
    }

    private static void play(String[] args) throws Exception {
        if (android.os.Process.myUid() != 2000) {
            throw new IllegalStateException("Run as shell");
        }
        android.os.Looper.prepareMainLooper();
        Method create = Class.forName("VcSpike$ShellContext").getDeclaredMethod("create");
        create.setAccessible(true);
        Context context = (Context) create.invoke(null);
        int usage = Integer.parseInt(args[1]);
        int rate = 48000;
        short[] pcm = new short[rate];
        for (int i = 0; i < pcm.length; i++) {
            pcm[i] = (short) (12000 * Math.sin(2 * Math.PI * 440 * i / rate));
        }
        AudioTrack.Builder builder = new AudioTrack.Builder()
                .setAudioAttributes(new AudioAttributes.Builder().setUsage(usage)
                        .setContentType(usage == 1 ? AudioAttributes.CONTENT_TYPE_MUSIC
                                : AudioAttributes.CONTENT_TYPE_SPEECH)
                        .setAllowedCapturePolicy(AudioAttributes.ALLOW_CAPTURE_BY_ALL).build())
                .setAudioFormat(new AudioFormat.Builder().setSampleRate(rate)
                        .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                        .setEncoding(AudioFormat.ENCODING_PCM_16BIT).build())
                .setTransferMode(AudioTrack.MODE_STATIC).setBufferSizeInBytes(pcm.length * 2);
        AudioTrack.Builder.class.getMethod("setContext", Context.class).invoke(builder, context);
        AudioTrack track = builder.build();
        try {
            if (track.write(pcm, 0, pcm.length) != pcm.length
                    || track.setLoopPoints(0, pcm.length, -1) != 0) {
                throw new IllegalStateException("Could not initialize looping tone");
            }
            track.play();
            for (int second = 0; second < Integer.parseInt(args[0]); second++) {
                Thread.sleep(1000);
                AudioDeviceInfo device = track.getRoutedDevice();
                if (device == null || device.getType() != AudioDeviceInfo.TYPE_BUILTIN_SPEAKER) {
                    throw new IllegalStateException("Tone no longer routed to speaker: " + device);
                }
                System.out.println("tone usage=" + usage + " second=" + (second + 1)
                        + " route=BUILTIN_SPEAKER head=" + track.getPlaybackHeadPosition());
            }
        } finally {
            track.release();
        }
    }
}
