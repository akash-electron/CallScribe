package com.callscribe.voiptest;

import android.Manifest;
import android.app.*;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.media.*;
import android.os.IBinder;

public final class CallService extends Service {
    private volatile boolean running;
    private AudioManager audio;
    private Thread thread;
    @Override public int onStartCommand(Intent intent, int flags, int id) {
        if (intent != null && "stop".equals(intent.getAction())) { stopSelf(); return START_NOT_STICKY; }
        if (running) return START_NOT_STICKY;
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            stopSelf(); return START_NOT_STICKY;
        }
        NotificationManager manager = getSystemService(NotificationManager.class);
        manager.createNotificationChannel(new NotificationChannel("test-call", "Test call", NotificationManager.IMPORTANCE_LOW));
        startForeground(1, new Notification.Builder(this, "test-call").setSmallIcon(android.R.drawable.sym_call_incoming)
            .setContentTitle("VoIP call fixture").setCategory(Notification.CATEGORY_CALL).setOngoing(true).build());
        audio = getSystemService(AudioManager.class);
        audio.setMode(AudioManager.MODE_IN_COMMUNICATION);
        running = true;
        thread = new Thread(() -> {
            if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
                stopSelf(); return;
            }
            int count = 4800;
            AudioTrack track = new AudioTrack.Builder().setAudioAttributes(new AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_VOICE_COMMUNICATION).setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build())
                .setAudioFormat(new AudioFormat.Builder().setSampleRate(48000).setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                    .setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build()).setBufferSizeInBytes(count * 4).build();
            AudioRecord mic = new AudioRecord(MediaRecorder.AudioSource.VOICE_COMMUNICATION, 48000,
                AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT,
                Math.max(count * 2, AudioRecord.getMinBufferSize(48000, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)));
            short[] tone = new short[count]; short[] input = new short[count];
            for (int i = 0; i < count; i++) tone[i] = (short)(Math.sin(2 * Math.PI * 440 * i / 48000) * 6000);
            try { mic.startRecording(); track.play(); while (running) { track.write(tone, 0, count); mic.read(input, 0, count); } }
            finally { track.stop(); track.release(); mic.stop(); mic.release(); }
        }, "voip-test-audio");
        thread.start();
        return START_NOT_STICKY;
    }
    @Override public void onDestroy() {
        running = false;
        if (audio != null) audio.setMode(AudioManager.MODE_NORMAL);
        super.onDestroy();
    }
    @Override public IBinder onBind(Intent intent) { return null; }
}
