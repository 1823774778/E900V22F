package com.e900v22f.suite;

import android.accessibilityservice.AccessibilityService;
import android.accessibilityservice.AccessibilityServiceInfo;
import android.content.Intent;
import android.util.LongSparseArray;
import android.view.KeyEvent;
import android.view.accessibility.AccessibilityEvent;

/** Filter only remote shortcuts. Do not consume a key-up for an unhandled key-down. */
public class VoiceKeyService extends AccessibilityService {
    private boolean factoryScreen;
    private final RemoteKeys.TvPress tvPress = new RemoteKeys.TvPress();
    private final LongSparseArray<Boolean> handled = new LongSparseArray<>();

    @Override protected void onServiceConnected() {
        super.onServiceConnected();
        AccessibilityServiceInfo info = getServiceInfo();
        if (info != null) {
            info.flags |= AccessibilityServiceInfo.FLAG_REQUEST_FILTER_KEY_EVENTS;
            info.eventTypes = AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED;
            info.feedbackType = AccessibilityServiceInfo.FEEDBACK_GENERIC;
            info.notificationTimeout = 0;
            setServiceInfo(info);
        }
        RemoteKeys.connected = true;
        BootTrace.record(this, "voice_service", "connected");
    }

    @Override public boolean onUnbind(Intent intent) {
        RemoteKeys.connected = false;
        onInterrupt();
        return super.onUnbind(intent);
    }

    @Override public void onAccessibilityEvent(AccessibilityEvent e) {
        if (e.getEventType() == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED && e.getPackageName() != null) {
            String pkg = e.getPackageName().toString();
            factoryScreen = "com.skyworth.hwauthplugin".equals(pkg) || "com.skyworth.autotest".equals(pkg);
        }
    }

    @Override public boolean onKeyEvent(KeyEvent e) {
        int k = e.getKeyCode();
        if (RemoteKeys.tv(e)) {
            boolean starts = tvPress.starts(e);
            if (factoryScreen || !RemoteKeys.allowed(this)) return false;
            if (!starts) return true;
            if (RemoteKeys.inspector != null) {
                RemoteKeys.inspector.accept(e);
                return true;
            }
            BootTrace.record(this, "remote_key", KeyEvent.keyCodeToString(k) + "/" + e.getScanCode());
            RemoteKeys.startShortcut(this, RemoteKeys.shortcut(this, e));
            return true;
        }
        long id = ((long) e.getDeviceId() << 32) | (k & 0xffffffffL);
        if (e.getAction() != KeyEvent.ACTION_DOWN || e.getRepeatCount() != 0) {
            boolean consumed = handled.get(id) != null;
            if (e.getAction() == KeyEvent.ACTION_UP) handled.remove(id);
            return consumed;
        }
        handled.remove(id);
        if (factoryScreen || e.isCanceled()) return false;
        boolean voice = RemoteKeys.voice(this, e);
        // The foreground session owns its selected mode, including caller-only dictation.
        if (voice && VoiceAssistantActivity.visible && RemoteKeys.inspector == null) return false;
        if (!RemoteKeys.allowed(this)) return false;
        String pkg = voice ? "" : RemoteKeys.shortcut(this,e);
        if (pkg.isEmpty() && !voice && k != KeyEvent.KEYCODE_SETTINGS && k != KeyEvent.KEYCODE_HOME
                && (RemoteKeys.inspector == null || !RemoteKeys.assignable(this, e))) return false;
        if (RemoteKeys.inspector != null) {
            RemoteKeys.inspector.accept(e);
        } else {
            BootTrace.record(this, "remote_key", KeyEvent.keyCodeToString(k) + "/" + e.getScanCode());
            if (!pkg.isEmpty()) {
                if (!RemoteKeys.open(this,pkg)) return false;
            } else if (voice) {
                if (!RemoteKeys.launch(this, true)) return false;
            } else if (k == KeyEvent.KEYCODE_HOME) {
                if (!BootReceiver.openHome(this)) return false;
            } else {
                Intent settings = new Intent(this, SettingsActivity.class).setAction(android.provider.Settings.ACTION_SETTINGS)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP | Intent.FLAG_ACTIVITY_CLEAR_TOP);
                try { startActivity(settings); } catch (RuntimeException unavailable) { return false; }
            }
        }
        handled.put(id, true);
        return true;
    }

    @Override public void onInterrupt() { handled.clear(); tvPress.clear(); }
}
