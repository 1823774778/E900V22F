package cn.tide.tv;

import java.net.IDN;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** MoreTools publishes HTTPS prefix mirrors in the node list of its server-rendered page. */
final class MirrorDirectory {
    static final String PAGE = "https://www.moretools.app/en/github-proxy";
    private static final Pattern NODE = Pattern.compile(
            "<span\\b[^>]{0,600}\\bfont-mono\\b[^>]{0,600}>\\s*https://([^/\\s<>]{1,253})/?\\s*</span>",
            Pattern.CASE_INSENSITIVE);
    private static final Pattern DNS = Pattern.compile(
            "(?:[a-z0-9](?:[a-z0-9-]{0,61}[a-z0-9])?\\.)+[a-z]{2,63}");

    private MirrorDirectory() {}

    static String normalize(String host) {
        try {
            String key = IDN.toASCII(host, IDN.USE_STD3_ASCII_RULES).toLowerCase(Locale.ROOT);
            if (key.length() <= 253 && DNS.matcher(key).matches() && !key.endsWith(".local")
                    && !key.endsWith(".localhost") && !key.endsWith(".internal")
                    && !key.equals("github.com") && !key.equals("www.moretools.app")) return key;
        } catch (IllegalArgumentException invalid) {
            // Ignore a malformed row, preserving the remaining nodes.
        }
        return "";
    }

    static List<String> fromPage(String html) {
        Matcher matcher = NODE.matcher(html);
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

    static String label(String name) { return name.isEmpty() ? "GitHub 直连" : name; }
}
