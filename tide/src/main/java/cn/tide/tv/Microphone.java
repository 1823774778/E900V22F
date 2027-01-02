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
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import static cn.tide.tv.SpeechBuffer.RATE;

/** A single foreground utterance. Audio never leaves the recognizer. */
final class Microphone {
    interface Listener {
        void listening(String device);
        void partial(String text, float intensity);
        void finished(String words, String error, boolean interrupted);
    }

    static final String SYSTEM = "system-audio";
    static final String SYSTEM_LABEL = "系统收音 · 跳过遥控器直连";
    private static final int MAX_MS = SpeechBuffer.SECONDS * 1000;
    private static final ExecutorService CAPTURE = Executors.newSingleThreadExecutor();
    private static final ExecutorService RECOGNITION = Executors.newSingleThreadExecutor();
    // Only the recognition worker touches Vosk. Keep one model and a fresh decoder
    // ready between requests, without retaining any previous utterance's decoder.
    private static Model model;
    private static Recognizer standby;

    private static void prepare(Context app) throws Exception {
        if (standby != null) return;
        if (model == null) {
            if (!SpeechFiles.SPEECH.ready(app)) throw new IllegalStateException("speech model missing");
            java.io.File source = SpeechFiles.SPEECH.file(app);
            java.io.File folder = SpeechFiles.decoderFolder(source);
            try { model = new Model(folder.getAbsolutePath()); }
            catch (java.io.IOException failed) {
                if (folder.equals(source)) throw failed;
                model = new Model(source.getAbsolutePath());
            }
        }
        Recognizer next = new Recognizer(model, RATE);
        try {
            next.setEndpointerDelays(5.5f, SpeechEndpoint.NORMAL, SpeechBuffer.SECONDS);
            // Prime the feature pipeline with generated silence. No input device is opened here.
            short[] silence = new short[RATE / 5];
            next.acceptWaveForm(silence, silence.length);
            standby = next;
        } finally {
            if (standby == null) next.close();
        }
    }

    static void warm(Context context) {
        Context app = context.getApplicationContext();
        RECOGNITION.execute(() -> {
            if (standby != null || !SpeechFiles.SPEECH.ready(app)) return;
            try { prepare(app); }
            catch (Exception | LinkageError unavailable) {
                android.util.Log.w("Tide", "Speech warm-up failed, will retry on demand");
            }
        });
    }

    private final Handler ui = new Handler(Looper.getMainLooper());
    private final Context app;
    private final Listener listener;
    private final SpeechBuffer buffer = new SpeechBuffer();
    private final long started = SystemClock.elapsedRealtime();
    private final VoiceTrace trace = new VoiceTrace(started);
    private int remoteInput = -1;
    private volatile boolean cancelled, interrupted;
    private volatile float intensity;
    private long nextMeter;
    private volatile boolean remoteStopFailed;
    private final java.util.concurrent.CountDownLatch released = new java.util.concurrent.CountDownLatch(1);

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

    static void systemOnly(Context context) {
        context.getSharedPreferences(Device.PREFS, 0).edit().putString("source", SYSTEM).apply();
    }

    static String label(Context context) {
        String value = context.getSharedPreferences(Device.PREFS, 0).getString("source", "");
        if (SYSTEM.equals(value)) return SYSTEM_LABEL;
        if (value.isEmpty()) return CmccMicrophone.cmccDevice() == null ? "系统自动选择" : "自动 · 优先移动遥控器";
        for (AudioDeviceInfo d : devices(context)) if (value.equals(name(d))) return value;
        return "所选设备已断开";
    }

    void begin() {
        CAPTURE.execute(() -> {
            try { capture(); }
            finally {
                trace.release(SystemClock.elapsedRealtime(), remoteInput, remoteStopFailed);
                released.countDown();
            }
        });
        RECOGNITION.execute(this::recognize);
    }

    boolean listening() { return !buffer.ended(); }

    void end() { buffer.finish(); }

    void cancel() {
        cancelled = true;
        trace.cancel();
        buffer.discard();
        ui.removeCallbacksAndMessages(null);
    }

    private void post(Runnable action) {
        ui.post(() -> { if (!cancelled) action.run(); });
    }

    private void timing(String stage) {
        if (android.util.Log.isLoggable("TideVoice", android.util.Log.DEBUG)) {
            android.util.Log.d("TideVoice", stage + " +" + (SystemClock.elapsedRealtime() - started) + " ms");
        }
    }

    private void recognize() {
        if (cancelled) return;
        String words = "";
        String error;
        try {
            prepare(app);
            if (cancelled) return;
            timing("decoder-ready");
            try (Recognizer recognizer = standby) {
                standby = null;
                words = transcribe(recognizer);
                buffer.finish();
            }
            error = buffer.error();
            if (error.isEmpty() && words.isEmpty()) error = "没有听清，请再说一遍";
        } catch (Exception | LinkageError unavailable) {
            error = "无法启动中文识别，请检查模型和可用内存";
        } finally {
            buffer.discard();
            if (cancelled && model != null) warm(app);
        }
        if (cancelled) return;
        trace.finish(SystemClock.elapsedRealtime());
        // Do not launch an application or start a heavy local answer while the handset
        // may still be in microphone mode. No waiting takes place on the UI thread.
        if (!words.isEmpty()) {
            String recognized = words;
            post(() -> {
                trace.text(SystemClock.elapsedRealtime());
                listener.partial(recognized, 0);
            });
        }
        try {
            // Includes bounded stop retries and restoring the original audio CCCD.
            if (!released.await(4500, java.util.concurrent.TimeUnit.MILLISECONDS))
                error = "收音设备未能及时释放，请检查遥控器连接";
        } catch (InterruptedException stopped) {
            Thread.currentThread().interrupt();
            error = "收音已中断，请重试";
        }
        if (remoteStopFailed) error = "未确认遥控器恢复，已切到系统收音。请检查遥控器连接。";
        String result = words;
        String problem = error;
        post(() -> {
            timing("recognition-done");
            cancelled = true;
            listener.finished(result, problem, interrupted);
        });
        if (model != null) warm(app);
    }

    private String transcribe(Recognizer recognizer) throws Exception {
        short[] batch = new short[RATE / 5];
        SpeechEndpoint endpoint = new SpeechEndpoint();
        String previous = "";
        long nextPreview = 0;
        int samples = 0, previewAt = RATE / 12;
        try {
            while (!cancelled) {
                int count = buffer.read(batch);
                if (count == 0 || cancelled) break;
                samples += count;
                endpoint.audio(batch, count);
                if (recognizer.acceptWaveForm(batch, count)) {
                    if (!previous.isEmpty() || samples >= RATE * 5) buffer.finish();
                    String words = text(recognizer.getResult(), "text");
                    if (!words.isEmpty() || samples >= RATE * 5 || !previous.isEmpty()) return words;
                    endpoint = new SpeechEndpoint();
                    recognizer.setEndpointerDelays(5.5f, SpeechEndpoint.NORMAL, SpeechBuffer.SECONDS);
                    continue;
                }
                long now = SystemClock.elapsedRealtime();
                // Do not repeatedly traverse the same best path between acoustic
                // updates or spend time computing previews after manual stop.
                if (now < nextPreview || samples < previewAt || buffer.ended()) continue;
                nextPreview = now + 45;
                previewAt = samples + RATE * (previous.isEmpty() ? 60 : 80) / 1000;
                String partial = text(recognizer.getPartialResult(), "partial");
                if (endpoint.update(partial, samples)) {
                    recognizer.setEndpointerDelays(5.5f, endpoint.delay(), SpeechBuffer.SECONDS);
                }
                if (!partial.isEmpty() && !partial.equals(previous)) {
                    if (previous.isEmpty()) timing("first-text");
                    previous = partial;
                    post(() -> {
                        trace.text(SystemClock.elapsedRealtime());
                        listener.partial(partial, intensity);
                    });
                }
                if (endpoint.canFinalize() && buffer.caughtUp()) {
                    // Drain the tail and ask Vosk for a final result. Never run partial text.
                    buffer.finish();
                }
            }
            if (cancelled || samples == 0) return "";
            return text(recognizer.getFinalResult(), "text");
        } finally {
            Arrays.fill(batch, (short) 0);
        }
    }

    private static String text(String json, String key) throws org.json.JSONException {
        return new JSONObject(json).optString(key).replace(" ", "").trim();
    }

    private void capture() {
        if (buffer.ended()) return;
        short[] pcm = new short[SpeechBuffer.FRAME];
        try {
            String selected = app.getSharedPreferences(Device.PREFS, 0).getString("source", "");
            if (selected.isEmpty() && CmccMicrophone.supported(app) && remote(pcm)) return;
            if (!buffer.ended() && !remoteStopFailed) record(pcm, SYSTEM.equals(selected) ? "" : selected);
        } catch (RuntimeException | LinkageError unavailable) {
            buffer.fail("无法收音，请检查麦克风和录音权限");
        } finally {
            Arrays.fill(pcm, (short) 0);
            buffer.finish();
        }
    }

    private void accept(short[] pcm, int count, boolean direct) {
        if (nextMeter == 0) {
            timing("first-audio");
            trace.audio(SystemClock.elapsedRealtime(), direct);
        }
        buffer.append(pcm, count);
        long now = SystemClock.elapsedRealtime();
        if (now < nextMeter) return;
        nextMeter = now + 80;
        int peak = 0;
        for (int i = 0; i < count; i++) peak = Math.max(peak, Math.abs((int) pcm[i]));
        intensity = Math.min(1f, peak / 8500f);
        post(() -> listener.partial("", intensity));
    }

    private boolean remote(short[] pcm) {
        boolean received = false;
        CmccMicrophone remote = new CmccMicrophone(app, buffer::ended);
        try (CmccMicrophone mic = remote) {
            if (!mic.open()) return false;
            long start = SystemClock.elapsedRealtime();
            long last = start;
            while (!buffer.ended() && SystemClock.elapsedRealtime() - start < MAX_MS) {
                int count = mic.read(pcm);
                long now = SystemClock.elapsedRealtime();
                if (count < 0 || (count == 0 && now - last > (received ? 650 : 1500))) {
                    interrupted = received;
                    break;
                }
                if (count == 0) continue;
                if (!received) {
                    received = true;
                    String label = mic.label();
                    post(() -> listener.listening(label));
                }
                last = now;
                interrupted |= mic.damaged();
                accept(pcm, count, true);
            }
            if (received) buffer.finish();
        } catch (SecurityException denied) {
            throw denied;
        } catch (RuntimeException | LinkageError unavailable) {
            if (received) throw unavailable;
        } finally {
            remoteInput = remote.inputId();
            remoteStopFailed = remote.stopFailed();
            timing("remote-released");
        }
        return received;
    }

    private void record(short[] samples, String selected) {
        int format = AudioFormat.ENCODING_PCM_16BIT;
        int channel = AudioFormat.CHANNEL_IN_MONO;
        int minimum = AudioRecord.getMinBufferSize(RATE, channel, format);
        if (minimum < 1) throw new IllegalStateException("PCM unavailable");
        AudioRecord mic = new AudioRecord(MediaRecorder.AudioSource.VOICE_RECOGNITION,
                RATE, channel, format, Math.max(minimum * 2, RATE * 2));
        try {
            if (!selected.isEmpty()) {
                AudioDeviceInfo match = null;
                for (AudioDeviceInfo d : devices(app)) if (name(d).equals(selected)) match = d;
                if (match == null || !mic.setPreferredDevice(match)) {
                    buffer.fail("已选麦克风不可用，请在语音与模型中重新选择");
                    return;
                }
            }
            if (buffer.ended()) return;
            mic.startRecording();
            if (mic.getRecordingState() != AudioRecord.RECORDSTATE_RECORDING) throw new IllegalStateException();
            AudioDeviceInfo routed = mic.getRoutedDevice();
            String input = routed == null ? "系统麦克风" : routed.getProductName().toString();
            post(() -> listener.listening(input));
            long until = SystemClock.elapsedRealtime() + MAX_MS;
            while (!buffer.ended() && SystemClock.elapsedRealtime() < until) {
                int count = mic.read(samples, 0, samples.length, AudioRecord.READ_NON_BLOCKING);
                if (count < 0) throw new IllegalStateException("microphone unavailable");
                if (count == 0) SystemClock.sleep(10);
                else accept(samples, count, false);
            }
        } finally {
            mic.release();
        }
    }
}
