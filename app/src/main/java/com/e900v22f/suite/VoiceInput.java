package com.e900v22f.suite;

import android.content.Context;
import android.content.res.AssetManager;
import android.media.AudioDeviceInfo;
import android.media.AudioFormat;
import android.media.AudioRecord;
import android.media.MediaRecorder;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.util.Log;

import org.json.JSONException;
import org.json.JSONObject;
import org.vosk.Model;
import org.vosk.Recognizer;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.Arrays;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import static com.e900v22f.suite.VoiceText.Mode;

/** Capture and inference overlap. Only the decoder worker owns native Vosk resources. */
final class VoiceInput {
    interface Listener {
        void onLevel(float level);
        void onPartial(String text);
        void onProcessing();
        void onResult(VoiceText.Result result);
        void onError(String hint);
    }

    private static final String TAG = "E900Voice";
    private static final int RATE = 16000;
    private static final ExecutorService AUDIO = Executors.newSingleThreadExecutor(r -> new Thread(r, "e900-mic"));
    private static final ExecutorService DECODER = Executors.newSingleThreadExecutor(r -> new Thread(r, "e900-vosk"));
    private final Handler main = new Handler(Looper.getMainLooper());
    private final Context context;
    private final Listener listener;
    private volatile int generation;
    private Session current;
    private Model chinese, spelling;

    VoiceInput(Context context, Listener listener) {
        this.context = context.getApplicationContext();
        this.listener = listener;
    }

    private final class Session {
        final int id = ++generation;
        final Mode mode;
        final short[] pcm;
        volatile boolean finish;
        boolean interrupted;
        int size;
        volatile boolean closed;
        String error;
        Session(Mode mode) {
            this.mode = mode;
            // Leave enough time to spell all 26 letters, including pauses between them.
            int seconds = mode == Mode.SPELL ? 30 : mode == Mode.CONTROL ? 9 : 15;
            pcm = new short[RATE * seconds];
        }
        synchronized void append(short[] samples, int n) {
            if (closed || generation != id) return;
            int count = Math.min(n, pcm.length - size);
            System.arraycopy(samples, 0, pcm, size, count);
            size += count;
            notifyAll();
        }
        synchronized void close(String reason) {
            closed = true;
            error = reason;
            notifyAll();
        }
        synchronized int available(int offset, int chunk) throws InterruptedException {
            while (generation == id && !closed && size - offset < chunk) wait();
            return Math.min(chunk, size - offset);
        }
    }

    void start(Mode mode) {
        cancel();
        Session session = new Session(mode);
        current = session;
        AUDIO.execute(() -> record(session));
        DECODER.execute(() -> recognize(session));
    }

    void finishUtterance() { if (current != null) current.finish = true; }

    void cancel() {
        generation++;
        if (current != null) current.close(null);
        current = null;
    }

    void release() {
        cancel();
        DECODER.execute(() -> {
            if (chinese != null) { chinese.close(); chinese = null; }
            if (spelling != null) { spelling.close(); spelling = null; }
        });
    }

    private void post(int id, Runnable action) {
        main.post(() -> { if (generation == id) action.run(); });
    }

    private Model model(boolean english, int id) throws IOException {
        Model existing = english ? spelling : chinese;
        if (existing != null) return existing;
        String lang = english ? "spell" : "cn";
        File dir = new File(context.getFilesDir(), "vosk-" + lang);
        File ready = new File(dir, english ? ".ready-spell-0.15-1" : ".ready-cn-0.22");
        if (!ready.isFile()) {
            copy(context.getAssets(), "model-" + lang, dir, id);
            if (id != generation) throw new IOException("cancelled");
            if (!ready.createNewFile()) throw new IOException("model marker");
        }
        try {
            Model loaded = new Model(dir.getAbsolutePath());
            if (english) spelling = loaded; else chinese = loaded;
            return loaded;
        } catch (IOException e) {
            if (!ready.delete()) Log.w(TAG, "Cannot reset model marker");
            throw e;
        }
    }

    private JSONObject decode(Session s, boolean english, String grammar, boolean live)
            throws IOException, JSONException, InterruptedException {
        Model model = model(english, s.id);
        if (generation != s.id) throw new InterruptedException();
        try (Recognizer recognizer = grammar == null ? new Recognizer(model, RATE) : new Recognizer(model, RATE, grammar)) {
            recognizer.setWords(true);
            short[] chunk = new short[RATE / 5];
            int offset = 0;
            while (generation == s.id) {
                int n = s.available(offset, chunk.length);
                if (n == 0 || generation != s.id) break;
                System.arraycopy(s.pcm, offset, chunk, 0, n);
                offset += n;
                // Keep all words through short pauses between letters. Capture controls the end.
                recognizer.acceptWaveForm(chunk, n);
                if (live && !s.closed) {
                    String raw = new JSONObject(recognizer.getPartialResult()).optString("partial");
                    String partial = VoiceText.format(s.mode, raw);
                    if (!partial.isEmpty()) post(s.id, () -> listener.onPartial(partial));
                }
            }
            if (generation != s.id) throw new InterruptedException();
            return new JSONObject(recognizer.getFinalResult());
        }
    }

    private VoiceText.Result refineInitials(Session s, JSONObject primary, VoiceText.Result result)
            throws IOException, JSONException, InterruptedException {
        VoiceText.Initials span = VoiceText.initials(primary, result);
        if (span == null || spelling == null) return result;
        int start = Math.max(0, (int)Math.round(span.start * RATE));
        int end = Math.min(s.size, (int)Math.round(span.end * RATE));
        if (start >= end) return result;
        try (Recognizer r = new Recognizer(spelling, RATE)) {
            r.setWords(true);
            short[] chunk = new short[RATE / 5];
            r.acceptWaveForm(chunk, chunk.length);
            for (int i = start; i < end; i += chunk.length) {
                if (s.id != generation) throw new InterruptedException();
                int count = Math.min(chunk.length, end - i);
                System.arraycopy(s.pcm, i, chunk, 0, count);
                r.acceptWaveForm(chunk, count);
            }
            Arrays.fill(chunk, (short)0);
            r.acceptWaveForm(chunk, chunk.length);
            r.acceptWaveForm(chunk, chunk.length);
            return span.refine(result, new JSONObject(r.getFinalResult()));
        }
    }

    private void recognize(Session s) {
        if (generation != s.id) return;
        try {
            // Wait for a working source before loading a model on devices without a microphone.
            if (s.available(0, 1) == 0) {
                if (generation == s.id) post(s.id, () -> listener.onError(s.error == null ? "没有收到音频" : s.error));
                return;
            }
            if (generation != s.id) return;
            JSONObject primary = decode(s, s.mode == Mode.SPELL, s.mode == Mode.DIGITS ? VoiceText.NUMBER_GRAMMAR : null, true);
            if (s.error != null) { post(s.id, () -> listener.onError(s.error)); return; }
            String raw = VoiceText.format(s.mode, primary.optString("text"));
            boolean command = s.mode == Mode.CONTROL && !VoiceCommand.blocked(raw);
            JSONObject other = null;
            if (s.mode == Mode.MIXED && VoiceText.likelyNumber(raw)) {
                JSONObject digits = decode(s, false, VoiceText.NUMBER_GRAMMAR, false);
                String value = VoiceText.number(digits.optString("text"));
                if (!value.isEmpty()) {
                    post(s.id, () -> listener.onResult(new VoiceText.Result(value, raw, s.interrupted)));
                    return;
                }
            }
            if (s.mode == Mode.MIXED || (command && VoiceCommand.parse(raw).action == VoiceCommand.Action.OPEN)) {
                if (VoiceText.needsSpelling(primary)) {
                    try { other = decode(s, true, null, false); }
                    catch (IOException unavailable) {
                        // Spelling is optional here. Keep the complete Mandarin result if it cannot load.
                        Log.w(TAG, "Spelling model unavailable");
                    }
                }
            } else if (command && VoiceText.retryAudio(raw)) {
                other = decode(s, false, VoiceText.AUDIO_GRAMMAR, false);
            }
            VoiceText.Result initial = VoiceText.result(s.mode, primary, other);
            VoiceText.Result result = s.mode == Mode.MIXED && other != null ? refineInitials(s, primary, initial) : initial;
            post(s.id, () -> listener.onResult(s.interrupted ? new VoiceText.Result(result.text, result.alternative, true) : result));
        } catch (InterruptedException cancelled) {
            // A cancelled or backgrounded session has no output.
        } catch (IOException | JSONException | LinkageError | RuntimeException e) {
            if (generation != s.id) return;
            s.finish = true;
            Log.w(TAG, "Offline decoder unavailable: " + e.getClass().getSimpleName());
            post(s.id, () -> listener.onError("离线识别不可用，请检查存储空间或重新安装设置应用"));
        } finally {
            synchronized (s) {
                s.closed = true;
                Arrays.fill(s.pcm, (short)0);
            }
        }
    }

    private void record(Session s) {
        String error = null;
        try {
            capture(s);
        } catch (SecurityException denied) {
            error = "请在应用权限中允许使用麦克风";
        } catch (RuntimeException unavailable) {
            error = s.size > 0 ? "音频中断，本次未执行，请重新说话" : "没有收到音频，请配对语音遥控器或连接麦克风";
        } finally {
            if (s.size > 0) post(s.id, listener::onProcessing);
            s.close(error);
        }
    }

    private void capture(Session s) {
        int channel = AudioFormat.CHANNEL_IN_MONO, format = AudioFormat.ENCODING_PCM_16BIT;
        int min = AudioRecord.getMinBufferSize(RATE, channel, format);
        if (min <= 0) throw new IllegalStateException("unsupported audio format");
        int[] sources = {MediaRecorder.AudioSource.VOICE_RECOGNITION, MediaRecorder.AudioSource.MIC};
        for (int source : sources) {
            if (generation != s.id || s.finish) return;
            AudioRecord mic = null;
            try {
                mic = new AudioRecord(source, RATE, channel, format, Math.max(min, RATE * 2));
                if (mic.getState() != AudioRecord.STATE_INITIALIZED) continue;
                mic.startRecording();
                if (mic.getRecordingState() != AudioRecord.RECORDSTATE_RECORDING) continue;
                Log.i(TAG, "capture source=" + source + " routed=" + routedName(mic));
                short[] pcm = new short[RATE / 20];
                long start = SystemClock.elapsedRealtime(), last = start;
                int voiced = 0, quiet = 0;
                int endpoint = s.mode == Mode.CONTROL ? RATE : RATE * 3 / 2;
                while (generation == s.id && !s.finish && s.size < s.pcm.length) {
                    int n = mic.read(pcm, 0, pcm.length, AudioRecord.READ_NON_BLOCKING);
                    long now = SystemClock.elapsedRealtime();
                    if (n < 0 || (n == 0 && now - last > 1800)) {
                        // Some Bluetooth remotes close the stream when their talk key is released.
                        if (s.size == 0) break;
                        if (voiced < RATE / 10) throw new IllegalStateException("read error");
                        s.interrupted = true;
                        break;
                    }
                    if (now - start >= 1000L * s.pcm.length / RATE) break;
                    if (n == 0) {
                        SystemClock.sleep(16);
                        continue;
                    }
                    last = now;
                    double sum = 0;
                    for (int i = 0; i < n; i++) sum += pcm[i] * (double)pcm[i];
                    if (s.size == 0 && sum == 0) {
                        if (now - start >= 2200) break;
                        SystemClock.sleep(8);
                        continue;
                    }
                    if (s.size == 0) s.append(new short[RATE / 5], RATE / 5);
                    double rms = Math.sqrt(sum / n);
                    float level = (float)Math.min(1, Math.log1p(rms / 80) / 4.5);
                    post(s.id, () -> listener.onLevel(level));
                    s.append(pcm, n);
                    if (rms > 110) { voiced += n; quiet = 0; } else quiet += n;
                    if (voiced >= RATE / 10 && quiet >= endpoint) break;
                }
                if (s.size > 0) {
                    // A command cut off by the time limit might be part of a longer sentence.
                    if (!s.finish && quiet < endpoint && generation == s.id) s.interrupted = true;
                    return;
                }
            } catch (SecurityException denied) {
                throw denied;
            } catch (RuntimeException e) {
                if (s.size != 0) throw e;
                Log.w(TAG, "Audio input failed for source " + source);
            } finally {
                if (mic != null) {
                    try {
                        if (mic.getRecordingState() == AudioRecord.RECORDSTATE_RECORDING) mic.stop();
                    } finally { mic.release(); }
                }
            }
        }
        throw new IllegalStateException("no audio input");
    }

    private String routedName(AudioRecord record) {
        try {
            AudioDeviceInfo device = record.getRoutedDevice();
            if (device == null) return "none";
            return Integer.toString(device.getType());
        } catch (RuntimeException e) {
            return "unknown";
        }
    }

    private void copy(AssetManager assets, String path, File dest, int id) throws IOException {
        if (generation != id) return;
        String[] files = assets.list(path);
        if (files != null && files.length > 0) {
            if (!dest.isDirectory() && !dest.mkdirs()) throw new IOException("model directory");
            for (String child : files) copy(assets, path + "/" + child, new File(dest, child), id);
        } else {
            try (InputStream in = assets.open(path); FileOutputStream out = new FileOutputStream(dest)) {
                byte[] buf = new byte[65536];
                int count;
                while (generation == id && (count = in.read(buf)) != -1) out.write(buf, 0, count);
            }
        }
    }
}
