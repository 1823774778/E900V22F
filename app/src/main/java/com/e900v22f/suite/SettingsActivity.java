package com.e900v22f.suite;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.SharedPreferences;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.StateListDrawable;
import android.net.wifi.ScanResult;
import android.net.wifi.WifiConfiguration;
import android.net.wifi.WifiInfo;
import android.net.wifi.WifiManager;
import android.os.Build;
import android.os.Bundle;
import android.provider.Settings;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.TextView;
import android.widget.Toast;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;

/** E900V22F's own system settings. No AndroidX dependency, remote-friendly focus states. */
public class SettingsActivity extends Activity {
    private static final int BG = 0xFF0B1020, CARD = 0xFF18233B, CARD2 = 0xFF22314F;
    private static final int TEXT = 0xFFF5F8FF, MUTED = 0xFF9FB3CC, ACCENT = 0xFF4CC9F0;
    private WifiManager wifi;
    private TextView statusText, wifiStatus;
    private Button wifiToggle;
    private LinearLayout wifiList;
    private boolean registered;

    private final BroadcastReceiver scanReceiver = new BroadcastReceiver() {
        @Override public void onReceive(Context c, Intent i) { showNetworks(); }
    };

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        getWindow().setStatusBarColor(BG);
        getWindow().setNavigationBarColor(BG);
        wifi = (WifiManager) getApplicationContext().getSystemService(WIFI_SERVICE);
        build();
        if (checkSelfPermission(android.Manifest.permission.ACCESS_FINE_LOCATION) != 0) {
            requestPermissions(new String[]{android.Manifest.permission.ACCESS_FINE_LOCATION}, 11);
        }
    }

    @Override protected void onResume() { super.onResume(); if (!registered) { registerReceiver(scanReceiver, new IntentFilter(WifiManager.SCAN_RESULTS_AVAILABLE_ACTION)); registered = true; } refreshStatus(); refreshWifi(); }
    @Override protected void onPause() { if (registered) { try { unregisterReceiver(scanReceiver); } catch (Throwable ignored) {} registered = false; } super.onPause(); }

    private int dp(float v) { return Math.round(v * getResources().getDisplayMetrics().density); }
    private GradientDrawable shape(int color, float radius) { GradientDrawable g = new GradientDrawable(); g.setColor(color); g.setCornerRadius(dp(radius)); return g; }
    private GradientDrawable shape(int left, int right, float radius) { GradientDrawable g = new GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT, new int[]{left, right}); g.setCornerRadius(dp(radius)); return g; }
    private ViewGroup.MarginLayoutParams margins(int w, int h, int top, int bottom) { LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(w, h); p.topMargin = dp(top); p.bottomMargin = dp(bottom); return p; }
    private TextView title(String s, int size, int color, boolean bold) { TextView t = new TextView(this); t.setText(s); t.setTextSize(size); t.setTextColor(color); if (bold) t.setTypeface(null, 1); t.setLineSpacing(0, 1.15f); return t; }
    private TextView section(String s) { TextView t = title(s, 16, ACCENT, true); t.setAllCaps(true); t.setLetterSpacing(0.12f); t.setLayoutParams(margins(-1, -2, 26, 8)); return t; }
    private LinearLayout card() { LinearLayout c = new LinearLayout(this); c.setOrientation(LinearLayout.VERTICAL); c.setPadding(dp(22), dp(18), dp(22), dp(18)); c.setBackground(shape(CARD, 16)); return c; }
    private void add(LinearLayout parent, View child) { parent.addView(child); }

    private Button button(String text) {
        Button b = new Button(this); b.setText(text); b.setTextColor(TEXT); b.setTextSize(17); b.setAllCaps(false);
        b.setGravity(Gravity.CENTER_VERTICAL | Gravity.START); b.setPadding(dp(22), 0, dp(22), 0); b.setMinHeight(0); b.setMinimumHeight(0);
        b.setLayoutParams(margins(-1, dp(62), 9, 0));
        StateListDrawable states = new StateListDrawable();
        states.addState(new int[]{android.R.attr.state_pressed}, shape(0xFF3A86FF, 12));
        states.addState(new int[]{android.R.attr.state_focused}, shape(0xFF2B8FE6, 12));
        states.addState(new int[]{}, shape(CARD2, 12));
        b.setBackground(states);
        b.setFocusable(true); b.setFocusableInTouchMode(true);
        return b;
    }

    private void build() {
        ScrollView sv = new ScrollView(this); sv.setFillViewport(true); sv.setBackgroundColor(BG);
        LinearLayout root = new LinearLayout(this); root.setOrientation(LinearLayout.VERTICAL); root.setPadding(dp(42), dp(30), dp(42), dp(40));
        sv.addView(root);

        root.addView(title("E900V22F", 32, TEXT, true));
        TextView sub = title("自研系统设置  ·  GenTV 桌面  ·  离线语音助手", 17, MUTED, false);
        sub.setLayoutParams(margins(-1, -2, 3, 14)); root.addView(sub);
        LinearLayout st = card(); statusText = title("检查系统服务…", 17, TEXT, true); st.addView(statusText); root.addView(st);

        root.addView(section("网络连接"));
        LinearLayout wc = card();
        wifiStatus = title("Wi‑Fi 状态", 18, TEXT, true); wc.addView(wifiStatus);
        wifiToggle = button("开启 Wi‑Fi");
        wifiToggle.setOnClickListener(v -> {
            if (wifi != null) {
                wifi.setWifiEnabled(!wifi.isWifiEnabled());
                Toast.makeText(this, wifi.isWifiEnabled() ? "正在开启 Wi‑Fi…" : "正在关闭 Wi‑Fi…", Toast.LENGTH_SHORT).show();
                wifiStatus.postDelayed(this::refreshWifi, 1600);
            }
        });
        wc.addView(wifiToggle);
        wifiList = new LinearLayout(this); wifiList.setOrientation(LinearLayout.VERTICAL); wc.addView(wifiList);
        root.addView(wc);

        root.addView(section("显示与声音"));
        LinearLayout dc = card();
        dc.addView(title("屏幕亮度", 17, TEXT, true));
        SeekBar bright = new SeekBar(this); bright.setMax(255);
        int cur = 180; try { cur = Settings.System.getInt(getContentResolver(), Settings.System.SCREEN_BRIGHTNESS, 180); } catch (Throwable ignored) {}
        bright.setProgress(Math.max(0, Math.min(255, cur))); bright.setLayoutParams(margins(-1, dp(50), 0, 8));
        bright.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            public void onProgressChanged(SeekBar s, int v, boolean user) { if (!user) return; try { Settings.System.putInt(getContentResolver(), Settings.System.SCREEN_BRIGHTNESS_MODE, 0); Settings.System.putInt(getContentResolver(), Settings.System.SCREEN_BRIGHTNESS, Math.max(1, v)); } catch (Throwable ignored) {} }
            public void onStartTrackingTouch(SeekBar s) {} public void onStopTrackingTouch(SeekBar s) {}
        });
        dc.addView(bright);
        dc.addView(title("媒体音量", 17, TEXT, true));
        android.media.AudioManager am = (android.media.AudioManager) getSystemService(AUDIO_SERVICE);
        SeekBar vol = new SeekBar(this); vol.setMax(am.getStreamMaxVolume(android.media.AudioManager.STREAM_MUSIC));
        vol.setProgress(am.getStreamVolume(android.media.AudioManager.STREAM_MUSIC)); vol.setLayoutParams(margins(-1, dp(50), 0, 4));
        vol.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            public void onProgressChanged(SeekBar s, int v, boolean user) { if (user) am.setStreamVolume(android.media.AudioManager.STREAM_MUSIC, v, 0); }
            public void onStartTrackingTouch(SeekBar s) {} public void onStopTrackingTouch(SeekBar s) {}
        });
        dc.addView(vol);
        Button mute = button("静音 / 取消静音");
        mute.setOnClickListener(v -> {
            if (am.getStreamVolume(android.media.AudioManager.STREAM_MUSIC) == 0) am.setStreamVolume(android.media.AudioManager.STREAM_MUSIC, Math.max(1, am.getStreamMaxVolume(android.media.AudioManager.STREAM_MUSIC) / 2), 0);
            else am.setStreamVolume(android.media.AudioManager.STREAM_MUSIC, 0, 0);
        });
        dc.addView(mute);
        root.addView(dc);

        root.addView(section("桌面与语音"));
        LinearLayout ac = card();
        Button gen = button("打开 GenTV 桌面"); gen.setOnClickListener(v -> { Intent i = getPackageManager().getLaunchIntentForPackage("com.gentv.tv"); if (i != null) startActivity(i); else Toast.makeText(this, "GenTV 未安装", Toast.LENGTH_SHORT).show(); }); ac.addView(gen);
        Button home = button("检查系统默认桌面");
        home.setOnClickListener(v -> {
            Intent intent = new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME);
            android.content.ComponentName resolved = intent.resolveActivity(getPackageManager());
            Toast.makeText(this, resolved == null ? "未找到桌面" : "HOME 解析结果：" + resolved.flattenToShortString(), Toast.LENGTH_LONG).show();
        });
        ac.addView(home);
        Button voice = button("打开语音助手  ·  也可以直接按遥控器语音键"); voice.setOnClickListener(v -> startActivity(new Intent(this, VoiceAssistantActivity.class))); ac.addView(voice);
        Button fix = button("重新启用语音按键捕获"); fix.setOnClickListener(v -> { BootReceiver.enableVoiceService(this); refreshStatus(); Toast.makeText(this, "已写入无障碍服务设置", Toast.LENGTH_SHORT).show(); }); ac.addView(fix);
        root.addView(ac);

        root.addView(section("系统信息"));
        LinearLayout ic = card();
        String info = "设备  " + Build.MANUFACTURER + " " + Build.MODEL + "\n系统  Android " + Build.VERSION.RELEASE + "  ·  API " + Build.VERSION.SDK_INT
                + "\n固件  " + Build.DISPLAY + "\n安全补丁  " + Build.VERSION.SECURITY_PATCH;
        ic.addView(title(info, 16, MUTED, false));
        root.addView(ic);

        TextView footer = title("遥控器设置键会打开本页；语音键 / 搜索键会唤起 E900 语音助手。", 15, MUTED, false);
        footer.setLayoutParams(margins(-1, -2, 24, 0)); root.addView(footer);
        setContentView(sv);
    }

    private void refreshStatus() {
        if (statusText == null) return;
        String enabled = Settings.Secure.getString(getContentResolver(), Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES);
        boolean on = Settings.Secure.getInt(getContentResolver(), Settings.Secure.ACCESSIBILITY_ENABLED, 0) == 1 && enabled != null && enabled.contains(BootReceiver.VOICE_COMPONENT);
        statusText.setText("GenTV 桌面  ·  E900 设置  ·  离线语音\n语音按键捕获  " + (on ? "已启用" : "待启用（点击下方“重新启用”）"));
        statusText.setTextColor(on ? 0xFF9EF0B3 : 0xFFFFD166);
    }

    private void refreshWifi() {
        if (wifi == null || wifiStatus == null) return;
        boolean on = wifi.isWifiEnabled();
        wifiToggle.setText(on ? "关闭 Wi‑Fi" : "开启 Wi‑Fi");
        String s = on ? "Wi‑Fi 已开启" : "Wi‑Fi 已关闭";
        if (on) {
            try { WifiInfo wi = wifi.getConnectionInfo(); String n = wi.getSSID(); if (n != null && !n.equals("<unknown ssid>") && !n.equals("0x")) s += "  ·  已连接 " + n.replace("\"", ""); } catch (Throwable ignored) {}
        }
        wifiStatus.setText(s);
        if (on) { try { wifi.startScan(); } catch (Throwable ignored) {} }
        else { wifiList.removeAllViews(); }
    }

    private void showNetworks() {
        if (wifi == null || wifiStatus == null || wifiList == null) return;
        wifiList.removeAllViews();
        if (!wifi.isWifiEnabled()) return;
        try {
            List<ScanResult> raw = new ArrayList<>(); for (ScanResult r : wifi.getScanResults()) if (r.SSID != null && !r.SSID.isEmpty()) raw.add(r);
            Collections.sort(raw, (a, b) -> Integer.compare(b.level, a.level));
            List<String> seen = new ArrayList<>(); int count = 0;
            for (ScanResult r : raw) { if (seen.contains(r.SSID)) continue; seen.add(r.SSID); count++;
                Button n = button(r.SSID + "   " + (r.capabilities.contains("WPA") || r.capabilities.contains("WEP") ? "安全" : "开放")); n.setOnClickListener(v -> askPassword(r.SSID)); wifiList.addView(n);
                if (count >= 8) break; }
            if (count == 0) { TextView t = title("未发现 Wi‑Fi。请确认无线网络与位置信息已开启。", 15, MUTED, false); t.setPadding(0, dp(8), 0, 0); wifiList.addView(t); }
        } catch (Throwable t) { TextView x = title("无法读取 Wi‑Fi 列表：" + t.getMessage(), 15, MUTED, false); wifiList.addView(x); }
    }

    private void askPassword(String ssid) {
        EditText input = new EditText(this); input.setHint("输入 Wi‑Fi 密码（开放网络留空）"); input.setSingleLine(true); input.setTextColor(TEXT); input.setHintTextColor(MUTED);
        LinearLayout box = new LinearLayout(this); box.setPadding(dp(24), dp(8), dp(24), 0); box.addView(input);
        new AlertDialog.Builder(this).setTitle("连接 " + ssid).setView(box).setPositiveButton("连接", (d, w) -> connectWifi(ssid, input.getText().toString())).setNegativeButton("取消", null).show();
    }

    @SuppressWarnings("deprecation") private void connectWifi(String ssid, String password) {
        try {
            WifiConfiguration cfg = new WifiConfiguration();
            cfg.SSID = "\"" + ssid.replace("\"", "\\\"") + "\"";
            if (password.length() == 0) cfg.allowedKeyManagement.set(WifiConfiguration.KeyMgmt.NONE);
            else { cfg.preSharedKey = "\"" + password.replace("\"", "\\\"") + "\""; cfg.allowedKeyManagement.set(WifiConfiguration.KeyMgmt.WPA_PSK); }
            int id = wifi.addNetwork(cfg);
            if (id == -1) { for (WifiConfiguration c : wifi.getConfiguredNetworks()) if (c.SSID != null && c.SSID.equals("\"" + ssid + "\"")) { id = c.networkId; break; } }
            wifi.disconnect(); wifi.enableNetwork(id, true); wifi.reconnect();
            Toast.makeText(this, "正在连接 " + ssid + "…", Toast.LENGTH_SHORT).show();
            wifiStatus.postDelayed(this::refreshWifi, 2500);
        } catch (Throwable t) { Toast.makeText(this, "连接失败：" + t.getMessage(), Toast.LENGTH_LONG).show(); }
    }
}
