package com.e900v22f.suite;

/** Launcher labels only. A partial name, alternative transcription or alias always needs OK. */
final class VoiceAppMatch {
    static final int NONE = 0, PARTIAL = 1, ALIAS = 2, EXACT = 3;
    private VoiceAppMatch() {}

    private static String key(String value) {
        return VoiceText.codes(VoiceCommand.normalize(value)).replaceAll("[·._-]", "");
    }

    private static String alias(String name) {
        switch (name) {
            case "b站": case "必站": case "哔哩哔哩": case "bilibili": case "云视听小电视": return "bilibili";
            case "油管": case "优兔": case "youtube": case "youtubetv": return "youtube";
            case "奈飞": case "网飞": case "netflix": return "netflix";
            case "腾讯视频": case "云视听极光": return "腾讯视频";
            case "爱奇艺": case "银河奇异果": return "爱奇艺";
            case "优酷": case "酷喵": case "优酷酷喵影视": return "优酷";
            case "央视影音": case "cctv影音": return "央视影音";
            case "电视桌面": case "halotv": case "halotv电视桌面": case "哈喽电视": return "halotv";
            default: return name;
        }
    }

    static int score(String request, String label) {
        if (label == null || label.isEmpty() || label.length() > 128) return NONE;
        if (VoiceCommand.normalize(request).equals(VoiceCommand.normalize(label))) return EXACT;
        String query = alias(key(request)), name = alias(key(label));
        if (query.length() < 2 || name.length() < 2) return NONE;
        if (name.equals(query)) return ALIAS;
        return name.startsWith(query) || name.endsWith(query) ? PARTIAL : NONE;
    }
}
