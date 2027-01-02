package cn.tide.tv;

import android.view.KeyEvent;
import org.junit.Test;
import static org.junit.Assert.*;

public class RemoteKeysTest {
    private static boolean television(int key, int scan, boolean physical, boolean matched) {
        return RemoteKeys.television(key, scan, physical, matched, matched);
    }

    @Test public void unlistedRemotesNeedAnExplicitTvScanAndAnEligibleKey() {
        for (int scan : new int[]{377, 378}) {
            for (int key : new int[]{KeyEvent.KEYCODE_F7, KeyEvent.KEYCODE_GUIDE,
                    KeyEvent.KEYCODE_PROG_BLUE, KeyEvent.KEYCODE_INFO, KeyEvent.KEYCODE_TV_CONTENTS_MENU}) {
                assertTrue(RemoteKeys.television(key, scan, true, false, true));
                assertFalse(RemoteKeys.television(key, 0, true, false, true));
                assertFalse(RemoteKeys.television(key, scan, true, false, false));
                assertFalse(RemoteKeys.television(key, scan, false, false, true));
            }
            for (int key : new int[]{KeyEvent.KEYCODE_HOME, KeyEvent.KEYCODE_VOLUME_UP,
                    KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_BACK, KeyEvent.KEYCODE_POWER,
                    KeyEvent.KEYCODE_TV_POWER, KeyEvent.KEYCODE_VOICE_ASSIST})
                assertFalse(RemoteKeys.television(key, scan, true, true, true));
        }
    }

    @Test public void mobileRemotesAndConsumerUsagesMatchWithoutReassigningPowerOrInput() {
        assertTrue(RemoteKeys.mobile("SK-RM9300"));
        assertTrue(RemoteKeys.mobile("SK_RM9300"));
        assertTrue(RemoteKeys.mobile("SKRM9300"));
        assertTrue(RemoteKeys.mobile("cmcc_voice_remote"));
        assertFalse(RemoteKeys.mobile("External Keyboard"));
        assertFalse(RemoteKeys.mobile(null));
        assertTrue(television(KeyEvent.KEYCODE_TV, 0, false, false));
        assertTrue(television(KeyEvent.KEYCODE_STEM_2, 0, true, true));
        assertTrue(television(KeyEvent.KEYCODE_STEM_2, 512, true, true));
        assertFalse(television(KeyEvent.KEYCODE_STEM_2, 0, true, false));
        assertFalse(television(KeyEvent.KEYCODE_STEM_2, 0, false, true));
        for (int scan : new int[]{377, 378}) {
            assertTrue(television(KeyEvent.KEYCODE_UNKNOWN, scan, true, false));
            assertTrue(television(KeyEvent.KEYCODE_TV_INPUT, scan, true, true));
            assertFalse(television(KeyEvent.KEYCODE_HOME, scan, true, true));
            assertTrue(television(KeyEvent.KEYCODE_F7, scan, true, true));
            assertTrue(television(KeyEvent.KEYCODE_GUIDE, scan, true, true));
            assertFalse(television(KeyEvent.KEYCODE_F7, scan, true, false));
            assertFalse(television(KeyEvent.KEYCODE_F7, scan, false, true));
            assertFalse(television(KeyEvent.KEYCODE_POWER, scan, true, true));
            assertFalse(television(KeyEvent.KEYCODE_TV_POWER, scan, true, true));
            assertFalse(television(KeyEvent.KEYCODE_VOLUME_DOWN, scan, true, true));
        }
        for (int key : new int[]{KeyEvent.KEYCODE_TV_POWER, KeyEvent.KEYCODE_POWER, KeyEvent.KEYCODE_VOLUME_UP,
                KeyEvent.KEYCODE_TV_INPUT, KeyEvent.KEYCODE_M, KeyEvent.KEYCODE_F5})
            assertFalse(television(key, 0, true, true));
    }
    @Test public void hiddenOrFinishedAssistantNeverConsumesConfirm() {
        assertFalse(VoiceBubble.consumesConfirm(false, true, false));
        assertFalse(VoiceBubble.consumesConfirm(false, false, true));
        assertFalse(VoiceBubble.consumesConfirm(true, false, false));
        assertTrue(VoiceBubble.consumesConfirm(true, true, false));
        assertTrue(VoiceBubble.consumesConfirm(true, false, true));
    }

    @Test public void doubleTapMustBeOnOneRemoteWithinWindowAndCanBeCancelled() {
        VoiceTap tap = new VoiceTap();
        assertFalse(tap.tap(8, 1200));
        assertTrue(tap.pending());
        assertTrue(tap.tap(8, 1200 + VoiceTap.WINDOW_MS));
        assertFalse(tap.pending());
        assertFalse(tap.tap(8, 1600));
        assertFalse(tap.tap(9, 1700));
        assertFalse(tap.tap(9, 1701 + VoiceTap.WINDOW_MS));
        tap.clear();
        assertFalse(tap.tap(9, 2100));
        assertFalse(tap.tap(9, 2080));
    }
}
