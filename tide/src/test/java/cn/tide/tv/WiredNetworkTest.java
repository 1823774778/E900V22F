package cn.tide.tv;

import java.net.InetAddress;
import org.junit.Test;
import static org.junit.Assert.*;

public class WiredNetworkTest {
    @Test public void displayKeepsBothFamiliesAndExtraAddressesOnTheCorrectInterface() throws Exception {
        WiredNetwork first = new WiredNetwork("eth0");
        WiredNetwork other = new WiredNetwork("eth1");
        InetAddress v6 = InetAddress.getByName("2001:db8::17");
        InetAddress local = InetAddress.getByName("fe80::17");
        first.addresses.add(local, 64);
        first.addresses.add(v6, 64);
        first.addresses.add(v6, 64);
        first.addresses.add(InetAddress.getByName("192.0.2.3"), 24);
        assertEquals(2, first.addresses.rows());
        assertEquals("IPv4   192.0.2.3/24\nIPv6   " + v6.getHostAddress() + "/64", first.addresses.text(0));
        assertTrue(first.addresses.text(1).contains(local.getHostAddress() + "/64"));
        assertFalse(first.addresses.text(1).contains("192.0.2.3"));
        assertEquals("IPv4   未获取\nIPv6   未获取", other.addresses.text(0));
    }

    @Test public void singleStackMissingGatewaysAndMultipleDnsServers() throws Exception {
        WiredNetwork wired = new WiredNetwork(null);
        wired.gateways.add(null, -1);
        wired.gateways.add(InetAddress.getByName("0.0.0.0"), -1);
        wired.gateways.add(InetAddress.getByName("::"), -1);
        assertEquals("IPv4   未获取\nIPv6   未获取", wired.gateways.text(0));
        wired.dns.add(InetAddress.getByName("192.0.2.1"), -1);
        wired.dns.add(InetAddress.getByName("192.0.2.2"), -1);
        assertEquals(2, wired.dns.rows());
        assertEquals("IPv4   192.0.2.1\nIPv6   未获取", wired.dns.text(0));
        assertTrue(wired.dns.text(1).startsWith("IPv4   192.0.2.2"));
        wired.addresses.add(InetAddress.getByName("2001:db8::4"), 64);
        assertTrue(wired.addresses.text(0).startsWith("IPv4   未获取\nIPv6   2001:db8:"));
    }
}
