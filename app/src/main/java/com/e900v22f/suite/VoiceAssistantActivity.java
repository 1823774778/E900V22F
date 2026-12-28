package com.e900v22f.suite;

import android.Manifest;
import android.app.Activity;
import android.content.ComponentName;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.media.AudioManager;
import android.net.Uri;
import android.os.Bundle;
import android.provider.Settings;
import android.view.WindowManager;
import android.view.KeyEvent;

import java.util.LinkedHashMap;
import java.util.Map;

/** A single, explicit press authorizes one utterance, never continuous background listening. */
public class VoiceAssistantActivity extends Activity implements VoiceInput.Listener {
    public static final String EXTRA_AUTO_START = "com.e900v22f.suite.AUTO_START";
    private static final int MIC_PERMISSION = 41;
    static boolean visible;
    private VoiceStage stage;
    private VoiceInput input;
    private boolean active, asking, grantedOnReturn, resumed, permissionSettings, autoStartPending;

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        getWindow().setStatusBarColor(VoiceStage.BG);
        getWindow().setNavigationBarColor(VoiceStage.BG);
        input = new VoiceInput(this, this);
        stage = new VoiceStage(this, this::toggle, this::example);
        setContentView(stage);
        stage.focusTalk();
        autoStartPending = state == null && getIntent().getBooleanExtra(EXTRA_AUTO_START, false);
        getIntent().removeExtra(EXTRA_AUTO_START);
    }

    @Override protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        if (intent.getBooleanExtra(EXTRA_AUTO_START, false)) {
            intent.removeExtra(EXTRA_AUTO_START);
            autoStartPending = true;
            if (resumed) beginAuto();
        }
    }

    private boolean permitted() {
        return checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED;
    }

    private void toggle() {
        if (!resumed || asking) return;
        autoStartPending = false;
        if (active) {
            stop();
            stage.show("已取消", "按确定可以重新说话", false);
        } else if (permitted()) {
            active = true;
            permissionSettings = false;
            stage.prepare();
            getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
            input.start();
        } else if (permissionSettings) {
            try {
                startActivity(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:" + getPackageName())));
            } catch (RuntimeException e) {
                stage.show("未获得麦克风权限", "请在系统的应用权限中允许录音", true);
            }
        } else {
            asking = true;
            requestPermissions(new String[]{Manifest.permission.RECORD_AUDIO}, MIC_PERMISSION);
        }
    }

    @Override public void onRequestPermissionsResult(int code, String[] permissions, int[] results) {
        super.onRequestPermissionsResult(code, permissions, results);
        if (code != MIC_PERMISSION || !asking) return;
        asking = false;
        if (results.length > 0 && permitted()) {
            if (resumed) toggle(); else grantedOnReturn = true;
        } else {
            permissionSettings = !shouldShowRequestPermissionRationale(Manifest.permission.RECORD_AUDIO);
            stage.show("需要麦克风权限", "也可以用方向键选择右侧指令", true);
            if (permissionSettings) stage.permissionButton();
        }
    }

    @Override protected void onResume() {
        super.onResume();
        resumed = visible = true;
        if (permissionSettings && permitted()) {
            permissionSettings = false;
            stage.idle();
            stage.show("麦克风权限已开启", "按确定开始说话", false);
        }
        if (grantedOnReturn) {
            grantedOnReturn = false;
            toggle();
        }
        if (autoStartPending) beginAuto();
    }

    /** A voice-key launch starts listening without requiring a second OK press. */
    private void beginAuto() {
        if (!autoStartPending || !resumed || asking) return;
        autoStartPending = false;
        if (active) return;
        if (permitted()) {
            active = true;
            permissionSettings = false;
            stage.prepare();
            getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
            input.start();
        } else {
            toggle();
        }
    }

    private void stop() {
        active = false;
        input.cancel();
        getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        stage.idle();
    }

    @Override protected void onPause() {
        resumed = visible = false;
        grantedOnReturn = false;
        if (!asking && !permissionSettings) autoStartPending = false;
        if (active) {
            stop();
            stage.show("已停止收音", "按确定可以重新说话", false);
        }
        input.release();
        super.onPause();
    }

    @Override public boolean dispatchKeyEvent(KeyEvent e) {
        if (RemoteKeys.voice(this, e)) {
            if (e.getAction() == KeyEvent.ACTION_DOWN && e.getRepeatCount() == 0 && !active && !asking) toggle();
            return true;
        }
        return super.dispatchKeyEvent(e);
    }

    @Override public void onBackPressed() {
        if (active) toggle(); else finish();
    }

    @Override public void onLevel(float level) { stage.level(level); }
    @Override public void onPartial(String text) { stage.transcript(text); }
    @Override public void onResult(String text) {
        stop();
        if (text.trim().isEmpty()) {
            stage.show("没有听清", "靠近麦克风再试一次，或选择右侧指令", true);
        } else execute(text);
    }
    @Override public void onError(String hint) {
        stop();
        stage.show("暂时无法收音", hint, true);
    }

    private void example(String text) {
        if (!resumed || asking) return;
        if (active) stop();
        execute(text);
    }

    private void execute(String text) {
        if (!resumed || isFinishing()) return;
        String phrase = text.replace(" ", "");
        VoiceCommand command = VoiceCommand.parse(text);
        try {
            switch (command.action) {
                case EXIT: finish(); return;
                case HOME:
                    if (BootReceiver.openHome(this)) finish();
                    else stage.show(phrase, "桌面暂时无法打开", true);
                    return;
                case GENTV:
                    if (BootReceiver.launch(this, BootReceiver.GENTV)) finish();
                    else stage.show(phrase, "GenTV 暂时无法打开", true);
                    return;
                case UPDATE:
                    // No URI, package, install flag or extras from speech may reach the updater.
                    if (SystemRoutes.ota(this)) launch(new Intent(this, UpdateActivity.class));
                    else stage.show(phrase, "当前固件没有匹配的系统更新服务", true);
                    return;
                case SETTINGS: settings(Settings.ACTION_SETTINGS); return;
                case WIFI: settings(Settings.ACTION_WIFI_SETTINGS); return;
                case BLUETOOTH:
                    if (SystemRoutes.bluetooth(this) != null) settings(Settings.ACTION_BLUETOOTH_SETTINGS);
                    else stage.show(phrase, "未检测到可用的蓝牙适配器", true);
                    return;
                case DISPLAY: settings(Settings.ACTION_DISPLAY_SETTINGS); return;
                case SOUND: settings(Settings.ACTION_SOUND_SETTINGS); return;
                case APPS: settings(Settings.ACTION_MANAGE_APPLICATIONS_SETTINGS); return;
                case INFO: settings(Settings.ACTION_DEVICE_INFO_SETTINGS); return;
                case OPEN: openApp(command.argument, phrase); return;
                case UNKNOWN: stage.show(phrase, "未执行。试试右侧的说法", true); return;
                default: volume(command, phrase);
            }
        } catch (RuntimeException e) {
            stage.show(phrase, "操作未完成，请检查应用或系统权限", true);
        }
    }

    private void launch(Intent intent) {
        startActivity(intent);
        finish();
    }

    private void settings(String action) {
        launch(new Intent(action).setClass(this, SettingsActivity.class).addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP));
    }

    private void openApp(String name, String phrase) {
        PackageManager pm = getPackageManager();
        Map<ComponentName, Intent> matches = new LinkedHashMap<>();
        for (String category : new String[]{Intent.CATEGORY_LEANBACK_LAUNCHER, Intent.CATEGORY_LAUNCHER}) {
            Intent query = new Intent(Intent.ACTION_MAIN).addCategory(category);
            for (ResolveInfo info : pm.queryIntentActivities(query, 0)) {
                if (info.activityInfo == null || !info.activityInfo.exported
                        || getPackageName().equals(info.activityInfo.packageName)) continue;
                CharSequence label = info.loadLabel(pm);
                if (label == null || !name.equals(VoiceCommand.normalize(label.toString()))) continue;
                ComponentName component = new ComponentName(info.activityInfo.packageName, info.activityInfo.name);
                if (!matches.containsKey(component)) matches.put(component, new Intent(query).setComponent(component));
            }
        }
        if (matches.size() != 1) {
            stage.show(phrase, matches.isEmpty() ? "没有找到应用，请说完整名称" : "有多个同名入口，请在桌面选择", true);
            return;
        }
        launch(matches.values().iterator().next().addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
    }

    private void volume(VoiceCommand command, String phrase) {
        AudioManager audio = getSystemService(AudioManager.class);
        if (audio == null || audio.isVolumeFixed()) {
            stage.show(phrase, "当前输出设备音量固定，请使用电视遥控器", true);
            return;
        }
        int stream = AudioManager.STREAM_MUSIC;
        int max = audio.getStreamMaxVolume(stream);
        switch (command.action) {
            case MUTE: audio.adjustStreamVolume(stream, AudioManager.ADJUST_MUTE, 0); break;
            case UNMUTE:
                audio.adjustStreamVolume(stream, AudioManager.ADJUST_UNMUTE, 0);
                if (audio.getStreamVolume(stream) == 0) audio.setStreamVolume(stream, Math.max(1, max / 5), 0);
                break;
            case RAISE: audio.adjustStreamVolume(stream, AudioManager.ADJUST_RAISE, 0); break;
            case LOWER: audio.adjustStreamVolume(stream, AudioManager.ADJUST_LOWER, 0); break;
            case LEVEL:
                int percent = Integer.parseInt(command.argument);
                int index = percent == 0 ? 0 : Math.max(1, Math.round(percent * max / 100f));
                audio.setStreamVolume(stream, index, 0);
                break;
            default: return;
        }
        int actual = audio.getStreamVolume(stream);
        stage.show(phrase, audio.isStreamMute(stream) || actual == 0 ? "媒体已静音" :
                "媒体音量  " + Math.round(actual * 100f / Math.max(1, max)) + "%", false);
    }
}
