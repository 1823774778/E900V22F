package cn.tide.tv;

import android.view.KeyEvent;

/** Match the device names that can use the firmware's fallback key layouts. */
final class RemoteKeys {
    static boolean mobile(String name) {
        if (name == null) return false;
        String id = name.replace("_", "").replace("-", "").replace(" ", "");
        return "CMCCVoiceRemote".equalsIgnoreCase(id) || "SKRM9300".equalsIgnoreCase(id);
    }

    static boolean television(int key, int scan, boolean physical, boolean matched, boolean remote) {
        if (key == KeyEvent.KEYCODE_TV) return true;
        if (!physical) return false;
        // Consumer usage mappings can arrive without the Linux KEY_TV scan code.
        if (matched && key == KeyEvent.KEYCODE_STEM_2) return true;
        // Linux KEY_TV / KEY_TV2 can arrive as an application function key on
        // carrier layouts. Do not repurpose normal F-keys, TV power or navigation.
        if (remote && (scan == 377 || scan == 378)
                && ((key >= KeyEvent.KEYCODE_F1 && key <= KeyEvent.KEYCODE_F12)
                || (key >= KeyEvent.KEYCODE_PROG_RED && key <= KeyEvent.KEYCODE_PROG_BLUE)
                || key == KeyEvent.KEYCODE_GUIDE || key == KeyEvent.KEYCODE_DVR
                || key == KeyEvent.KEYCODE_INFO || key == KeyEvent.KEYCODE_TV_CONTENTS_MENU)) return true;
        return (scan == 377 || scan == 378) && (key == KeyEvent.KEYCODE_UNKNOWN
                || key == KeyEvent.KEYCODE_TV_INPUT || key == KeyEvent.KEYCODE_STEM_2);
    }

    private RemoteKeys() { }
}
