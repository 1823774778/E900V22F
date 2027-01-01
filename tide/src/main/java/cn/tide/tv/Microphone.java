package cn.tide.tv;

import android.content.Context;
import android.media.AudioDeviceInfo;
import android.media.AudioFormat;
import android.media.AudioManager;
import android.media.AudioRecord;
import android.media.MediaRecorder;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;

import org.json.JSONObject;
import org.vosk.Model;
import org.vosk.Recognizer;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** A single foreground utterance. Audio never leaves the recognizer. */
final class Microphone {
    interface Listener {
        void listening(String device);
        void partial(String text, float intensity);
        void finished(String words, String error);
    }

    private static final int RATE = 16000;
    private static final ExecutorService AUDIO = Executors.newSingleThreadExecutor();
    // All access, including eviction, is serialized with recognition.
    private static Model cached;
    private static final Handler timer = new Handler(Looper.getMainLooper());
    private static final Runnable evict = () -> AUDIO.execute(() -> {
        if (cached != null) cached.close();
        cached = null;
    });

    private static Model model(Context app) throws Exception {
        timer.removeCallbacks(evict);
        if (cached == null) cached = new Model(SpeechFiles.SPEECH.file(app).getAbsolutePath());
        return cached;
    }

    static void warm(Context context) {
        Context app = context.getApplicationContext();
        AUDIO.execute(() -> {
            if (!SpeechFiles.SPEECH.ready(app)) return;
            try { model(app); }
            catch (Exception | LinkageError ignored) { return; }
            timer.postDelayed(evict, 120000);
        });
    }

    private final Handler ui = new Handler(Looper.getMainLooper());
    private final Context app;
    private final Listener listener;
    private volatile boolean cancelled;
    private volatile boolean finish;

    Microphone(Context context, Listener listener) {
        this.app = context.getApplicationContext();
        this.listener = listener;
    }

    static List<AudioDeviceInfo> devices(Context context) {
        List<AudioDeviceInfo> result = new ArrayList<>();
        AudioManager audio = context.getSystemService(AudioManager.class);
        for (AudioDeviceInfo d : audio.getDevices(AudioManager.GET_DEVICES_INPUTS)) {
            if (d.getType() == AudioDeviceInfo.TYPE_BLUETOOTH_SCO && Device.bluetooth(context) == null) continue;
            switch (d.getType()) {
                case AudioDeviceInfo.TYPE_BUILTIN_MIC:
                case AudioDeviceInfo.TYPE_BLUETOOTH_SCO:
                case AudioDeviceInfo.TYPE_USB_DEVICE:
                case AudioDeviceInfo.TYPE_USB_HEADSET:
                case AudioDeviceInfo.TYPE_WIRED_HEADSET:
                case AudioDeviceInfo.TYPE_USB_ACCESSORY:
                    result.add(d);
            }
        }
        return result;
    }

    static String name(AudioDeviceInfo d) {
        return d.getProductName() + "  ·  输入 " + d.getId();
    }

    static void select(Context context, AudioDeviceInfo d) {
        context.getSharedPreferences(Device.PREFS, 0).edit().putString("source", d == null ? "" : name(d)).apply();
    }

    static String label(Context context) {
        String value = context.getSharedPreferences(Device.PREFS, 0).getString("source", "");
        if (value.isEmpty()) return CmccMicrophone.cmccDevice() == null ? "系统自动选择" : "自动 · 优先移动遥控器";
        for (AudioDeviceInfo d : devices(context)) if (value.equals(name(d))) return value;
        return "所选设备已断开";
    }

    void begin() { AUDIO.execute(this::run); }
    void end() { finish = true; }
    void cancel() {
        cancelled = true;
        ui.removeCallbacksAndMessages(null);
    }

    private void post(Runnable action) {
        ui.post(() -> { if (!cancelled) action.run(); });
    }

    private void run() {
        if (cancelled) return;
        try (Recognizer recognizer = new Recognizer(model(app), RATE)) {
            if (cancelled) return;
            String words = null;
            if (app.getSharedPreferences(Device.PREFS, 0).getString("source", "").isEmpty()
                    && CmccMicrophone.cmccDevice() != null && CmccMicrophone.supported(app)) {
                words = remote(recognizer);
            }
            if (words == null && !cancelled && !finish) words = record(recognizer);
            else if (words == null && finish) words = "";
            if (words == null) return;
            String result = words;
            post(() -> listener.finished(result, result.isEmpty() ? "没有听清，请检查收音设备或使用文字输入" : ""));
        } catch (Exception | LinkageError error) {
            post(() -> listener.finished("", "无法启动识别，请检查麦克风、权限和可用空间"));
        } finally {
            timer.postDelayed(evict, 120000);
        }
    }

    private String remote(Recognizer recognizer) throws Exception {
        try (CmccMicrophone mic = new CmccMicrophone(app, () -> cancelled || finish)) {
            if (!mic.open()) return null;
            post(() -> listener.listening(mic.label()));
            short[] pcm = new short[320];
            long start = SystemClock.elapsedRealtime();
            long last = start;
            long preview = 0;
            boolean received = false;
            while (!cancelled && !finish && SystemClock.elapsedRealtime() - start < 12000) {
                int count = mic.read(pcm);
                long now = SystemClock.elapsedRealtime();
                if (count < 0 || now - last > 1800) break;
                if (count == 0) continue;
                received = true;
                last = now;
                if (recognizer.acceptWaveForm(pcm, count)) {
                    String result = new JSONObject(recognizer.getResult()).optString("text").trim();
                    if (!result.isEmpty()) return result;
                }
                if (now >= preview) {
                    int peak = 0;
                    for (int i = 0; i < count; i++) peak = Math.max(peak, Math.abs((int) pcm[i]));
                    float level = Math.min(1f, peak / 8500f);
                    String partial = new JSONObject(recognizer.getPartialResult()).optString("partial");
                    post(() -> listener.partial(partial, level));
                    preview = now + 80;
                }
            }
            if (!received) return null;
            return cancelled ? "" : new JSONObject(recognizer.getFinalResult()).optString("text").trim();
        }
    }

    private String record(Recognizer recognizer) throws Exception {
        int format = AudioFormat.ENCODING_PCM_16BIT;
        int channel = AudioFormat.CHANNEL_IN_MONO;
        int buffer = AudioRecord.getMinBufferSize(RATE, channel, format);
        if (buffer < 1) throw new IllegalStateException("PCM unavailable");
        AudioRecord mic = new AudioRecord(MediaRecorder.AudioSource.VOICE_RECOGNITION,
                RATE, channel, format, Math.max(buffer * 2, RATE * 2));
        try {
            String selected = app.getSharedPreferences(Device.PREFS, 0).getString("source", "");
            if (!selected.isEmpty()) {
                AudioDeviceInfo match = null;
                for (AudioDeviceInfo d : devices(app)) if (name(d).equals(selected)) match = d;
                if (match == null || !mic.setPreferredDevice(match)) {
                    post(() -> listener.finished("", "已选麦克风不可用，请在语音与模型中重新选择"));
                    return null;
                }
            }
            if (cancelled) return "";
            mic.startRecording();
            if (mic.getRecordingState() != AudioRecord.RECORDSTATE_RECORDING) throw new IllegalStateException();
            AudioDeviceInfo routed = mic.getRoutedDevice();
            String input = routed == null ? "系统麦克风" : routed.getProductName().toString();
            post(() -> listener.listening(input));
            long until = SystemClock.elapsedRealtime() + 12000;
            long nextPreview = 0;
            short[] samples = new short[640];
            while (!cancelled && !finish && SystemClock.elapsedRealtime() < until) {
                int count = mic.read(samples, 0, samples.length, AudioRecord.READ_NON_BLOCKING);
                if (count < 0) throw new IllegalStateException("microphone unavailable");
                if (count == 0) { SystemClock.sleep(15); continue; }
                if (recognizer.acceptWaveForm(samples, count)) {
                    String result = new JSONObject(recognizer.getResult()).optString("text").trim();
                    if (!result.isEmpty()) return result;
                }
                if (SystemClock.elapsedRealtime() >= nextPreview) {
                    int peak = 0;
                    for (int i = 0; i < count; i++) peak = Math.max(peak, Math.abs((int) samples[i]));
                    float intensity = Math.min(1f, peak / 8500f);
                    String text = new JSONObject(recognizer.getPartialResult()).optString("partial");
                    post(() -> listener.partial(text, intensity));
                    nextPreview = SystemClock.elapsedRealtime() + 100;
                }
            }
            return cancelled ? "" : new JSONObject(recognizer.getFinalResult()).optString("text").trim();
        } finally {
            mic.release();
        }
    }
}
