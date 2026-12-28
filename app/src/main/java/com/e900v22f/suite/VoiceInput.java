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
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** A push-to-talk session. Only the serial audio worker touches native resources. */
final class VoiceInput {
    interface Listener {
        void onLevel(float level);
        void onPartial(String text);
        void onResult(String text);
        void onError(String hint);
    }

    private static final String TAG = "E900Voice";
    private static final int RATE = 16000;
    private static final ExecutorService AUDIO = Executors.newSingleThreadExecutor(r -> new Thread(r, "e900-voice"));
    private final Handler main = new Handler(Looper.getMainLooper());
    private final Context context;
    private final Listener listener;
    private volatile int generation;
    private Model model;

    VoiceInput(Context context, Listener listener) {
        this.context = context.getApplicationContext();
        this.listener = listener;
    }

    void start() {
        int id = ++generation;
        AUDIO.execute(() -> recognize(id));
    }

    void cancel() { generation++; }

    void release() {
        cancel();
        AUDIO.execute(() -> {
            if (model != null) {
                model.close();
                model = null;
            }
        });
    }

    private void post(int id, Runnable action) {
        main.post(() -> { if (generation == id) action.run(); });
    }

    private void recognize(int id) {
        if (id != generation) return;
        try {
            if (model == null) {
                File dir = new File(context.getFilesDir(), "vosk-cn");
                File ready = new File(dir, ".ready-cn-0.22");
                if (!ready.isFile()) {
                    copy(context.getAssets(), "model-cn", dir, id);
                    if (id != generation) return;
                    if (!ready.createNewFile()) throw new IOException("model marker");
                }
                try {
                    model = new Model(dir.getAbsolutePath());
                } catch (IOException e) {
                    if (!ready.delete()) Log.w(TAG, "Cannot reset model marker");
                    throw e;
                }
            }
            if (id != generation) return;
            String result;
            try (Recognizer recognizer = new Recognizer(model, RATE)) {
                if (id != generation) return;
                result = capture(id, recognizer);
            }
            // Deliver a final utterance only after the microphone has been released.
            if (id == generation) post(id, () -> listener.onResult(result));
        } catch (SecurityException e) {
            post(id, () -> listener.onError("请在应用权限中允许使用麦克风"));
        } catch (IOException | JSONException | LinkageError e) {
            Log.e(TAG, "Offline recognizer unavailable", e);
            post(id, () -> listener.onError("离线识别不可用，请检查存储空间或固件"));
        } catch (RuntimeException e) {
            Log.w(TAG, "Audio input unavailable", e);
            post(id, () -> listener.onError("没有收到音频，请配对语音遥控器或连接麦克风"));
        }
    }

    private String capture(int id, Recognizer recognizer) throws JSONException {
        int channel = AudioFormat.CHANNEL_IN_MONO, format = AudioFormat.ENCODING_PCM_16BIT;
        int min = AudioRecord.getMinBufferSize(RATE, channel, format);
        if (min <= 0) throw new IllegalStateException("unsupported audio format");
        // VOICE_RECOGNITION is the source the HBG/amlaudio HAL routes to the
        // remote-control microphone. MIC is only a fallback for devices whose
        // HAL does not expose that route.
        int[] sources = {MediaRecorder.AudioSource.VOICE_RECOGNITION, MediaRecorder.AudioSource.MIC};
        long start = SystemClock.elapsedRealtime();
        IllegalStateException last = null;
        for (int source : sources) {
            if (generation != id) return "";
            AudioRecord mic = null;
            try {
                mic = new AudioRecord(source, RATE, channel, format, Math.max(min, RATE * 2));
                if (mic.getState() != AudioRecord.STATE_INITIALIZED) {
                    last = new IllegalStateException("no input for source " + source);
                    Log.w(TAG, "AudioRecord not initialized, source=" + source);
                    continue;
                }
                mic.startRecording();
                if (mic.getRecordingState() != AudioRecord.RECORDSTATE_RECORDING) {
                    last = new IllegalStateException("busy for source " + source);
                    Log.w(TAG, "AudioRecord busy, source=" + source);
                    continue;
                }
                Log.i(TAG, "capture source=" + source + " routed=" + routedName(mic));
                boolean gotAudio = false;
                long routeStart = SystemClock.elapsedRealtime();
                short[] pcm = new short[RATE / 20];
                long lastAudio = SystemClock.elapsedRealtime(), lastText = lastAudio;
                while (generation == id && SystemClock.elapsedRealtime() - start < 9000) {
                    int n = mic.read(pcm, 0, pcm.length, AudioRecord.READ_NON_BLOCKING);
                    long now = SystemClock.elapsedRealtime();
                    if (n < 0) throw new IllegalStateException("read error " + n + " source " + source);
                    if (n == 0) {
                        if (now - lastAudio > 1800) break;
                        SystemClock.sleep(20);
                        continue;
                    }
                    lastAudio = now;
                    double sum = 0;
                    for (int i = 0; i < n; i++) sum += pcm[i] * (double) pcm[i];
                    // Several remote HALs return full buffers of zeroes before a voice link exists.
                    if (!gotAudio && sum == 0) {
                        if (now - routeStart >= 2200) break;
                        SystemClock.sleep(8);
                        continue;
                    }
                    gotAudio = true;
                    float level = (float) Math.min(1, Math.log1p(Math.sqrt(sum / n) / 80) / 4.5);
                    post(id, () -> listener.onLevel(level));
                    if (recognizer.acceptWaveForm(pcm, n)) {
                        String text = new JSONObject(recognizer.getResult()).optString("text");
                        if (!text.trim().isEmpty()) return text;
                    } else if (now - lastText >= 180) {
                        lastText = now;
                        String partial = new JSONObject(recognizer.getPartialResult()).optString("partial");
                        if (!partial.isEmpty()) post(id, () -> listener.onPartial(partial));
                    }
                }
                if (gotAudio) {
                    if (generation != id) return "";
                    return new JSONObject(recognizer.getFinalResult()).optString("text");
                }
                last = new IllegalStateException("no audio data for source " + source);
                Log.w(TAG, "No audio data, source=" + source + " routed=" + routedName(mic));
            } catch (RuntimeException e) {
                last = new IllegalStateException("audio source " + source + " failed", e);
                Log.w(TAG, "Audio input failed, source=" + source, e);
            } finally {
                if (mic != null) {
                    try {
                        if (mic.getRecordingState() == AudioRecord.RECORDSTATE_RECORDING) mic.stop();
                    } finally { mic.release(); }
                }
            }
        }
        throw last != null ? last : new IllegalStateException("no input");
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
