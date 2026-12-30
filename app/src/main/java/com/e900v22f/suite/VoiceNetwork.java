package com.e900v22f.suite;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.IOException;
import java.io.InterruptedIOException;
import java.net.URL;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.*;
import javax.net.ssl.HttpsURLConnection;

/** Fixed sources only. The voice feed cannot change hosts or trigger commands. */
final class VoiceNetwork {
    static final String RAW = "https://raw.githubusercontent.com/1823774778/E900V22F/voice-content/voice.json";
    static final String FAST = "https://gh-proxy.com/" + RAW;
    static final String NEWS = "https://news.cctv.com/2019/07/gaiban/cmsdatainterface/page/news_1.jsonp";
    private static final String WEATHER = "https://api.open-meteo.com/v1/forecast?";
    private static final String CITY = "https://geocoding-api.open-meteo.com/v1/search?name=";
    private static final String[] PLACES = {
        "钦州,21.96,108.65", "南宁,22.82,108.37", "北海,21.48,109.12", "防城港,21.69,108.35",
        "桂林,25.27,110.29", "柳州,24.33,109.42", "梧州,23.48,111.28", "玉林,22.64,110.18",
        "贵港,23.11,109.60", "百色,23.90,106.62", "崇左,22.38,107.36", "来宾,23.75,109.22",
        "河池,24.69,108.06", "贺州,24.41,111.55", "北京,39.91,116.40", "上海,31.23,121.47",
        "广州,23.13,113.26", "深圳,22.55,114.06", "成都,30.66,104.07", "杭州,30.27,120.15",
        "重庆,29.56,106.55", "天津,39.12,117.20", "武汉,30.59,114.31", "南京,32.06,118.80",
        "西安,34.27,108.95", "海口,20.04,110.34", "昆明,25.04,102.71", "贵阳,26.58,106.71",
        "长沙,28.23,112.94", "郑州,34.75,113.63", "青岛,36.07,120.38", "厦门,24.48,118.09"
    };
    interface Source { byte[] read(String url, int limit) throws Exception; }
    static final class UnknownCity extends IOException { }
    private final Source source;
    private final boolean sourceIsLive;
    private final byte[] key;
    private final boolean accelerate;
    private final java.util.Set<HttpsURLConnection> connections = ConcurrentHashMap.newKeySet();
    private volatile boolean closed;

    VoiceNetwork(byte[] publicKey, boolean proxy, Source test) {
        sourceIsLive = test == null;
        source = test == null ? this::get : test;
        key = publicKey;
        accelerate = proxy;
    }

    private byte[] get(String url, int max) throws Exception {
        if (closed || Thread.currentThread().isInterrupted()) throw new InterruptedIOException();
        HttpsURLConnection connection = (HttpsURLConnection)new URL(url).openConnection();
        connections.add(connection);
        try {
            if (closed) throw new InterruptedIOException();
            connection.setConnectTimeout(3200);
            connection.setReadTimeout(3600);
            connection.setInstanceFollowRedirects(false);
            connection.setUseCaches(false);
            connection.setRequestProperty("Cache-Control", "no-cache");
            connection.setRequestProperty("User-Agent", "E900V22F-Voice/1.0");
            if (connection.getResponseCode() != 200 || connection.getContentLengthLong() > max) throw new IOException();
            return UpdateTransfer.read(connection.getInputStream(), max);
        } finally {
            connections.remove(connection);
            connection.disconnect();
        }
    }

    void cancel() {
        closed = true;
        if (!connections.isEmpty()) new Thread(() -> {
            for (HttpsURLConnection connection : connections) connection.disconnect();
        }, "voice-cancel").start();
    }

    private static volatile JSONObject recent;
    private static volatile long received;

    private JSONObject snapshot(String url, long now) throws Exception {
        JSONObject cached = recent;
        if (sourceIsLive && cached != null && now >= received && now-received < 600 && cached.optLong("generated") >= now-3600
                && cached.optLong("generated") <= now+300) return cached;
        JSONObject result = VoiceFacts.verify(source.read(url, 16384), key, now);
        if (sourceIsLive) { recent = result; received = now; }
        return result;
    }

    JSONObject cards(long now) throws InterruptedException {
        ExecutorService routes = Executors.newFixedThreadPool(2);
        CompletionService<JSONObject> done = new ExecutorCompletionService<>(routes);
        try {
            long end = System.nanoTime()+TimeUnit.MILLISECONDS.toNanos(1500);
            if (accelerate) done.submit(() -> snapshot(FAST, now).getJSONObject("cards"));
            done.submit(() -> {
                if (accelerate) Thread.sleep(300);
                return snapshot(RAW, now).getJSONObject("cards");
            });
            for (int left = accelerate ? 2 : 1; !closed && left > 0; left--) {
                Future<JSONObject> answer = done.poll(end-System.nanoTime(), TimeUnit.NANOSECONDS);
                if (answer == null) break;
                try { return answer.get(); } catch (ExecutionException ignored) { }
            }
            return null;
        } finally {
            routes.shutdownNow();
            cancel();
        }
    }

    private List<VoiceFacts> github(String url, boolean news, boolean sun, int day, long now) throws Exception {
        JSONObject doc = snapshot(url, now);
        if (sun) return VoiceFacts.sunlight(doc.getJSONObject("钦州"), "钦州", day, now);
        return news ? VoiceFacts.news(doc.getJSONArray("news"), now, "中新网")
                : VoiceFacts.weather(doc.getJSONObject("钦州"), "钦州", day, now);
    }

    private String read(String url, int max) throws Exception {
        return new String(source.read(url,max), StandardCharsets.UTF_8);
    }

    private String coordinates(String city) throws Exception {
        if (closed || Thread.currentThread().isInterrupted()) throw new InterruptedIOException();
        if (!city.matches("[一-龥]{2,8}")) throw new UnknownCity();
        for (String record : PLACES) {
            String[] fields = record.split(",");
            if (fields[0].equals(city)) return "latitude=" + fields[1] + "&longitude=" + fields[2];
        }
        // Send only a bounded place name. Try the administrative suffix for two-character names.
        String query = city.length() == 2 ? city+"市" : city;
        JSONArray results = new JSONObject(read(CITY + URLEncoder.encode(query, "UTF-8")
                + "&count=10&language=zh&format=json&countryCode=CN", 32768)).optJSONArray("results");
        if (results != null) for (int i=0; i<results.length(); i++) {
            JSONObject r = results.getJSONObject(i);
            String name = r.optString("name");
            if (!"CN".equals(r.optString("country_code")) || !(city.equals(name) || (city+"市").equals(name))) continue;
            double lat = r.getDouble("latitude"), lon = r.getDouble("longitude");
            if (Math.abs(lat) <= 90 && Math.abs(lon) <= 180)
                return String.format(Locale.ROOT, "latitude=%.2f&longitude=%.2f",lat,lon);
        }
        throw new UnknownCity();
    }

    private List<VoiceFacts> direct(boolean news, boolean sun, String city, int day, long now) throws Exception {
        if (news) return VoiceFacts.directNews(read(NEWS, 262144), now);
        String request = WEATHER + coordinates(city)
                + "&current=temperature_2m,weather_code&daily=temperature_2m_min,temperature_2m_max,weather_code,sunrise,sunset"
                + "&timezone=Asia%2FShanghai&forecast_days=3";
        JSONObject data = new JSONObject(read(request, 32768));
        return sun ? VoiceFacts.sunlight(data,city,day,now) : VoiceFacts.weather(data,city,day,now);
    }

    List<VoiceFacts> query(VoiceCommand command, String defaultCity, long now) throws Exception {
        if (closed) throw new InterruptedIOException();
        boolean news = command.action == VoiceCommand.Action.NEWS;
        boolean sun = command.action == VoiceCommand.Action.SUN;
        if (!sun && !news && command.action != VoiceCommand.Action.WEATHER) throw new IOException();
        int day = news ? 0 : command.argument.charAt(0)-'0';
        String requested = news ? "" : command.argument.substring(1);
        String city = (requested.isEmpty() ? defaultCity : requested).replaceFirst("(?<=..)市$", "");
        boolean feed = news || "钦州".equals(city);
        ExecutorService routes = Executors.newFixedThreadPool(3);
        CompletionService<List<VoiceFacts>> done = new ExecutorCompletionService<>(routes);
        long limit = System.nanoTime()+TimeUnit.SECONDS.toNanos(9);
        int pending = 0;
        try {
            if (feed) {
                if (accelerate) {
                    done.submit(() -> github(FAST, news, sun, day, now));
                    pending++;
                }
                done.submit(() -> {
                    if (accelerate) Thread.sleep(350);
                    return github(RAW, news, sun, day, now);
                });
                pending++;
            }
            done.submit(() -> {
                if (feed) Thread.sleep(750);
                return direct(news, sun, city, day, now);
            });
            pending++;
            while (!closed && pending-- > 0) {
                Future<List<VoiceFacts>> next = done.poll(limit-System.nanoTime(), TimeUnit.NANOSECONDS);
                if (next == null) break;
                try { return next.get(); }
                catch (ExecutionException e) {
                    if (e.getCause() instanceof UnknownCity) throw new UnknownCity();
                }
            }
            throw new IOException();
        } finally {
            routes.shutdownNow();
            cancel();
        }
    }
}
