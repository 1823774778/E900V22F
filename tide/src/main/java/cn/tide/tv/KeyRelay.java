package cn.tide.tv;

import android.accessibilityservice.AccessibilityService;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.view.KeyEvent;
import android.view.accessibility.AccessibilityEvent;

import java.lang.ref.WeakReference;
import java.util.HashSet;
import java.util.Set;

/** The foreground window and accessibility filter share the same main-thread state. */
public final class KeyRelay extends AccessibilityService {
    interface Window {
        boolean observing();
        void inspect(Shortcuts.Stroke stroke);
        boolean microphone();
        void connectionChanged();
    }

    private static WeakReference<Window> current = new WeakReference<>(null);
    private static final Set<Long> presses = new HashSet<>();
    static boolean connected;
    private Shortcuts commands;
    private VoiceBubble bubble;
    private VolumeStrip volume;
    private String foregroundPackage = "";
    private final VoiceTap taps = new VoiceTap();
    private final android.os.Handler main = new android.os.Handler(android.os.Looper.getMainLooper());
    private final Runnable singleTap = () -> {
        taps.clear();
        Window window = current.get();
        if ((window == null || !window.observing()) && bubble != null && !bubble.showing() && commands != null
                && Shortcuts.TALK.equals(commands.target(Shortcuts.MIC))) bubble.press();
    };

    private void cancelTap() {
        taps.clear();
        main.removeCallbacks(singleTap);
    }

    private void voiceTap(KeyEvent event) {
        String target = commands.target(Shortcuts.TV);
        if (!commands.doubleVoice() || target.isEmpty() || bubble.showing()) {
            cancelTap();
            bubble.press();
            return;
        }
        main.removeCallbacks(singleTap);
        if (taps.tap(event.getDeviceId(), event.getEventTime())) commands.perform(target);
        else main.postDelayed(singleTap, VoiceTap.WINDOW_MS);
    }
    private final BroadcastReceiver screenOff = new BroadcastReceiver() {
        @Override public void onReceive(Context context, Intent intent) {
            cancelTap();
            presses.clear();
            if (bubble != null) bubble.dismiss();
            volume.dismiss();
        }
    };

    static void attach(Window screen) { current = new WeakReference<>(screen); }
    static void detach(Window screen) { if (current.get() == screen) current.clear(); }

    @Override public void onCreate() {
        super.onCreate();
        volume = new VolumeStrip(this, true);
        registerReceiver(screenOff, new IntentFilter(Intent.ACTION_SCREEN_OFF));
    }

    @Override protected void onServiceConnected() {
        super.onServiceConnected();
        if (bubble != null) bubble.dismiss();
        commands = new Shortcuts(this);
        bubble = new VoiceBubble(this, commands);
        change(true);
        Microphone.warm(this);
    }

    private void change(boolean state) {
        cancelTap();
        if (!state && bubble != null) {
            bubble.dismiss();
            bubble = null;
            commands = null;
        }
        if (!state) volume.dismiss();
        connected = state;
        presses.clear();
        Window screen = current.get();
        if (screen != null) screen.connectionChanged();
    }

    @Override public boolean onUnbind(Intent intent) {
        change(false);
        return super.onUnbind(intent);
    }

    @Override public void onDestroy() {
        change(false);
        unregisterReceiver(screenOff);
        super.onDestroy();
    }

    @Override public void onAccessibilityEvent(AccessibilityEvent event) {
        if (event.getEventType() != AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED || event.getPackageName() == null) return;
        String name = event.getPackageName().toString();
        if (name.equals("com.android.systemui") || name.equals("android") || name.equals("com.android.packageinstaller")
                || name.equals("com.android.permissioncontroller") || name.equals("com.google.android.packageinstaller")) return;
        if (name.equals(getPackageName())) {
            CharSequence type = event.getClassName();
            if (type == null || !type.toString().endsWith("Activity") || VoiceGrantActivity.class.getName().contentEquals(type))
                return;
        }
        if (!event.isFullScreen()) return;
        if (!name.equals(foregroundPackage)) cancelTap();
        if (bubble != null && bubble.showing() && !foregroundPackage.isEmpty() && !name.equals(foregroundPackage))
            bubble.dismiss();
        foregroundPackage = name;
    }

    @Override public void onInterrupt() {
        cancelTap();
        volume.dismiss();
        presses.clear();
        if (bubble != null) bubble.dismiss();
    }

    @Override protected boolean onKeyEvent(KeyEvent event) {
        return commands != null && route(this, commands, event);
    }

    static boolean route(Context context, Shortcuts commands, KeyEvent event) {
        int key = event.getKeyCode();
        long token = ((long) event.getDeviceId() << 32) | ((long) key << 16) | (event.getScanCode() & 0xffff);
        boolean released = event.getAction() == KeyEvent.ACTION_UP;
        if (event.isCanceled()) {
            boolean handled = presses.remove(token);
            if (context instanceof KeyRelay) ((KeyRelay) context).cancelTap();
            return handled;
        }
        if (released && presses.remove(token)) return true;
        if (event.getAction() == KeyEvent.ACTION_DOWN && event.getRepeatCount() == 0) {
            // A handset can drop the UP when it changes modes. A new press must
            // own its own release, even when we pass it straight to the app.
            presses.remove(token);
            if (presses.size() > 48) presses.clear();
            VoiceTrace.key(event.getDeviceId());
        }
        Window window = current.get();
        boolean inspect = window != null && window.observing();
        if (context instanceof KeyRelay && ((KeyRelay) context).taps.pending() && !released && event.getRepeatCount() == 0
                && (inspect || !Shortcuts.MIC.equals(new Shortcuts.Stroke(event).id))) ((KeyRelay) context).cancelTap();
        if (!inspect && VolumeStrip.key(key) && event.getAction() == KeyEvent.ACTION_DOWN
                && Device.unlocked(context)) {
            if (event.getRepeatCount() > 0 && key == KeyEvent.KEYCODE_VOLUME_MUTE) return presses.contains(token);
            if (!VolumeStrip.adjust(context, key)) return false;
            presses.add(token);
            boolean inline = window instanceof HarborActivity && ((HarborActivity) window).updateVolume();
            if (!inline && context instanceof KeyRelay) ((KeyRelay) context).volume.present();
            else if (!inline) SeaActivity.notice(context, "音量 " + Device.percent(context) + "%");
            return true;
        }
        if (event.getRepeatCount() != 0) return presses.contains(token);
        if (!released && event.getAction() != KeyEvent.ACTION_DOWN) return false;
        VoiceBubble overlay = context instanceof KeyRelay ? ((KeyRelay) context).bubble : null;
        if (!released && !inspect && overlay != null && overlay.handle(key)) {
            presses.add(token);
            return true;
        }
        if (key == KeyEvent.KEYCODE_BACK || key == KeyEvent.KEYCODE_ESCAPE
                || key == KeyEvent.KEYCODE_POWER) return false;
        if (!inspect && key >= KeyEvent.KEYCODE_DPAD_UP && key <= KeyEvent.KEYCODE_DPAD_CENTER) return false;
        if (!inspect && key >= KeyEvent.KEYCODE_A && key <= KeyEvent.KEYCODE_Z) return false;
        Shortcuts.Stroke stroke = new Shortcuts.Stroke(event);
        String id = stroke.bindable ? commands.resolve(stroke.id) : stroke.id;
        boolean home = Shortcuts.HOME.equals(id);
        if (!inspect && released && !home && !Shortcuts.MIC.equals(id) && !Shortcuts.TV.equals(id)) return false;
        if (!inspect && !home && !stroke.bindable) return false;
        if (!Device.unlocked(context)) return false;
        String target = inspect ? "" : commands.target(id);
        if (!inspect && target.isEmpty()) return false;
        if (!released) presses.add(token);
        if (inspect) {
            window.inspect(stroke);
        } else if (Shortcuts.TALK.equals(target)) {
            if (window != null && window.microphone()) return true;
            if (overlay != null && Shortcuts.MIC.equals(id)) ((KeyRelay) context).voiceTap(event);
            else if (overlay != null) overlay.press();
            else commands.perform(target);
        } else {
            if (overlay != null && overlay.showing()) overlay.dismiss();
            commands.perform(target);
        }
        return true;
    }
}
