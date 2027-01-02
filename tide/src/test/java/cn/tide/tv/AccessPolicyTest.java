package cn.tide.tv;

import org.junit.Test;
import static org.junit.Assert.*;

public class AccessPolicyTest {
    @Test public void allRuntimePermissionsAreRecognizedFromTheirProtectionLevel() {
        assertTrue(AccessPolicy.permission(1));
        assertTrue(AccessPolicy.permission(1 | 0x1000));
        assertFalse(AccessPolicy.permission(0));
        assertFalse(AccessPolicy.permission(2));
        assertFalse(AccessPolicy.permission(2 | 0x10 | 0x20)); // WRITE_SECURE_SETTINGS
    }

    @Test public void specialAccessDefaultsDependOnTheOperation() {
        assertTrue(AccessPolicy.allowed(0, AccessPolicy.Special.SYSTEM_ALERT_WINDOW, false));
        assertFalse(AccessPolicy.allowed(1, AccessPolicy.Special.SYSTEM_ALERT_WINDOW, true));
        assertFalse(AccessPolicy.allowed(2, AccessPolicy.Special.GET_USAGE_STATS, true));
        assertFalse(AccessPolicy.allowed(3, AccessPolicy.Special.REQUEST_INSTALL_PACKAGES, true));
        assertTrue(AccessPolicy.allowed(3, AccessPolicy.Special.WRITE_SETTINGS, true));
        assertTrue(AccessPolicy.allowed(3, AccessPolicy.Special.PICTURE_IN_PICTURE, false));
        assertFalse(AccessPolicy.allowed(3, AccessPolicy.Special.SYSTEM_ALERT_WINDOW, false));
    }

    @Test public void systemSharedAndOtherUserUidsCannotBeTargets() {
        assertTrue(AccessPolicy.target(10000, null));
        assertTrue(AccessPolicy.target(99999, null));
        assertFalse(AccessPolicy.target(0, null));
        assertFalse(AccessPolicy.target(1000, null));
        assertFalse(AccessPolicy.target(100000, null));
        assertFalse(AccessPolicy.target(10044, "example.shared"));
        assertTrue(AccessPolicy.fixed(4));
        assertTrue(AccessPolicy.fixed(16));
        assertTrue(AccessPolicy.fixed(4 | 1));
        assertFalse(AccessPolicy.fixed(1 | 2));
    }
}
