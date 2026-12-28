package com.e900v22f.suite;

import android.content.ComponentName;
import android.content.Intent;
import android.os.Bundle;
import android.view.KeyEvent;
import android.widget.TextView;
import android.widget.Toast;

import static com.e900v22f.suite.SettingsActivity.*;

/** A small, software-rendered HOME. No network, storage, voice model or external APK on startup. */
public final class HomeActivity extends TvPage {
    static volatile boolean drawn;
    private TextView status;
    private TextView input;
    private boolean inputSeen;

    @Override protected void onCreate(Bundle saved) {
        super.onCreate(saved);
        BootTrace.record(this, "home_created", "local HOME");
        line("E900V22F", 40, WHITE);
        status = line("", 17, AQUA);
        if (SystemRoutes.available(this, BootReceiver.HALOTV)) action("打开 HaloTV", () -> desktop(BootReceiver.HALOTV)).requestFocus();
        action("电视设置", () -> open(SettingsActivity.class));
        action("离线语音助手", () -> open(VoiceAssistantActivity.class));
        if (SystemRoutes.available(this, BootReceiver.MBOX)) action("备用桌面  ·  Mbox", () -> desktop(BootReceiver.MBOX));
        input = line("上下选择，确定打开。遥控无响应时可用 USB 键盘测试。", 16, MIST);
        body.getViewTreeObserver().addOnDrawListener(() -> {
            if (!drawn) {
                drawn = true;
                body.post(() -> BootTrace.record(this, "home_first_draw", "local HOME"));
            }
        });
    }

    @Override protected void onResume() {
        super.onResume();
        showStatus();
    }

    @Override public void onWindowFocusChanged(boolean focused) {
        super.onWindowFocusChanged(focused);
        if (focused) showStatus();
    }

    private boolean showStatus() {
        boolean ready = BootReceiver.unlocked(this);
        status.setText(ready ? "本地首页已就绪" : "正在等待系统解锁，请稍后再试");
        return ready;
    }

    private void desktop(ComponentName target) {
        if (showStatus() && !BootReceiver.launch(this, target)) status.setText("桌面未能启动，请选择电视设置");
    }

    private void open(Class<?> target) {
        if (!showStatus()) return;
        try { startActivity(new Intent(this, target)); }
        catch (RuntimeException failure) { Toast.makeText(this, "组件暂不可用", Toast.LENGTH_SHORT).show(); }
    }

    @Override public boolean dispatchKeyEvent(KeyEvent event) {
        if (RemoteKeys.foreground(this, event)) return true;
        int code = event.getKeyCode();
        if (event.getAction() == KeyEvent.ACTION_DOWN && event.getRepeatCount() == 0 &&
                ((code >= KeyEvent.KEYCODE_DPAD_UP && code <= KeyEvent.KEYCODE_DPAD_CENTER)
                        || code == KeyEvent.KEYCODE_ENTER || code == KeyEvent.KEYCODE_BACK)) {
            String name = KeyEvent.keyCodeToString(code);
            input.setText("已收到按键   " + name + "     ·     上下选择，确定打开");
            if (!inputSeen) {
                inputSeen = true;
                BootTrace.record(this, "home_first_key", name);
            }
        }
        return super.dispatchKeyEvent(event);
    }

    @Override public boolean onKeyDown(int key, KeyEvent event) {
        if (key == KeyEvent.KEYCODE_SETTINGS || key == KeyEvent.KEYCODE_MENU) {
            if (event.getRepeatCount() == 0) open(SettingsActivity.class);
            return true;
        }
        return super.onKeyDown(key, event);
    }

    @Override public void onBackPressed() { /* Stay at the local HOME. */ }
}
