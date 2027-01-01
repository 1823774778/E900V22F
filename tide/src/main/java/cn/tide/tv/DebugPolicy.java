package cn.tide.tv;

final class DebugPolicy {
    static int port(String temporary, String persistent) {
        String text = temporary.isEmpty() ? persistent : temporary;
        if (!text.matches("[0-9]{1,5}")) return 0;
        int value = Integer.parseInt(text);
        return value <= 65535 ? value : 0;
    }

    static boolean local(String address) {
        String[] parts = address.split("\\.", -1);
        if (parts.length != 4) return false;
        for (String part : parts)
            if (!part.matches("[0-9]{1,3}") || Integer.parseInt(part) > 255) return false;
        int first = Integer.parseInt(parts[0]), second = Integer.parseInt(parts[1]);
        return first == 10 || first == 192 && second == 168 || first == 172 && second >= 16 && second <= 31;
    }
}
