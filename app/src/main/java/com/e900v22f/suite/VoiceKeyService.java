package com.e900v22f.suite;

import android.accessibilityservice.AccessibilityService;
import android.content.Intent;
import android.view.KeyEvent;
import android.view.accessibility.AccessibilityEvent;

/** Route HOME before the vendor policy dispatches it to the absent IPTV app. */
public class VoiceKeyService extends AccessibilityService {
    private boolean factoryScreen;
    private boolean homeHandled;

    @Override public void onAccessibilityEvent(AccessibilityEvent e) {
        if (e.getEventType() == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED && e.getPackageName() != null) {
            String pkg = e.getPackageName().toString();
            factoryScreen = "com.skyworth.hwauthplugin".equals(pkg) || "com.skyworth.autotest".equals(pkg);
        }
    }

    @Override public boolean onKeyEvent(KeyEvent e) {
        int k = e.getKeyCode();
        if (k == KeyEvent.KEYCODE_HOME) {
            if (e.getAction() == KeyEvent.ACTION_DOWN && e.getRepeatCount() == 0) {
                homeHandled = !factoryScreen && !getSystemService(android.app.KeyguardManager.class).isKeyguardLocked()
                        && BootReceiver.openHome(this);
            }
            boolean handled = homeHandled;
            if (e.getAction() == KeyEvent.ACTION_UP) homeHandled = false;
            return handled;
        }
        boolean voice = k == KeyEvent.KEYCODE_VOICE_ASSIST || k == KeyEvent.KEYCODE_SEARCH
                || k == KeyEvent.KEYCODE_ASSIST || k == KeyEvent.KEYCODE_BUTTON_3
                || k == KeyEvent.KEYCODE_MUTE;
        boolean settingsKey = k == KeyEvent.KEYCODE_SETTINGS;
        if (!voice && !settingsKey) return super.onKeyEvent(e);
        if (e.getAction() == KeyEvent.ACTION_DOWN && e.getRepeatCount() == 0) {
            Intent intent = new Intent(this, voice ? VoiceAssistantActivity.class : SettingsActivity.class);
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP);
            try { startActivity(intent); } catch (Exception ignored) {}
        }
        return true;
    }

    @Override public void onInterrupt() {}
}
