package com.e900v22f.suite;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.KeyFactory;
import java.security.Signature;
import java.security.spec.X509EncodedKeySpec;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Locale;

final class VoiceFacts {
    static final ZoneOffset ZONE = ZoneOffset.ofHours(8);
    private static final DateTimeFormatter CLOCK = DateTimeFormatter.ofPattern("MM月dd日 HH:mm", Locale.CHINA);
    static final String DOMAIN = "E900-VOICE-1\n";
    final String text, speech, source;

    VoiceFacts(String text, String speech, String source) {
        this.text = text;
        this.speech = speech;
        this.source = source;
    }

    static JSONObject verify(byte[] response, byte[] key, long now) throws Exception {
        if (response.length > 16384) throw new IOException();
        JSONObject envelope = new JSONObject(new String(response, StandardCharsets.UTF_8));
        byte[] data = Base64.getDecoder().decode(envelope.getString("data"));
        byte[] signature = Base64.getDecoder().decode(envelope.getString("signature"));
        Signature rsa = Signature.getInstance("SHA256withRSA");
        rsa.initVerify(KeyFactory.getInstance("RSA").generatePublic(new X509EncodedKeySpec(key)));
        rsa.update(data);
        if (signature.length != 384 || !rsa.verify(signature)) throw new IOException();
        String signed = new String(data, StandardCharsets.UTF_8);
        if (!signed.startsWith(DOMAIN)) throw new IOException();
        JSONObject root = new JSONObject(signed.substring(DOMAIN.length()));
        long at = root.getLong("generated");
        if (at < now - 3600 || at > now + 300) throw new IOException();
        return root;
    }

    private static String condition(int code) throws IOException {
        switch (code) {
            case 0: return "晴";
            case 1: return "大部晴朗";
            case 2: return "多云";
            case 3: return "阴";
            case 45: case 48: return "有雾";
            case 51: case 53: case 55: return "毛毛雨";
            case 56: case 57: case 66: case 67: return "冻雨";
            case 61: return "小雨";
            case 63: return "中雨";
            case 65: return "大雨";
            case 71: case 73: case 75: case 77: return "有雪";
            case 80: case 81: case 82: return "阵雨";
            case 85: case 86: return "阵雪";
            case 95: return "雷阵雨";
            case 96: case 99: return "雷雨伴有冰雹";
            default: throw new IOException();
        }
    }

    private static int degrees(double value) throws IOException {
        if (!Double.isFinite(value) || value < -90 || value > 65) throw new IOException();
        return (int)Math.round(value);
    }

    static List<VoiceFacts> weather(JSONObject root, String city, int day, long now) throws Exception {
        JSONObject daily = root.getJSONObject("daily"), current = root.getJSONObject("current");
        LocalDate today = Instant.ofEpochSecond(now).atOffset(ZONE).toLocalDate();
        LocalDateTime at = LocalDateTime.parse(current.getString("time"));
        if (day < 0 || day > 2 || !today.plusDays(day).toString().equals(daily.getJSONArray("time").getString(day))
                || at.toEpochSecond(ZONE) < now-5400 || at.toEpochSecond(ZONE) > now+900) throw new IOException();
        int low = degrees(daily.getJSONArray("temperature_2m_min").getDouble(day));
        int high = degrees(daily.getJSONArray("temperature_2m_max").getDouble(day));
        if (low > high) throw new IOException();
        String outlook = condition(daily.getJSONArray("weather_code").getInt(day));
        String label = city + new String[]{"今天", "明天", "后天"}[day];
        String actual = day == 0 ? "，现在" + condition(current.getInt("weather_code"))
                + degrees(current.getDouble("temperature_2m")) + "度" : "";
        String answer = label + outlook + actual + "，" + low + "到" + high + "度";
        return java.util.Collections.singletonList(new VoiceFacts(answer, answer.replace("-", "零下") + "。",
                "Open-Meteo  ·  " + CLOCK.format(at)));
    }

    static List<VoiceFacts> sunlight(JSONObject root, String city, int day, long now) throws Exception {
        JSONObject daily = root.getJSONObject("daily");
        LocalDate date = Instant.ofEpochSecond(now).atOffset(ZONE).toLocalDate().plusDays(day);
        LocalDateTime rise = LocalDateTime.parse(daily.getJSONArray("sunrise").getString(day));
        LocalDateTime set = LocalDateTime.parse(daily.getJSONArray("sunset").getString(day));
        if (!date.equals(rise.toLocalDate()) || !date.equals(set.toLocalDate()) || !rise.isBefore(set))
            throw new IOException();
        DateTimeFormatter f = DateTimeFormatter.ofPattern("H点mm分", Locale.CHINA);
        return VoiceKnowledge.say(city + new String[]{"今天","明天","后天"}[day] + rise.format(f)
                + "日出，" + set.format(f) + "日落。", "Open-Meteo  ·  北京时间");
    }

    static List<VoiceFacts> news(JSONArray items, long now, String source) throws Exception {
        List<VoiceFacts> result = new ArrayList<>();
        for (int i=0; i<items.length() && result.size()<3; i++) {
            JSONObject row = items.optJSONObject(i);
            if (row == null) continue;
            long at = row.optLong("at", 0);
            String title = row.optString("title", "").trim().replaceAll("\\s+", " ");
            if (at < now-86400 || at > now+300 || title.length() < 4 || title.length() > 60
                    || title.matches(".*[<>\\p{Cc}\\p{Cf}].*") || title.contains("://")
                    || result.stream().anyMatch(entry -> entry.text.equals(title))) continue;
            String time = CLOCK.format(Instant.ofEpochSecond(at).atOffset(ZONE));
            result.add(new VoiceFacts(title, (result.isEmpty() ? "最新消息，" : "") + title + "。", source + "  ·  " + time));
        }
        if (result.isEmpty()) throw new IOException();
        return result;
    }

    static List<VoiceFacts> directNews(String jsonp, long now) throws Exception {
        String data = jsonp.trim().replaceFirst(";$", "");
        if (!data.startsWith("news(") || !data.endsWith(")")) throw new IOException();
        JSONArray entries = new JSONObject(data.substring(5, data.length()-1)).getJSONObject("data").getJSONArray("list");
        JSONArray safe = new JSONArray();
        for (int i=0; i<Math.min(40, entries.length()); i++) {
            JSONObject item = entries.optJSONObject(i);
            if (item == null) continue;
            try {
                long seconds = LocalDateTime.parse(item.getString("focus_date").replace(' ', 'T')).toEpochSecond(ZONE);
                safe.put(new JSONObject().put("at",seconds).put("title",item.getString("title")));
            } catch (java.time.DateTimeException | org.json.JSONException invalid) { /* skip malformed entries */ }
        }
        return news(safe, now, "央视网");
    }
}
