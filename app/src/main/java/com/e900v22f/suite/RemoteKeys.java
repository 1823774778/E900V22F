package com.e900v22f.suite;

import android.app.KeyguardManager;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.os.SystemClock;
import android.view.InputDevice;
import android.view.KeyEvent;

/** Physical key dispatch is separate from exported assistant intents. */
final class RemoteKeys {
    interface Inspector { void accept(KeyEvent event); }
    static Inspector inspector;
    static boolean connected;
    private static long lastLaunch = -1000;
    private static final String CUSTOM = "custom-voice-key";
    private RemoteKeys() {}

    private static SharedPreferences prefs(Context c) {
        return c.getSharedPreferences("remote", Context.MODE_PRIVATE);
    }

    static String custom(Context c) { return prefs(c).getString(CUSTOM, ""); }

    static void bind(Context c, String key) { prefs(c).edit().putString(CUSTOM, key).apply(); }

    static boolean allowed(Context c) {
        KeyguardManager lock = c.getSystemService(KeyguardManager.class);
        return BootReceiver.unlocked(c) && (lock == null || !lock.isKeyguardLocked());
    }

    // The Skyworth CMCC remote advertises a full keyboard (including gamepad keys).
    // Match the physical device AND its mic scan. Never treat desktop F12/F5 as speech.
    static boolean cmcc(String name) {
        return name != null && "CMCC_Voice_Remote".equalsIgnoreCase(name.trim().replace(' ', '_').replace('-', '_'));
    }

    static InputDevice cmccDevice() {
        for (int id : InputDevice.getDeviceIds()) {
            InputDevice d = InputDevice.getDevice(id);
            if (d != null && !d.isVirtual() && cmcc(d.getName())) return d;
        }
        return null;
    }

    private static boolean cmccMic(KeyEvent event) {
        if (event.getScanCode() != 63) return false;
        int key = event.getKeyCode();
        // 8188 maps 63 to F12. A generic layout maps it to F5. Some versions
        // already have a targeted STEM_3 layout or pass the raw scancode.
        if (key != KeyEvent.KEYCODE_F12 && key != KeyEvent.KEYCODE_F5
                && key != KeyEvent.KEYCODE_STEM_3 && key != KeyEvent.KEYCODE_UNKNOWN) return false;
        InputDevice d = event.getDevice();
        return d != null && !d.isVirtual() && cmcc(d.getName());
    }

    static String signature(KeyEvent event) {
        InputDevice d = event.getDevice();
        if (d == null || d.isVirtual()) return "";
        String device = d.getVendorId() + "/" + d.getProductId();
        // Keep a learned mic across layout changes and Bluetooth reconnects.
        if (cmccMic(event)) return "cmcc/" + device + "/63";
        if (d.getProductId() == 0 && d.getVendorId() == 0) device = "input/" + d.getDescriptor().hashCode();
        return device + "/" + event.getKeyCode() + "/" + event.getScanCode();
    }

    static boolean canLearn(KeyEvent e) {
        int key = e.getKeyCode();
        if (reserved(key) || tv(e) || signature(e).isEmpty()) return false;
        if (cmccMic(e)) return true;
        if (keyboardOrGamepad(e)) return false;
        return key != KeyEvent.KEYCODE_UNKNOWN || e.getScanCode() > 0;
    }

    private static boolean reserved(int key) {
        if (key >= KeyEvent.KEYCODE_0 && key <= KeyEvent.KEYCODE_POUND) return true;
        if (key >= KeyEvent.KEYCODE_DPAD_UP && key <= KeyEvent.KEYCODE_DPAD_CENTER) return true;
        switch (key) {
            case KeyEvent.KEYCODE_HOME: case KeyEvent.KEYCODE_BACK: case KeyEvent.KEYCODE_ESCAPE:
            case KeyEvent.KEYCODE_MENU: case KeyEvent.KEYCODE_SETTINGS: case KeyEvent.KEYCODE_ENTER:
            case KeyEvent.KEYCODE_NUMPAD_ENTER: case KeyEvent.KEYCODE_POWER: case KeyEvent.KEYCODE_TV_POWER:
            case KeyEvent.KEYCODE_STB_POWER: case KeyEvent.KEYCODE_SLEEP: case KeyEvent.KEYCODE_WAKEUP:
            case KeyEvent.KEYCODE_VOLUME_UP: case KeyEvent.KEYCODE_VOLUME_DOWN: case KeyEvent.KEYCODE_MUTE:
            case KeyEvent.KEYCODE_VOLUME_MUTE: case KeyEvent.KEYCODE_CHANNEL_UP: case KeyEvent.KEYCODE_CHANNEL_DOWN:
                return true;
            default: return false;
        }
    }

    private static boolean keyboardOrGamepad(KeyEvent e) {
        InputDevice device = e.getDevice();
        return device != null && !device.isVirtual() && (device.getKeyboardType() == InputDevice.KEYBOARD_TYPE_ALPHABETIC
                || device.supportsSource(InputDevice.SOURCE_GAMEPAD) || device.supportsSource(InputDevice.SOURCE_JOYSTICK));
    }

    static boolean voice(Context c, KeyEvent e) {
        int key = e.getKeyCode();
        if (reserved(key) || tv(e)) return false;
        if (cmccMic(e)) return true;
        if (key == KeyEvent.KEYCODE_VOICE_ASSIST || key == KeyEvent.KEYCODE_ASSIST
                || key == KeyEvent.KEYCODE_STEM_3) return true;
        if (keyboardOrGamepad(e)) return false;
        if (key == KeyEvent.KEYCODE_SEARCH || key == KeyEvent.KEYCODE_BUTTON_3
                || e.getScanCode() == 217 || e.getScanCode() == 194 || e.getScanCode() == 582) return true;
        String custom = custom(c);
        return !custom.isEmpty() && custom.equals(signature(e));
    }

    static boolean launch(Context c, boolean listen) {
        if (!allowed(c)) return false;
        long now = SystemClock.uptimeMillis();
        if (listen && now - lastLaunch < 350) return true;
        Intent intent = new Intent(c, listen ? VoiceOrbActivity.class : VoiceAssistantActivity.class)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        if (listen) intent.putExtra(VoiceAssistantActivity.EXTRA_AUTO_START, true);
        try {
            c.startActivity(intent);
            if (listen) lastLaunch = now;
            return true;
        } catch (RuntimeException e) { return false; }
    }

    static final String LIVE = "com.htwmedia.htv";

    static String shortcutTarget(Context context, String id) {
        String fallback = "TV".equals(id) ? LIVE : "";
        String target = prefs(context).getString(SHORTCUT + id, fallback);
        return "com.e900v22f.live".equals(target) ? LIVE : target;
    }
    static final String SHORTCUT = "shortcut/";
    static boolean tv(KeyEvent e) {
        if (e.getKeyCode() == KeyEvent.KEYCODE_TV) return true;
        if (e.getKeyCode() != KeyEvent.KEYCODE_UNKNOWN
                || (e.getScanCode() != 377 && e.getScanCode() != 378)) return false;
        InputDevice device = e.getDevice();
        return device != null && !device.isVirtual()
                && (cmcc(device.getName()) || !keyboardOrGamepad(e));
    }

    // A few bridges send a release without a press. Track presses per input device
    // so releasing TV after closing the learning dialog cannot open the app.
    static final class TvPress {
        private final android.util.SparseBooleanArray pressed = new android.util.SparseBooleanArray();

        boolean starts(KeyEvent e) {
            int device = e.getDeviceId();
            if (e.getAction() == KeyEvent.ACTION_UP) {
                boolean paired = pressed.get(device);
                pressed.delete(device);
                return !paired && !e.isCanceled() && e.getRepeatCount() == 0;
            }
            if (e.getAction() != KeyEvent.ACTION_DOWN) return false;
            pressed.put(device, true);
            return !e.isCanceled() && e.getRepeatCount() == 0;
        }

        void clear() { pressed.clear(); }
    }

    private static final TvPress foregroundTv = new TvPress();

    static String shortcutId(KeyEvent e) {
        return tv(e) ? "TV" : signature(e);
    }

    static String shortcutId(Context c, KeyEvent e) {
        String original = signature(e);
        if (!original.isEmpty() && prefs(c).contains(SHORTCUT + original)) return original;
        return shortcutId(e);
    }

    static boolean assignable(Context c, KeyEvent e) {
        if (tv(e)) return true;
        InputDevice d = e.getDevice();
        if (d == null || d.isVirtual() || reserved(e.getKeyCode()) || voice(c,e)) return false;
        return canLearn(e) || (cmcc(d.getName())
                && e.getScanCode() > 0 && e.getScanCode() != 63);
    }

    static String shortcut(Context c, KeyEvent e) {
        if (tv(e)) return shortcutTarget(c, shortcutId(c, e));
        if (!assignable(c,e)) return "";
        return shortcutTarget(c, signature(e));
    }

    static boolean open(Context c, String pkg) {
        if (pkg.isEmpty() || !allowed(c)) return false;
        try {
            Intent i = c.getPackageManager().getLeanbackLaunchIntentForPackage(pkg);
            if (i == null) i = c.getPackageManager().getLaunchIntentForPackage(pkg);
            if (i == null || i.getComponent() == null || !pkg.equals(i.getComponent().getPackageName())) return false;
            c.startActivity(i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED));
            return true;
        } catch (RuntimeException e) { return false; }
    }

    static void startShortcut(Context c, String pkg) {
        if (!open(c, pkg)) {
            android.widget.Toast.makeText(c, "无法启动绑定应用，请检查安装或重新绑定", android.widget.Toast.LENGTH_LONG).show();
        }
    }

    static boolean foreground(Context c, KeyEvent e) {
        if (!BootReceiver.unlocked(c)) return false;
        if (tv(e)) {
            if (!foregroundTv.starts(e)) return true;
            if (inspector != null) inspector.accept(e);
            else if (allowed(c)) startShortcut(c, shortcut(c, e));
            return true;
        }
        if (inspector != null) return false;
        if (!connected) {
            String pkg = shortcut(c,e);
            if (!pkg.isEmpty()) return e.getAction()!=KeyEvent.ACTION_DOWN || e.getRepeatCount()!=0 || e.isCanceled() || open(c,pkg);
        }
        if (!voice(c, e)) return false;
        return e.getAction() != KeyEvent.ACTION_DOWN || e.isCanceled() || e.getRepeatCount() != 0 || launch(c, true);
    }
}
