package cn.tide.tv;

import android.view.KeyEvent;

/** Match the device names that can use the firmware's fallback key layouts. */
final class RemoteKeys {
    static boolean mobile(String name) {
        if (name == null) return false;
        String id = name.replace("_", "").replace("-", "").replace(" ", "");
        return "CMCCVoiceRemote".equalsIgnoreCase(id) || "SKRM9300".equalsIgnoreCase(id);
    }

    static boolean television(int key, int scan, boolean physical, boolean matched) {
        if (key == KeyEvent.KEYCODE_TV) return true;
        if (!physical) return false;
        // Consumer usage mappings can arrive without the Linux KEY_TV scan code.
        if (matched && key == KeyEvent.KEYCODE_STEM_2) return true;
        return (scan == 377 || scan == 378) && (key == KeyEvent.KEYCODE_UNKNOWN
                || key == KeyEvent.KEYCODE_TV_INPUT || key == KeyEvent.KEYCODE_STEM_2);
    }

    private RemoteKeys() { }
}
