package cn.tide.tv;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.URL;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.ZoneId;

import javax.net.ssl.HttpsURLConnection;

final class Forecast {
    // Keep only the most recent three-day response, in memory, for quick follow-up questions.
    private static volatile Recent recent;
    private volatile HttpsURLConnection connection;
    private volatile boolean stopped;

    static final class Recent {
        private final String city;
        private final String[] days;
        private final long fetched, expires;

        Recent(String city, String resolved, JSONObject forecast, long now) throws JSONException {
            this.city = city;
            fetched = now;
            ZoneId zone = ZoneId.of(forecast.getString("timezone"));
            long midnight = Instant.ofEpochMilli(now).atZone(zone).toLocalDate()
                    .plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli();
            expires = Math.min(now + 600_000L, midnight);
            JSONObject daily = forecast.getJSONObject("daily");
            days = new String[3];
            for (int day = 0; day < days.length; day++) days[day] = describe(resolved, day, daily);
        }

        String get(String place, int day, long now) {
            if (!city.equals(place) || now < fetched || now >= expires || day < 0 || day >= days.length) return null;
            return days[day];
        }
    }

    void stop() {
        stopped = true;
        HttpsURLConnection call = connection;
        if (call != null) call.disconnect();
    }

    static boolean validPlace(String value) {
        return value.matches("[\\p{IsHan}a-zA-Z ·-]{2,28}");
    }

    static int day(String query) {
        if (query.contains("后天")) return 2;
        return query.matches(".*(明天|明早|明日).*") ? 1 : 0;
    }

    static String place(String request, String fallback) {
        String name = request.replaceFirst("^(查一下|查一查|帮我查|查询|看看|查查|查|告诉我|我想知道)", "")
                .replaceAll("(今|明|后)天(?=气(怎么|咋|如何|好不好))", "$1天天")
                .replaceAll("今天|明天|后天|现在|今晚|明早|今日|明日", "")
                .replaceFirst("(会不会|会|有没有|要不要|需要|要|有|的)?(天气|气温|下雨|带伞|下雪|冷不冷|热不热|冷吗|热吗|多少度).*", "")
                .replaceFirst("市$", "");
        if (name.isEmpty() || name.matches("这里|本地|那|呢|怎么样|还有|当地|我这边")) return fallback;
        return validPlace(name) ? name : "";
    }

    private JSONObject read(String url) throws IOException, JSONException {
        HttpsURLConnection call = (HttpsURLConnection) new URL(url).openConnection();
        call.setConnectTimeout(5000);
        call.setReadTimeout(6500);
        call.setUseCaches(false);
        call.setInstanceFollowRedirects(false);
        call.setRequestProperty("User-Agent", "TideTV/1.0 (https://github.com/1823774778/E900V22F)");
        connection = call;
        try {
            if (stopped || call.getResponseCode() != 200) throw new IOException("request failed");
            try (InputStream input = call.getInputStream(); ByteArrayOutputStream data = new ByteArrayOutputStream()) {
                byte[] block = new byte[4096];
                int n;
                while ((n = input.read(block)) != -1) {
                    if (stopped || data.size() + n > 196608) throw new IOException("response rejected");
                    data.write(block, 0, n);
                }
                return new JSONObject(new String(data.toByteArray(), StandardCharsets.UTF_8));
            }
        } finally {
            call.disconnect();
            connection = null;
        }
    }

    String weather(String city, int day) throws Exception {
        Recent cached = recent;
        if (cached != null) {
            String result = cached.get(city, day, System.currentTimeMillis());
            if (result != null) return result;
        }
        JSONObject lookup = read("https://geocoding-api.open-meteo.com/v1/search?language=zh&count=1&name="
                + URLEncoder.encode(city, "UTF-8"));
        JSONArray cities = lookup.optJSONArray("results");
        if (cities == null || cities.length() == 0) return "没有找到这个城市，请试试地级市名称。";
        JSONObject location = cities.getJSONObject(0);
        JSONObject forecast = read("https://api.open-meteo.com/v1/forecast?timezone=auto&forecast_days=3&latitude="
                + location.getDouble("latitude") + "&longitude=" + location.getDouble("longitude")
                + "&daily=weather_code,temperature_2m_max,temperature_2m_min,precipitation_probability_max");
        long now = System.currentTimeMillis();
        try {
            Recent fresh = new Recent(city, location.optString("name", city), forecast, now);
            if (!stopped) recent = fresh;
            return fresh.get(city, day, now);
        } catch (java.time.DateTimeException | JSONException incomplete) {
            return describe(location.optString("name", city), day, forecast.getJSONObject("daily"));
        }
    }

    static String describe(String name, int day, JSONObject daily) throws JSONException {
        int code = daily.getJSONArray("weather_code").getInt(day);
        String condition;
        if (code == 0) condition = "晴";
        else if (code <= 2) condition = "多云";
        else if (code == 3) condition = "阴";
        else if (code <= 48) condition = "有雾";
        else if (code >= 95) condition = "有雷雨";
        else if (code == 85 || code == 86 || (code >= 71 && code <= 77)) condition = "有雪";
        else condition = "有雨";
        long low = Math.round(daily.getJSONArray("temperature_2m_min").getDouble(day));
        long high = Math.round(daily.getJSONArray("temperature_2m_max").getDouble(day));
        int rain = daily.getJSONArray("precipitation_probability_max").optInt(day, -1);
        String when = new String[]{"今天", "明天", "后天"}[day];
        return name + when + condition + "，" + low + " 至 " + high + "°C。"
                + (rain >= 0 ? "降水概率 " + rain + "%。" : "")
                + (rain >= 50 || code >= 51 ? "出门记得带伞。" : "");
    }

    String encyclopedia(String question) throws Exception {
        String query = question.replaceFirst("^(什么是|查一查|介绍一下|谁是)", "").replaceFirst("(是什么|是谁)$", "");
        String api = "https://zh.wikipedia.org/w/api.php?action=query&format=json&formatversion=2&utf8=1";
        JSONArray matches = read(api + "&list=search&srlimit=1&srsearch=" + URLEncoder.encode(query, "UTF-8"))
                .getJSONObject("query").getJSONArray("search");
        if (matches.length() == 0) return "没有找到匹配的词条，请换一个关键词。";
        long id = matches.getJSONObject(0).getLong("pageid");
        JSONObject entry = read(api + "&prop=extracts&exintro=1&explaintext=1&exchars=240&pageids=" + id)
                .getJSONObject("query").getJSONArray("pages").getJSONObject(0);
        String text = entry.optString("extract", "").trim().replaceAll("\\s+", " ");
        if (text.isEmpty()) return "这个词条没有摘要，请换一个关键词。";
        return text.length() <= 94 ? text : text.substring(0, 93) + "…";
    }
}
