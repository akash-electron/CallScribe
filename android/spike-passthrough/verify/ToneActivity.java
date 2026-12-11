package dev.callscribe.passthrough.tone;

import android.app.Activity;
import android.media.AudioAttributes;
import android.media.AudioDeviceInfo;
import android.media.AudioFormat;
import android.media.AudioManager;
import android.media.AudioTrack;
import android.os.Bundle;
import android.util.Log;
import android.widget.TextView;

/** A different, real app uid. Foreground activity owns/restores communication mode. */
public final class ToneActivity extends Activity {
    private volatile boolean active;
    private Thread worker;
    private AudioManager audio;
    private int previousMode;

    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        TextView text = new TextView(this);
        text.setText("PassThrough emulator verification: 440 Hz target tone");
        setContentView(text);
        // The verification runner additionally checks ro.kernel.qemu before installation.
        if (!(android.os.Build.MODEL.contains("sdk_gphone") || android.os.Build.MODEL.contains("Emulator"))) {
            finish();
            return;
        }
        audio = (AudioManager) getSystemService(AUDIO_SERVICE);
        previousMode = audio.getMode();
        audio.setMode(AudioManager.MODE_IN_COMMUNICATION);
        active = true;
        worker = new Thread(this::play, "pt-target-tone");
        worker.start();
    }

    private void play() {
        AudioTrack track = null;
        try {
            int rate = 48000;
            short[] samples = new short[rate];
            for (int i = 0; i < rate; i++) samples[i] = (short) (12000 * Math.sin(2 * Math.PI * 440 * i / rate));
            track = new AudioTrack.Builder().setAudioAttributes(new AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_VOICE_COMMUNICATION).setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                    .setAllowedCapturePolicy(AudioAttributes.ALLOW_CAPTURE_BY_ALL).build())
                    .setAudioFormat(new AudioFormat.Builder().setSampleRate(rate).setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                            .setEncoding(AudioFormat.ENCODING_PCM_16BIT).build())
                    .setTransferMode(AudioTrack.MODE_STATIC).setBufferSizeInBytes(rate * 2).build();
            if (track.write(samples, 0, rate) != rate || track.setLoopPoints(0, rate, -1) != 0) throw new IllegalStateException("Tone init failed");
            track.play();
            long end = android.os.SystemClock.elapsedRealtime() + 180_000;
            while (active && android.os.SystemClock.elapsedRealtime() < end) {
                AudioDeviceInfo device = track.getRoutedDevice();
                Log.i("PTTone", "uid=" + android.os.Process.myUid() + " device=" + (device == null ? -1 : device.getType())
                        + " id=" + (device == null ? -1 : device.getId()) + " head=" + track.getPlaybackHeadPosition()
                        + " mode=" + audio.getMode());
                Thread.sleep(200);
            }
        } catch (Exception e) {
            Log.e("PTTone", "Tone failed", e);
        } finally {
            if (track != null) track.release();
            audio.setMode(previousMode);
        }
    }

    @Override public void onDestroy() {
        active = false;
        if (audio != null) audio.setMode(previousMode);
        super.onDestroy();
    }
}
