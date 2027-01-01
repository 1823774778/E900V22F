package cn.tide.tv;

import org.junit.Test;
import static org.junit.Assert.*;

public class SettingsPolicyTest {
    @Test public void movingAcrossTheViewportPreservesContext() {
        assertEquals(1, PanelWindow.start(0, 8, 40, 8));
        assertEquals(1, PanelWindow.start(1, 7, 40, 8));
        assertEquals(0, PanelWindow.start(1, 0, 40, 8));
        assertEquals(0, PanelWindow.start(32, 2, 3, 8));
        assertEquals(0, PanelWindow.start(5, 0, 0, 7));
        assertEquals(33, PanelWindow.start(0, 39, 40, 7));
    }

    @Test public void networkDebugRequiresPrivateIpv4() {
        for (String address : new String[]{"10.0.0.2", "172.16.0.9", "172.31.255.3", "192.168.1.4"})
            assertTrue(address, DebugPolicy.local(address));
        for (String address : new String[]{"172.15.9.1", "172.32.0.1", "100.64.0.1", "127.0.0.1",
                "10.0.256.1", "10.0.0.", "10.0.1", "198.51.100.1", "::1", "暂未获取 IPv4 地址"})
            assertFalse(address, DebugPolicy.local(address));
    }

    @Test public void temporaryPortOverridesPersistentPortEvenWhenDisabled() {
        assertEquals(0, DebugPolicy.port("-1", "5555"));
        assertEquals(0, DebugPolicy.port("0", "5555"));
        assertEquals(5555, DebugPolicy.port("", "5555"));
        assertEquals(9999, DebugPolicy.port("9999", "5555"));
        assertEquals(0, DebugPolicy.port("65536", ""));
        assertEquals(0, DebugPolicy.port("not a port", ""));
    }
}
