package cn.tide.tv;

import java.net.IDN;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Read the node data published by github.akams.cn without executing its scripts. */
final class MirrorDirectory {
    static final String DEFAULT = "ghproxy.felicity.land";
    static final String SOURCE = "https://raw.githubusercontent.com/hubporg/ghproxy-next/main/components/nodes.ts";
    private static final Pattern NODE = Pattern.compile(
            "(?m)^[ \\t]*\\{\\s*label:\\s*\"(?:contribute|search)\",\\s*value:\\s*\"([^\"\\s]{1,253})\"\\s*\\},?\\s*$");
    private static final Pattern DNS = Pattern.compile(
            "(?:[a-z0-9](?:[a-z0-9-]{0,61}[a-z0-9])?\\.)+[a-z]{2,63}");

    private MirrorDirectory() {}

    static String normalize(String host) {
        try {
            String key = IDN.toASCII(host, IDN.USE_STD3_ASCII_RULES).toLowerCase(Locale.ROOT);
            if (key.length() <= 253 && DNS.matcher(key).matches() && !key.endsWith(".local")
                    && !key.endsWith(".localhost") && !key.endsWith(".internal")
                    && !key.equals("github.com") && !key.equals("github.akams.cn")) return key;
        } catch (IllegalArgumentException invalid) {
            // Ignore a malformed row, preserving the remaining nodes.
        }
        return "";
    }

    static List<String> fromSource(String source) {
        if (!source.contains("export const PROXY_NODES")) return new ArrayList<>();
        Matcher matcher = NODE.matcher(source);
        Set<String> names = new LinkedHashSet<>();
        while (matcher.find() && names.size() < 256) {
            String key = normalize(matcher.group(1));
            if (!key.isEmpty()) names.add(key);
        }
        return new ArrayList<>(names);
    }

    static List<String> fromCache(String cache) {
        Set<String> names = new LinkedHashSet<>();
        for (String name : cache.split("\\s+")) {
            String key = normalize(name);
            if (!key.isEmpty()) names.add(key);
        }
        return new ArrayList<>(names);
    }

    static final class Measurement {
        final long latencyMs;
        final double mibPerSecond;

        Measurement(long latencyMs, double mibPerSecond) {
            this.latencyMs = latencyMs;
            this.mibPerSecond = mibPerSecond;
        }

        String display() {
            return String.format(Locale.ROOT, "%d ms  ·  %.2f MiB/s", latencyMs, mibPerSecond);
        }
    }

    static void fastestFirst(List<String> names, Map<String, Measurement> results) {
        names.sort((left, right) -> {
            Measurement a = results.get(left);
            Measurement b = results.get(right);
            if (a == null && b == null) return Boolean.compare(results.containsKey(left), results.containsKey(right));
            if (a == null) return 1;
            if (b == null) return -1;
            int speed = Double.compare(b.mibPerSecond, a.mibPerSecond);
            return speed != 0 ? speed : Long.compare(a.latencyMs, b.latencyMs);
        });
    }

    static String label(String name) { return name.isEmpty() ? "GitHub 直连" : name; }
}
