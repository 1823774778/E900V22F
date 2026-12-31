package com.e900v22f.suite;

import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONObject;

import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.Proxy;
import java.net.URL;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** HaloTV 5.4 PhoneServer. Only contact the paired port on this device. */
final class HaloLink {
    private final SettingsActivity host;
    private final SharedPreferences prefs;
    private final ExecutorService io = Executors.newSingleThreadExecutor();
    private int generation;
    private boolean pending;
    private String status = "尚未连接";
    private JSONObject state;

    HaloLink(SettingsActivity host) {
        this.host = host;
        prefs = host.getSharedPreferences("halo-link", Context.MODE_PRIVATE);
    }

    void close() {
        generation++;
        io.shutdownNow();
    }

    boolean paired() { return prefs.contains("code"); }
    boolean connected() { return state != null; }
    JSONObject settings() { return state == null ? null : state.optJSONObject("halo"); }
    JSONObject family() { return state == null ? null : state.optJSONObject("kids"); }
    String status() { return pending ? "正在同步…" : status; }

    String value(String key) {
        if (state == null) return "";
        if (key.equals("selected") || key.equals("screensaver")) return state.optString(key);
        if (key.equals("city")) {
            JSONObject weather = state.optJSONObject("weather");
            return weather == null ? "" : weather.optString("place");
        }
        return settings().optString(key);
    }

    void disconnect() {
        generation++;
        pending = false;
        state = null;
        prefs.edit().clear().apply();
        status = "尚未连接";
        host.refresh();
    }

    void pair(String code, int port) {
        request(code, port, null, null);
    }

    void sync() {
        if (!pending && paired()) request(prefs.getString("code", ""), prefs.getInt("port", 8790), null, null);
    }

    void change(String key, String value) {
        request(prefs.getString("code", ""), prefs.getInt("port", 8790), key, value);
    }

    private void request(String code, int port, String key, String value) {
        if (pending) { host.tip("正在同步，请稍候"); return; }
        if (!code.matches("[a-z0-9]{8}") || port < 8790 || port > 8799) {
            host.tip("请核对 HaloTV 连接码和端口");
            return;
        }
        pending = true;
        int id = ++generation;
        io.execute(() -> {
            try {
                JSONObject result = exchange(code, port, key, value);
                result.getJSONObject("halo").getJSONArray("desktopShortcuts");
                host.runOnUiThread(() -> {
                    if (id != generation) return;
                    state = result;
                    pending = false;
                    status = "已连接";
                    if (key == null) {
                        if (!paired() || !code.equals(prefs.getString("code", "")) || port != prefs.getInt("port", 8790)) {
                            prefs.edit().putString("code", code).putInt("port", port).apply();
                            host.tip("已连接本机 HaloTV");
                        }
                    } else if (result.optBoolean("kidsLocked")) host.tip("请在 HaloTV 中验证家长密码");
                    else if (result.optBoolean("desktopLocked")) host.tip("请先在 HaloTV 解锁桌面");
                    else if (!result.optBoolean(key.equals("city") ? "found" : "saved"))
                        host.tip("HaloTV 未应用此项，请检查设置");
                    host.refresh();
                });
            } catch (Exception unavailable) {
                host.runOnUiThread(() -> {
                    if (id != generation) return;
                    state = null;
                    pending = false;
                    status = "连接失败，请打开 HaloTV 并核对连接码";
                    host.tip(status);
                    host.refresh();
                });
            }
        });
    }

    private static JSONObject exchange(String code, int port, String key, String value) throws Exception {
        String endpoint = "state";
        String form = null;
        if (key != null) {
            String encoded = URLEncoder.encode(value, "UTF-8");
            if (key.equals("city")) {
                endpoint = "weather/city";
                form = "name=" + encoded;
            } else if (key.equals("selected")) {
                endpoint = "wallpaper";
                form = "id=" + encoded;
            } else {
                endpoint = "halo/settings";
                form = "key=" + URLEncoder.encode(key, "UTF-8") + "&value=" + encoded;
            }
        }
        URL url = new URL("http", "127.0.0.1", port, "/" + code + "/api/" + endpoint);
        HttpURLConnection connection = (HttpURLConnection) url.openConnection(Proxy.NO_PROXY);
        try {
            connection.setInstanceFollowRedirects(false);
            connection.setUseCaches(false);
            connection.setConnectTimeout(1500);
            connection.setReadTimeout("city".equals(key) ? 12000 : 4500);
            if (form != null) {
                byte[] body = form.getBytes(StandardCharsets.UTF_8);
                connection.setDoOutput(true);
                connection.setFixedLengthStreamingMode(body.length);
                connection.setRequestProperty("Content-Type", "application/x-www-form-urlencoded; charset=UTF-8");
                try (OutputStream out = connection.getOutputStream()) { out.write(body); }
            }
            if (connection.getResponseCode() != 200) throw new java.io.IOException("HaloTV unavailable");
            byte[] data = UpdateTransfer.read(connection.getInputStream(), 2 << 20);
            return new JSONObject(new String(data, StandardCharsets.UTF_8));
        } finally {
            connection.disconnect();
        }
    }
}
