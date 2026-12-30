package com.e900v22f.suite;

import android.content.Context;
import android.media.AudioAttributes;
import android.media.AudioFocusRequest;
import android.media.AudioFormat;
import android.media.AudioManager;
import android.media.AudioTrack;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;

import java.io.IOException;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.concurrent.Future;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;

/** A short-lived worker owns the dictionary, model and AudioTrack. No network speech service. */
final class Mandarin {
    private static final int RATE = 24000;
    private static final ThreadPoolExecutor WORK = new ThreadPoolExecutor(0, 1, 30, TimeUnit.SECONDS,
            new LinkedBlockingQueue<>(), r -> new Thread(null, r, "Mandarin speech", 4L << 20));
    private static final Handler UI = new Handler(Looper.getMainLooper());
    private static final AudioAttributes ATTR = new AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_ASSISTANT).setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build();
    private static native short[] render(ByteBuffer model, byte[] utf8);
    private final AudioManager manager;
    private final Context context;
    private volatile boolean stopped;
    private Future<?> worker;
    private AudioFocusRequest focus;
    private AudioTrack track;

    Mandarin(Context c) {
        context = c.getApplicationContext();
        manager = c.getSystemService(AudioManager.class);
    }

    static ByteBuffer model(Context c) throws IOException {
        System.loadLibrary("e900speech");
        try (InputStream stream = c.getAssets().open("speech/suqing.gguf")) {
            ByteBuffer buffer = ByteBuffer.allocateDirect(3102528);
            byte[] chunk = new byte[32768];
            int n;
            while ((n = stream.read(chunk)) != -1) buffer.put(chunk, 0, n);
            if (buffer.hasRemaining()) throw new IOException();
            buffer.rewind();
            return buffer;
        }
    }

    static short[] synthesize(ByteBuffer model, String text) throws IOException {
        short[] pcm = render(model, text.getBytes(StandardCharsets.UTF_8));
        if (pcm == null || pcm.length == 0) throw new IOException();
        return pcm;
    }

    interface Listener {
        void page(int index);
        void done(boolean success);
    }

    void read(List<VoiceFacts> pages, Listener listener) {
        if (manager == null) { listener.done(false); return; }
        focus = new AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK)
                .setAudioAttributes(ATTR).setOnAudioFocusChangeListener(change -> {
                    if (change < 0 && !stopped) { stop(); listener.done(false); }
                }, UI).build();
        try {
            if (manager.requestAudioFocus(focus) != AudioManager.AUDIOFOCUS_REQUEST_GRANTED) {
                stop(); listener.done(false); return;
            }
        } catch (RuntimeException unavailable) { stop(); listener.done(false); return; }
        worker = WORK.submit(() -> {
            boolean success = false;
            try {
                ByteBuffer weights = model(context);
                for (int i=0; i<pages.size() && !stopped; i++) {
                    final int index = i;
                    short[] pcm = synthesize(weights, pages.get(index).speech);
                    if (stopped) return;
                    UI.post(() -> { if (!stopped) listener.page(index); });
                    play(pcm);
                }
                success = true;
            } catch (IOException | RuntimeException | LinkageError unavailable) {
                // Text stays visible even if the speaker cannot start.
            } finally {
                boolean ok = success;
                UI.post(() -> { if (!stopped) { stop(); listener.done(ok); } });
            }
        });
    }

    private void play(short[] pcm) throws IOException {
        AudioFormat format = new AudioFormat.Builder().setSampleRate(RATE).setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                .setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build();
        AudioTrack audio = new AudioTrack.Builder().setAudioAttributes(ATTR).setAudioFormat(format)
                .setTransferMode(AudioTrack.MODE_STATIC).setBufferSizeInBytes(pcm.length*2).build();
        try {
            if (audio.write(pcm, 0, pcm.length) != pcm.length) throw new IOException();
            synchronized (this) {
                if (stopped) return;
                track = audio;
                audio.play();
            }
            long until = SystemClock.elapsedRealtime() + pcm.length*1000L/RATE + 1200;
            while (!stopped && audio.getPlaybackHeadPosition() < pcm.length
                    && audio.getPlayState() == AudioTrack.PLAYSTATE_PLAYING && SystemClock.elapsedRealtime() < until)
                SystemClock.sleep(35);
        } finally {
            synchronized (this) { track = null; audio.release(); }
        }
    }

    synchronized void stop() {
        stopped = true;
        if (worker != null) worker.cancel(true);
        try { if (track != null) track.pause(); } catch (RuntimeException ignored) { }
        try { if (focus != null) manager.abandonAudioFocusRequest(focus); } catch (RuntimeException ignored) { }
        focus = null;
    }
}
