package cn.tide.tv;

import java.net.Inet4Address;
import java.net.Inet6Address;
import java.net.InetAddress;
import java.util.ArrayList;
import java.util.List;

/** Pair values only within one Ethernet interface and one kind of information. */
final class WiredNetwork {
    static final class Pair {
        private final List<String> v4 = new ArrayList<>(), v6 = new ArrayList<>();
        private int globalCount;

        void add(InetAddress address, int prefix) {
            if (address == null || address.isAnyLocalAddress() || address.isLoopbackAddress()) return;
            String value = address.getHostAddress();
            if (prefix >= 0) value += "/" + prefix;
            List<String> family = address instanceof Inet4Address ? v4 : v6;
            if (family.contains(value)) return;
            // Put routable IPv6 addresses above the interface's link-local address.
            if (address instanceof Inet6Address && !address.isLinkLocalAddress()) {
                family.add(globalCount++, value);
            } else family.add(value);
        }

        int rows() { return Math.max(1, Math.max(v4.size(), v6.size())); }

        String text(int row) {
            String missing = row == 0 ? "未获取" : "—";
            return "IPv4   " + (row < v4.size() ? v4.get(row) : missing)
                    + "\nIPv6   " + (row < v6.size() ? v6.get(row) : missing);
        }
    }

    final String name;
    final Pair addresses = new Pair(), gateways = new Pair(), dns = new Pair();

    WiredNetwork(String name) { this.name = name == null ? "以太网" : name; }
}
