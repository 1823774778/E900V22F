package com.e900v22f.suite;

import android.accessibilityservice.AccessibilityService;
import android.content.Intent;
import android.view.KeyEvent;
import android.view.accessibility.AccessibilityEvent;

/** Receives the remote's VOICE_ASSIST / SEARCH / SETTINGS keys globally. */
public class VoiceKeyService extends AccessibilityService {
    @Override public void onAccessibilityEvent(AccessibilityEvent e) {}

    @Override public boolean onKeyEvent(KeyEvent e) {
        int k = e.getKeyCode();
        boolean voice = k == KeyEvent.KEYCODE_VOICE_ASSIST || k == KeyEvent.KEYCODE_SEARCH
                || k == KeyEvent.KEYCODE_ASSIST || k == KeyEvent.KEYCODE_BUTTON_3
                || k == KeyEvent.KEYCODE_MICMUTE;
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
