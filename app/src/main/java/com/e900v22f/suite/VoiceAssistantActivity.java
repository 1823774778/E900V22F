package com.e900v22f.suite;

import android.Manifest;
import android.app.Activity;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.media.AudioFormat;
import android.media.AudioManager;
import android.media.AudioRecord;
import android.media.MediaRecorder;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;
import android.view.View;
import android.widget.Button;
import android.widget.TextView;
import android.widget.Toast;

import org.json.JSONObject;
import org.vosk.Model;
import org.vosk.Recognizer;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.util.List;

/** Fully offline voice assistant powered by Vosk (small Chinese model bundled in the APK). */
public class VoiceAssistantActivity extends Activity {
    private static final String TAG = "E900Voice";
    private TextView status, partial, result;
    private volatile boolean listening;
    private AudioRecord recorder;
    private Recognizer recognizer;
    private Model model;
    private Thread worker;
    private final Handler ui = new Handler(Looper.getMainLooper());

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        setContentView(R.layout.activity_voice);
        status = findViewById(R.id.status); partial = findViewById(R.id.partial); result = findViewById(R.id.result);
        Button settings = findViewById(R.id.settingsBtn), home = findViewById(R.id.homeBtn), close = findViewById(R.id.closeBtn);
        settings.setOnClickListener(v -> { startActivity(new Intent(this, SettingsActivity.class)); finish(); });
        home.setOnClickListener(v -> { performHome(); finish(); });
        close.setOnClickListener(v -> finish());
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{Manifest.permission.RECORD_AUDIO}, 41);
        } else startAssistant();
    }

    @Override public void onRequestPermissionsResult(int code, String[] p, int[] g) {
        super.onRequestPermissionsResult(code, p, g);
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) startAssistant();
        else status.setText("需要麦克风权限，才能语音控制");
    }

    private void startAssistant() {
        if (listening) return;
        status.setText("正在加载离线语音模型…");
        worker = new Thread(() -> {
            try {
                File dir = new File(getFilesDir(), "vosk-cn");
                File marker = new File(dir, ".ready");
                if (!marker.exists()) {
                    ui.post(() -> status.setText("首次启动：导入中文语音模型…"));
                    copyAsset("model-cn", dir);
                    marker.createNewFile();
                }
                ui.post(() -> status.setText("正在打开麦克风…"));
                model = new Model(dir.getAbsolutePath());
                recognizer = new Recognizer(model, 16000.0f);
                int min = AudioRecord.getMinBufferSize(16000, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT);
                recorder = new AudioRecord(MediaRecorder.AudioSource.MIC, 16000, AudioFormat.CHANNEL_IN_MONO,
                        AudioFormat.ENCODING_PCM_16BIT, Math.max(min, 6400));
                if (recorder.getState() != AudioRecord.STATE_INITIALIZED) throw new Exception("麦克风不可用");
                listening = true;
                recorder.startRecording();
                ui.post(() -> status.setText("请说出指令…"));
                byte[] buf = new byte[3200];
                while (listening) {
                    int n = recorder.read(buf, 0, buf.length);
                    if (n <= 0) continue;
                    if (recognizer.acceptWaveForm(buf, n)) {
                        String text = json(recognizer.getResult(), "text");
                        if (text.length() > 0) handleText(text);
                    } else {
                        String p = json(recognizer.getPartialResult(), "partial");
                        if (p.length() > 0) ui.post(() -> partial.setText(p));
                    }
                }
            } catch (Throwable t) {
                Log.e(TAG, "voice assistant failed", t);
                ui.post(() -> status.setText("语音助手出错：" + t.getMessage()));
            }
        }, "vosk-listener");
        worker.start();
    }

    private static String json(String s, String key) {
        try { return new JSONObject(s).optString(key, ""); } catch (Exception e) { return ""; }
    }

    private void handleText(String text) {
        final String t = text.replace(" ", "").replace("，", "").replace("。", "");
        Log.i(TAG, "heard: " + t);
        ui.post(() -> {
            partial.setText(t);
            result.setText("识别：" + t);
            if (t.contains("设置")) { startActivity(new Intent(this, SettingsActivity.class)); finish(); }
            else if (t.contains("桌面") || t.contains("主页") || t.contains("主屏")) { performHome(); finish(); }
            else if (t.contains("返回") || t.contains("退出")) { finish(); }
            else if (t.contains("音量") && (t.contains("大") || t.contains("加") || t.contains("高"))) { volume(AudioManager.ADJUST_RAISE); }
            else if (t.contains("音量") && (t.contains("小") || t.contains("减") || t.contains("低"))) { volume(AudioManager.ADJUST_LOWER); }
            else if (t.contains("静音") || t.contains("声音")) { volume(AudioManager.ADJUST_MUTE); }
            else if (t.contains("蓝牙")) { safeStart(new Intent(android.provider.Settings.ACTION_BLUETOOTH_SETTINGS)); finish(); }
            else if (t.contains("无线") || t.contains("网络") || t.contains("wifi") || t.contains("WiFi")) {
                safeStart(new Intent(this, SettingsActivity.class)); finish();
            } else if (t.startsWith("打开")) {
                String name = t.substring(2);
                if (!openApp(name)) result.setText("没有找到应用：" + name);
            }
        });
    }

    private void volume(int action) {
        try {
            AudioManager am = (AudioManager) getSystemService(AUDIO_SERVICE);
            am.adjustStreamVolume(AudioManager.STREAM_MUSIC, action, AudioManager.FLAG_SHOW_UI);
        } catch (Throwable ignored) {}
    }

    private void safeStart(Intent i) { try { startActivity(i); } catch (Throwable ignored) {} }

    private boolean openApp(String name) {
        try {
            List<ResolveInfo> apps = getPackageManager().queryIntentActivities(
                    new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER), 0);
            String wanted = name.toLowerCase();
            for (ResolveInfo ri : apps) {
                String label = ri.loadLabel(getPackageManager()).toString();
                if (label.contains(name) || label.toLowerCase().contains(wanted)) {
                    Intent i = getPackageManager().getLaunchIntentForPackage(ri.activityInfo.packageName);
                    if (i != null) { startActivity(i); finish(); return true; }
                }
            }
        } catch (Throwable t) { Log.w(TAG, "open app", t); }
        return false;
    }

    private void performHome() {
        Intent i = new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME).setFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        try { startActivity(i); } catch (Exception ignored) {}
    }

    private void copyAsset(String path, File dst) throws Exception {
        String[] children = getAssets().list(path);
        if (children == null || children.length == 0) {
            dst.getParentFile().mkdirs();
            try (InputStream in = getAssets().open(path); FileOutputStream out = new FileOutputStream(dst)) {
                byte[] b = new byte[65536]; int n; while ((n = in.read(b)) > 0) out.write(b, 0, n);
            }
        } else {
            dst.mkdirs();
            for (String child : children) copyAsset(path + "/" + child, new File(dst, child));
        }
    }

    @Override public void onBackPressed() { finish(); }

    @Override protected void onDestroy() {
        listening = false;
        try { if (recorder != null) recorder.stop(); } catch (Throwable ignored) {}
        try { if (worker != null) worker.join(1500); } catch (Throwable ignored) {}
        try { if (recorder != null) recorder.release(); } catch (Throwable ignored) {}
        try { if (recognizer != null) recognizer.close(); } catch (Throwable ignored) {}
        try { if (model != null) model.close(); } catch (Throwable ignored) {}
        super.onDestroy();
    }
}
