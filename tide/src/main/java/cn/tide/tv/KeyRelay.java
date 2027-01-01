package cn.tide.tv;

import android.accessibilityservice.AccessibilityService;
import android.content.Context;
import android.content.Intent;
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

    static void attach(Window screen) { current = new WeakReference<>(screen); }
    static void detach(Window screen) { if (current.get() == screen) current.clear(); }

    @Override protected void onServiceConnected() {
        commands = new Shortcuts(this);
        change(true);
    }

    private void change(boolean state) {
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
        super.onDestroy();
    }

    @Override public void onAccessibilityEvent(AccessibilityEvent event) {}
    @Override public void onInterrupt() { presses.clear(); }

    @Override protected boolean onKeyEvent(KeyEvent event) {
        return commands != null && route(this, commands, event);
    }

    static boolean route(Context context, Shortcuts commands, KeyEvent event) {
        int key = event.getKeyCode();
        if (key == KeyEvent.KEYCODE_BACK || key == KeyEvent.KEYCODE_ESCAPE
                || key == KeyEvent.KEYCODE_POWER || key == KeyEvent.KEYCODE_HOME) return false;
        long token = ((long) event.getDeviceId() << 32) | ((long) key << 16) | (event.getScanCode() & 0xffff);
        boolean released = event.getAction() == KeyEvent.ACTION_UP;
        if (released && presses.remove(token)) return true;
        if (event.isCanceled()) return false;
        if (event.getRepeatCount() != 0) return presses.contains(token);
        if (!released && event.getAction() != KeyEvent.ACTION_DOWN) return false;
        Window window = current.get();
        boolean inspect = window != null && window.observing();
        if (!inspect && key >= KeyEvent.KEYCODE_DPAD_UP && key <= KeyEvent.KEYCODE_DPAD_CENTER) return false;
        if (!inspect && key >= KeyEvent.KEYCODE_A && key <= KeyEvent.KEYCODE_Z) return false;
        Shortcuts.Stroke stroke = new Shortcuts.Stroke(event);
        if (released && !Shortcuts.TV.equals(stroke.id)) return false;
        if (!inspect && !stroke.bindable) return false;
        if (!Device.unlocked(context)) return false;
        String target = inspect ? "" : commands.target(stroke.id);
        if (!inspect && target.isEmpty()) return false;
        if (!released) {
            if (presses.size() > 48) presses.clear();
            presses.add(token);
        }
        if (inspect) window.inspect(stroke);
        else if (!Shortcuts.TALK.equals(target) || window == null || !window.microphone()) commands.perform(target);
        return true;
    }
}
