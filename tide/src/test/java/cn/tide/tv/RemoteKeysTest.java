package cn.tide.tv;

import android.view.KeyEvent;
import org.junit.Test;
import static org.junit.Assert.*;

public class RemoteKeysTest {
    @Test public void mobileRemotesAndConsumerUsagesMatchWithoutReassigningPowerOrInput() {
        assertTrue(RemoteKeys.mobile("SK-RM9300"));
        assertTrue(RemoteKeys.mobile("cmcc_voice_remote"));
        assertFalse(RemoteKeys.mobile("External Keyboard"));
        assertFalse(RemoteKeys.mobile(null));
        assertTrue(RemoteKeys.television(KeyEvent.KEYCODE_TV, 0, false, false));
        assertTrue(RemoteKeys.television(KeyEvent.KEYCODE_STEM_2, 0, true, true));
        assertTrue(RemoteKeys.television(KeyEvent.KEYCODE_STEM_2, 512, true, true));
        assertFalse(RemoteKeys.television(KeyEvent.KEYCODE_STEM_2, 0, true, false));
        assertFalse(RemoteKeys.television(KeyEvent.KEYCODE_STEM_2, 0, false, true));
        for (int scan : new int[]{377, 378}) {
            assertTrue(RemoteKeys.television(KeyEvent.KEYCODE_UNKNOWN, scan, true, false));
            assertTrue(RemoteKeys.television(KeyEvent.KEYCODE_TV_INPUT, scan, true, true));
            assertFalse(RemoteKeys.television(KeyEvent.KEYCODE_HOME, scan, true, true));
        }
        for (int key : new int[]{KeyEvent.KEYCODE_TV_POWER, KeyEvent.KEYCODE_POWER, KeyEvent.KEYCODE_VOLUME_UP,
                KeyEvent.KEYCODE_TV_INPUT, KeyEvent.KEYCODE_M, KeyEvent.KEYCODE_F5})
            assertFalse(RemoteKeys.television(key, 0, true, true));
    }
}
