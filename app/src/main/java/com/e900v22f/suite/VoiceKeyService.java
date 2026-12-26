package com.e900v22f.suite;

import android.accessibilityservice.AccessibilityService;
import android.content.Intent;
import android.util.SparseBooleanArray;
import android.view.KeyEvent;
import android.view.accessibility.AccessibilityEvent;

/** Route HOME before the vendor policy dispatches it to the absent IPTV app. */
public class VoiceKeyService extends AccessibilityService {
    private boolean factoryScreen;
    private final SparseBooleanArray handled = new SparseBooleanArray();

    @Override public void onAccessibilityEvent(AccessibilityEvent e) {
        if (e.getEventType() == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED && e.getPackageName() != null) {
            String pkg = e.getPackageName().toString();
            factoryScreen = "com.skyworth.hwauthplugin".equals(pkg) || "com.skyworth.autotest".equals(pkg);
        }
    }

    @Override public boolean onKeyEvent(KeyEvent e) {
        int k = e.getKeyCode();
        // Leave both KEYCODE_MUTE and KEYCODE_VOLUME_MUTE to Android.
        boolean voice = k == KeyEvent.KEYCODE_VOICE_ASSIST || k == KeyEvent.KEYCODE_SEARCH
                || k == KeyEvent.KEYCODE_ASSIST || k == KeyEvent.KEYCODE_BUTTON_3;
        if (!voice && k != KeyEvent.KEYCODE_SETTINGS && k != KeyEvent.KEYCODE_HOME) return super.onKeyEvent(e);
        if (e.getAction() != KeyEvent.ACTION_DOWN || e.getRepeatCount() != 0) {
            boolean consumed = handled.get(k);
            if (e.getAction() == KeyEvent.ACTION_UP) handled.delete(k);
            return consumed;
        }
        handled.delete(k);
        BootTrace.record(this, "remote_key", KeyEvent.keyCodeToString(k));
        if (factoryScreen || getSystemService(android.app.KeyguardManager.class).isKeyguardLocked()) return false;
        if (k == KeyEvent.KEYCODE_HOME) {
            if (!BootReceiver.openHome(this)) return false;
        } else {
            Intent intent = new Intent(this, voice ? VoiceAssistantActivity.class : SettingsActivity.class);
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP);
            try { startActivity(intent); } catch (RuntimeException e1) { return false; }
        }
        handled.put(k, true);
        return true;
    }

    @Override public void onInterrupt() {}
}
