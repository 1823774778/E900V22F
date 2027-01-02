package cn.tide.tv;

import android.content.Context;
import android.speech.tts.TextToSpeech;

import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** No calls to the device's speech engine on the accessibility/key dispatch thread. */
final class SpeechOutput {
    private final Context app;
    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private TextToSpeech engine;
    private boolean initialized, available;
    private volatile boolean closed;
    private volatile int generation;
    private int pendingGeneration;
    private String pending;
    private Runnable missing;

    SpeechOutput(Context context) { app = context; }

    void say(String text, Runnable unavailable) {
        int request = ++generation;
        worker.execute(() -> {
            if (closed || generation != request) return;
            pendingGeneration = request;
            pending = text;
            missing = unavailable;
            if (engine == null) {
                try {
                    engine = new TextToSpeech(app, status -> {
                        try {
                            worker.execute(() -> initialized(status));
                        } catch (java.util.concurrent.RejectedExecutionException ended) {
                            // The window closed before the speech service connected.
                        }
                    });
                } catch (RuntimeException failed) {
                    initialized(TextToSpeech.ERROR);
                }
            } else if (initialized) deliver();
        });
    }

    private void initialized(int status) {
        if (closed) return;
        initialized = true;
        try {
            available = status == TextToSpeech.SUCCESS && engine != null && engine.setLanguage(Locale.CHINA) >= 0;
        } catch (RuntimeException failed) { available = false; }
        deliver();
    }

    private void deliver() {
        if (pending == null || pendingGeneration != generation || closed) return;
        try {
            if (!available || engine.speak(pending, TextToSpeech.QUEUE_FLUSH, null, "tide") == TextToSpeech.ERROR)
                missing.run();
        } catch (RuntimeException failed) {
            missing.run();
        } finally {
            pending = null;
            missing = null;
        }
    }

    void stop() {
        if (generation == 0 || closed) return;
        generation++;
        worker.execute(() -> {
            pending = null;
            missing = null;
            try { if (engine != null) engine.stop(); }
            catch (RuntimeException ignored) { }
        });
    }

    void close() {
        closed = true;
        if (generation == 0) { worker.shutdown(); return; }
        worker.execute(() -> {
            try { if (engine != null) engine.shutdown(); }
            catch (RuntimeException ignored) { }
            engine = null;
        });
        worker.shutdown();
    }
}
