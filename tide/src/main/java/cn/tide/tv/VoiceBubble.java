package cn.tide.tv;

import android.Manifest;
import android.app.Activity;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.Service;
import android.content.pm.PackageManager;
import android.graphics.PixelFormat;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.PowerManager;
import android.os.ResultReceiver;
import android.os.SystemClock;
import android.util.DisplayMetrics;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.WindowManager;

/** Owned by the bound accessibility service. The app underneath keeps its focus. */
final class VoiceBubble implements AssistantSession.Surface {
    private static final String CHANNEL = "voice-session";
    private static final int NOTICE = 881;
    private final KeyRelay service;
    private final Shortcuts buttons;
    private final WindowManager windows;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final Runnable timeout = this::dismiss;
    private GlassOrb orb;
    private AssistantSession conversation;
    private Runnable confirm;
    private ResultReceiver waiting;
    private long askedAt;

    VoiceBubble(KeyRelay service, Shortcuts buttons) {
        this.service = service;
        this.buttons = buttons;
        windows = service.getSystemService(WindowManager.class);
    }

    boolean showing() {
        return orb != null && orb.isAttachedToWindow() && orb.isShown()
                && orb.getWindowVisibility() == android.view.View.VISIBLE;
    }

    private boolean available() {
        return Device.unlocked(service) && service.getSystemService(PowerManager.class).isInteractive();
    }

    void press() {
        if (!available()) { dismiss(); return; }
        if (!SpeechFiles.SPEECH.ready(service)) {
            if (orb != null || attach()) conversation.downloadPrompt();
            return;
        }
        if (service.checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            requestPermission();
            return;
        }
        if (orb == null && !attach()) return;
        confirm = null;
        conversation.toggle();
    }

    private void requestPermission() {
        if (waiting != null && SystemClock.uptimeMillis() - askedAt < 30000) return;
        dismiss();
        askedAt = SystemClock.uptimeMillis();
        waiting = new ResultReceiver(main) {
            @Override protected void onReceiveResult(int result, Bundle data) {
                if (this != waiting) return;
                waiting = null;
                if (SystemClock.uptimeMillis() - askedAt > 30000) return;
                if (result == Activity.RESULT_OK && available()
                        && service.checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) {
                    press();
                } else {
                    SeaActivity.notice(service, "请允许潮汐设置使用麦克风后再试");
                }
            }
        };
        if (!VoiceGrantActivity.ask(service, waiting)) {
            waiting = null;
            SeaActivity.notice(service, "请从潮汐设置打开小潮助手并授权麦克风");
        }
    }

    private boolean attach() {
        DisplayMetrics metrics = service.getResources().getDisplayMetrics();
        float k = Math.min(metrics.widthPixels / 1600f, metrics.heightPixels / 900f);
        WindowManager.LayoutParams params = new WindowManager.LayoutParams(
                Math.round(GlassOrb.WIDTH * k), Math.round(GlassOrb.HEIGHT * k),
                WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE | WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
                        | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                PixelFormat.TRANSLUCENT);
        params.gravity = Gravity.BOTTOM | Gravity.LEFT;
        params.x = Math.round(48 * k);
        params.y = Math.round(40 * k);
        params.setTitle("小潮语音浮窗");
        try {
            NotificationManager notices = service.getSystemService(NotificationManager.class);
            notices.createNotificationChannel(new NotificationChannel(CHANNEL, "小潮助手", NotificationManager.IMPORTANCE_LOW));
            Notification note = new Notification.Builder(service, CHANNEL).setSmallIcon(R.drawable.ic_mic)
                    .setContentTitle("小潮助手").setContentText("按返回键关闭语音浮窗")
                    .setOngoing(true).setOnlyAlertOnce(true).build();
            service.startForeground(NOTICE, note);
            orb = new GlassOrb(service);
            orb.addOnAttachStateChangeListener(new android.view.View.OnAttachStateChangeListener() {
                @Override public void onViewAttachedToWindow(android.view.View view) { }
                @Override public void onViewDetachedFromWindow(android.view.View view) {
                    if (orb == view) main.post(() -> { if (orb == view) dismiss(); });
                }
            });
            windows.addView(orb, params);
            conversation = new AssistantSession(service, this, buttons);
            return true;
        } catch (RuntimeException unavailable) {
            dismiss();
            SeaActivity.notice(service, "浮窗无法启动，请重新开启全局按键服务");
            return false;
        }
    }

    static boolean consumesConfirm(boolean visible, boolean listening, boolean confirmation) {
        return visible && (listening || confirmation);
    }

    boolean handle(int code) {
        if (orb == null) return false;
        if (!showing()) {
            dismiss();
            return false;
        }
        switch (code) {
            case KeyEvent.KEYCODE_BACK:
            case KeyEvent.KEYCODE_ESCAPE:
                dismiss();
                return true;
            case KeyEvent.KEYCODE_DPAD_CENTER:
            case KeyEvent.KEYCODE_ENTER:
            case KeyEvent.KEYCODE_NUMPAD_ENTER:
                Runnable action = confirm;
                // Once capture ends, OK belongs to the foreground application again.
                if (!consumesConfirm(showing(), conversation.listening(), action != null)) {
                    dismiss();
                    return false;
                }
                if (action == null) press();
                else if (available()) {
                    confirm = null;
                    action.run();
                } else dismiss();
                return true;
            case KeyEvent.KEYCODE_HOME:
            case KeyEvent.KEYCODE_POWER:
            case KeyEvent.KEYCODE_SLEEP:
            case KeyEvent.KEYCODE_MENU:
            case KeyEvent.KEYCODE_SETTINGS:
            case KeyEvent.KEYCODE_DPAD_LEFT:
            case KeyEvent.KEYCODE_DPAD_RIGHT:
            case KeyEvent.KEYCODE_DPAD_UP:
            case KeyEvent.KEYCODE_DPAD_DOWN:
                dismiss();
                break;
            default: break;
        }
        return false;
    }

    private void expire(long ms) {
        main.removeCallbacks(timeout);
        main.postDelayed(timeout, ms);
    }

    @Override public void display(String prompt, String text, String credit, String action) {
        confirm = null;
        orb.present("小潮   ·   " + prompt, text, credit + "     返回关闭");
        expire(conversation.busy() ? 45000 : Math.max(20000, text.length() * 300L));
    }

    @Override public void listening(String device) {
        orb.present("正在聆听   ·   " + device, "···", "确定结束收音     返回关闭");
        orb.sound("", .1f);
        expire(25000);
    }

    @Override public void partial(String text, float intensity) {
        orb.sound(text, intensity);
        if (!text.isEmpty()) expire(25000);
    }

    @Override public void answerText(String text) {
        orb.content(text);
        expire(45000);
    }

    @Override public void confirmAction(String title, String message, String action, Runnable accepted) {
        confirm = accepted;
        orb.present("小潮   ·   " + title, message, "按确定" + action + "     返回取消");
        expire(22000);
    }

    @Override public void missingVoice() { orb.footer("本机暂无中文朗读引擎     返回关闭"); }
    @Override public void depart() { dismiss(); }

    void dismiss() {
        main.removeCallbacks(timeout);
        waiting = null;
        confirm = null;
        AssistantSession active = conversation;
        GlassOrb previous = orb;
        conversation = null;
        orb = null;
        try {
            if (active != null) active.close();
        } catch (RuntimeException unavailable) {
            android.util.Log.w("TideVoice", "Assistant cleanup interrupted");
        }
        try {
            if (previous != null) windows.removeViewImmediate(previous);
        } catch (RuntimeException detached) {
            // The display or accessibility token was already removed by the system.
        } finally {
            service.stopForeground(Service.STOP_FOREGROUND_REMOVE);
        }
    }
}
