package com.e900v22f.suite;

import android.Manifest;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.PackageManager;
import android.location.LocationManager;
import android.net.ConnectivityManager;
import android.net.LinkAddress;
import android.net.LinkProperties;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.net.RouteInfo;
import android.net.wifi.ScanResult;
import android.net.wifi.SupplicantState;
import android.net.wifi.WifiConfiguration;
import android.net.wifi.WifiInfo;
import android.net.wifi.WifiManager;
import android.os.Build;
import android.os.Handler;
import android.os.SystemClock;
import android.provider.Settings;
import android.text.InputType;
import android.text.TextUtils;
import android.view.WindowManager;
import android.widget.EditText;
import android.widget.LinearLayout;

import java.net.InetAddress;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/** Android 9's WifiConfiguration API. No credentials are stored by the settings app. */
@SuppressWarnings("deprecation")
final class SettingsWifi {
    static final int LOCATION = 11;
    private final SettingsActivity host;
    private final WifiManager wifi;
    private final ConnectivityManager connectivity;
    private final Handler handler = new Handler();
    private final List<ScanResult> results = new ArrayList<>();
    private boolean active, registered, scanning, denied;
    private String message = "查找可连接的无线网络";
    private int joining = -1;
    private long deadline;

    SettingsWifi(SettingsActivity host) {
        this.host = host;
        wifi = host.getApplicationContext().getSystemService(WifiManager.class);
        connectivity = host.getSystemService(ConnectivityManager.class);
    }

    private final Runnable repaint = () -> update();
    private final BroadcastReceiver changes = new BroadcastReceiver() {
        @Override public void onReceive(Context c, Intent intent) {
            String action = intent.getAction();
            if (WifiManager.SCAN_RESULTS_AVAILABLE_ACTION.equals(action)) {
                if (!scanning) return;
                readResults(intent.getBooleanExtra(WifiManager.EXTRA_RESULTS_UPDATED, false));
            } else if (WifiManager.SUPPLICANT_STATE_CHANGED_ACTION.equals(action) && joining >= 0
                    && intent.getIntExtra(WifiManager.EXTRA_SUPPLICANT_ERROR, -1) == WifiManager.ERROR_AUTHENTICATING) {
                joining = -1;
                message = "认证失败，请检查密码后重试";
                host.tip(message);
            }
            handler.removeCallbacks(repaint);
            handler.postDelayed(repaint, 200);
        }
    };

    void resume() {
        active = true;
        if (registered) return;
        IntentFilter f = new IntentFilter(WifiManager.WIFI_STATE_CHANGED_ACTION);
        f.addAction(WifiManager.SCAN_RESULTS_AVAILABLE_ACTION);
        f.addAction(WifiManager.NETWORK_STATE_CHANGED_ACTION);
        f.addAction(WifiManager.SUPPLICANT_STATE_CHANGED_ACTION);
        f.addAction(ConnectivityManager.CONNECTIVITY_ACTION);
        try {
            // Android 13 rejects target-34 registrations without an explicit export flag.
            if (Build.VERSION.SDK_INT >= 33) host.registerReceiver(changes, f, Context.RECEIVER_NOT_EXPORTED);
            else host.registerReceiver(changes, f);
            registered = true;
        }
        catch (RuntimeException error) { message = "无法监听网络变化，请手动刷新"; }
        if (scanning || joining >= 0) handler.post(repaint);
    }

    void pause() {
        active = false;
        if (registered) host.unregisterReceiver(changes);
        registered = false;
        handler.removeCallbacksAndMessages(null);
    }

    private void update() {
        if (!active) return;
        try {
            if (wifi != null && !wifi.isWifiEnabled()) {
                results.clear();
                scanning = false;
                joining = -1;
                message = "选择此项扫描附近的无线网络";
            } else if (joining >= 0) {
                WifiInfo info = wifi.getConnectionInfo();
                if (info != null && info.getNetworkId() == joining && info.getSupplicantState() == SupplicantState.COMPLETED
                        && info.getIpAddress() != 0) {
                    joining = -1;
                    message = "已连接无线网络，可在当前连接中查看联网状态";
                } else if (SystemClock.elapsedRealtime() >= deadline) {
                    joining = -1;
                    message = "未确认连接，请检查密码、信号或路由器";
                    host.tip(message);
                }
            } else if (scanning && SystemClock.elapsedRealtime() >= deadline) readResults(false);
        } catch (RuntimeException error) { message = "无法读取无线连接"; joining = -1; scanning = false; }
        if (scanning || joining >= 0) {
            handler.postDelayed(repaint, 1500);
            return;
        }
        host.networkChanged();
    }

    private String status(boolean details) {
        try {
            if (connectivity == null) return "系统网络服务不可用";
            Network active = connectivity.getActiveNetwork();
            NetworkCapabilities caps = active == null ? null : connectivity.getNetworkCapabilities(active);
            if (caps == null) return "当前没有默认网络，请检查网线或无线连接";
            String transport = caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) ? "有线网络" :
                    caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) ? "Wi-Fi" :
                    caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN) ? "VPN" : "其他网络";
            String state = caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED) ? "系统已验证互联网连接" :
                    caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_CAPTIVE_PORTAL) ? "需要网络登录" : "已连接，互联网尚未验证";
            StringBuilder text = new StringBuilder(transport).append("  ·  ").append(state);
            if (details) {
                LinkProperties link = connectivity.getLinkProperties(active);
                if (link != null) {
                    text.append("\n\n接口  ").append(link.getInterfaceName());
                    for (LinkAddress ip : link.getLinkAddresses()) text.append("\nIP  ").append(ip);
                    for (RouteInfo route : link.getRoutes()) if (route.isDefaultRoute() && route.getGateway() != null)
                        text.append("\n网关  ").append(route.getGateway().getHostAddress());
                    for (InetAddress dns : link.getDnsServers()) text.append("\nDNS  ").append(dns.getHostAddress());
                }
                text.append("\n\n以上为系统检测结果，不会向外部站点发送测试请求。");
            }
            return text.toString();
        } catch (RuntimeException error) { return "系统未提供网络状态，请检查网络权限"; }
    }

    void populate() {
        host.row("网络诊断", status(false), () -> host.info("当前网络", status(true)));
        if (wifi == null || !SystemRoutes.wifi(host) || Build.VERSION.SDK_INT > 28) return;
        try {
            int state = wifi.getWifiState();
            boolean enabled = state == WifiManager.WIFI_STATE_ENABLED;
            String info = enabled ? "已开启，尚未连接" : state == WifiManager.WIFI_STATE_DISABLED ? "已关闭" : "正在切换或不可用";
            WifiInfo wi = null;
            if (enabled) {
                try { wi = wifi.getConnectionInfo(); }
                catch (SecurityException e) { info = "已开启，授权后可查看连接信息"; }
            }
            if (wi != null && wi.getSupplicantState() == SupplicantState.COMPLETED) {
                String name = wi.getSSID();
                if (TextUtils.isEmpty(name) || "<unknown ssid>".equals(name) || "0x".equals(name)) name = "无线网络";
                else if (name.length() >= 2 && name.startsWith("\"") && name.endsWith("\"")) name = name.substring(1, name.length()-1);
                info = "已连接 " + name + "  ·  " + wi.getRssi() + " dBm  ·  " + wi.getLinkSpeed() + " Mbps";
            }
            if (state == WifiManager.WIFI_STATE_ENABLED || state == WifiManager.WIFI_STATE_DISABLED)
                host.row(enabled ? "关闭 Wi-Fi" : "开启 Wi-Fi", info, () -> toggle(!enabled));
            else host.row("Wi-Fi", state == WifiManager.WIFI_STATE_ENABLING ? "正在开启" : "正在关闭", null);
            if (!enabled || !host.locationAvailable()) return;
            host.row(scanning ? "正在扫描…" : joining >= 0 ? "等待连接" : "扫描附近网络", message, denied, this::scan);
            if (!permitted() || !locationOn()) { results.clear(); return; }
            for (ScanResult ap : results) {
                String security = security(ap);
                host.row(ap.SSID, security + "  ·  " + ap.level + " dBm  ·  " + ap.frequency + " MHz",
                        "开放网络".equals(security), () -> prompt(ap));
            }
        } catch (RuntimeException error) { results.clear(); }
    }

    private void toggle(boolean enable) {
        try {
            if (!wifi.setWifiEnabled(enable)) { host.tip("系统拒绝切换 Wi-Fi，请稍后重试"); return; }
            host.tip(enable ? "正在开启 Wi-Fi" : "正在关闭 Wi-Fi");
            handler.removeCallbacks(repaint);
            handler.postDelayed(repaint, 1800);
        } catch (RuntimeException error) { host.tip("没有切换无线网络的权限"); }
    }

    private boolean permitted() {
        return host.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED;
    }

    private boolean locationOn() {
        LocationManager lm = host.getSystemService(LocationManager.class);
        return lm != null && lm.isLocationEnabled();
    }

    void permissionResult() {
        denied = !permitted();
        if (!denied) { scan(); return; }
        results.clear();
        message = "扫描需要位置权限，请在应用详情中授权后再试";
        host.tip(message);
        host.networkChanged();
    }

    private void scan() {
        if (scanning || joining >= 0) { host.tip("请等待当前操作完成"); return; }
        if (!permitted()) {
            if (denied && !host.shouldShowRequestPermissionRationale(Manifest.permission.ACCESS_FINE_LOCATION)) {
                if (!host.external(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, android.net.Uri.parse("package:" + host.getPackageName()))))
                    host.tip("系统已禁止位置授权，请在可用的系统权限管理中恢复");
            }
            else host.requestPermissions(new String[]{Manifest.permission.ACCESS_FINE_LOCATION}, LOCATION);
            return;
        }
        denied = false;
        try {
            if (!locationOn()) {
                results.clear();
                message = "Android 9 扫描需要开启系统位置信息";
                host.location(true, this::scan);
            } else if (wifi.startScan()) {
                scanning = true;
                message = "正在搜索附近的 Wi-Fi…";
                deadline = SystemClock.elapsedRealtime() + 12000;
                handler.removeCallbacks(repaint);
                handler.postDelayed(repaint, 1500);
            } else readResults(false);
        } catch (RuntimeException error) { message = "系统不允许扫描，请检查无线网络和位置权限"; }
        host.networkChanged();
    }

    private void readResults(boolean fresh) {
        scanning = false;
        results.clear();
        try {
            if (!permitted() || !locationOn()) { message = "请检查位置权限和系统定位开关"; return; }
            List<ScanResult> accessPoints = new ArrayList<>(wifi.getScanResults());
            accessPoints.sort((a,b) -> Integer.compare(b.level, a.level));
            Set<String> seen = new HashSet<>();
            for (ScanResult ap : accessPoints) {
                if (!TextUtils.isEmpty(ap.SSID) && !security(ap).endsWith("（不支持）")
                        && seen.add(ap.SSID + "\n" + security(ap))) results.add(ap);
                if (results.size() == 64) break;
            }
            message = !fresh ? "扫描受限或超时，仅显示缓存结果，请稍后重试" :
                    results.isEmpty() ? "没有找到网络，请靠近路由器后重试" : "发现 " + results.size() + " 个网络，选择下方网络连接";
        } catch (RuntimeException error) { message = "无法读取扫描结果，请检查位置权限"; }
    }

    private String security(ScanResult ap) {
        String c = ap.capabilities == null ? "" : ap.capabilities.toUpperCase(Locale.ROOT);
        if (c.contains("WEP")) return "WEP（不支持）";
        if (c.contains("EAP") || c.contains("WAPI")) return "企业网络或 WAPI（不支持）";
        if (c.contains("PSK")) return "WPA / WPA2 个人网络";
        if (c.contains("SAE") || c.contains("OWE")) return "WPA3 或增强开放网络（不支持）";
        if (c.contains("[ESS]") && c.replace("[ESS]", "").replace("[WPS]", "").isEmpty()) return "开放网络";
        return "未知安全类型（不支持）";
    }

    private void prompt(ScanResult ap) {
        String security = security(ap);
        if (security.endsWith("（不支持）")) { host.tip("本机不支持该安全类型，请选择 WPA2 个人网络"); return; }
        if (joining >= 0 || scanning) { host.tip("请等待当前操作完成"); return; }
        if ("开放网络".equals(security)) {
            host.ui.message(ap.SSID, "这是未加密的开放网络。只在确认网络可信时连接。", "仍然连接", () -> join(ap, null));
            return;
        }
        EditText password = new EditText(host);
        password.setHint("输入 Wi-Fi 密码");
        password.setSingleLine(true);
        password.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        password.setSaveEnabled(false);
        password.setImportantForAutofill(EditText.IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS);
        LinearLayout box = host.ui.box(true);
        SettingsUi.Modal dialog = host.ui.dialog(ap.SSID, box);
        box.addView(password, -1, host.px(64));
        LinearLayout buttons = host.ui.box(false);
        buttons.addView(host.ui.action("取消", dialog::dismiss), new LinearLayout.LayoutParams(0, host.px(45), 1));
        buttons.addView(new android.view.View(host), host.px(12), 1);
        buttons.addView(host.ui.action("连接", () -> {
            String key = password.getText().toString();
            if (!key.matches("[ -~]{8,63}|[0-9a-fA-F]{64}")) {
                password.setError("请输入 8–63 位可打印 ASCII 字符或 64 位十六进制密钥");
                password.requestFocus();
                return;
            }
            if (join(ap, key)) dialog.dismiss();
        }), new LinearLayout.LayoutParams(0, host.px(45), 1));
        box.addView(buttons, -1, -2);
        final int secure = WindowManager.LayoutParams.FLAG_SECURE;
        boolean alreadySecure = (host.getWindow().getAttributes().flags & secure) != 0;
        host.getWindow().addFlags(secure);
        dialog.setOnDismissListener(() -> {
            password.getText().clear();
            if (!alreadySecure) host.getWindow().clearFlags(secure);
        });
        host.ui.open(dialog);
        password.requestFocus();
    }

    private boolean join(ScanResult ap, String key) {
        try {
            if (!wifi.isWifiEnabled() || !permitted()) { host.tip("请检查无线网络和位置权限"); return false; }
            WifiConfiguration cfg = new WifiConfiguration();
            cfg.SSID = quoted(ap.SSID);
            int method = key == null ? WifiConfiguration.KeyMgmt.NONE : WifiConfiguration.KeyMgmt.WPA_PSK;
            cfg.allowedKeyManagement.set(method);
            if (key != null) cfg.preSharedKey = key.length() == 64 ? key : quoted(key);
            List<WifiConfiguration> known = wifi.getConfiguredNetworks();
            if (known != null) for (WifiConfiguration item : known) {
                if (cfg.SSID.equals(item.SSID) && item.allowedKeyManagement.get(method)
                        && (method != WifiConfiguration.KeyMgmt.NONE || item.wepKeys == null || item.wepKeys[0] == null)) {
                    cfg.networkId = item.networkId;
                    break;
                }
            }
            int id = cfg.networkId >= 0 ? wifi.updateNetwork(cfg) : wifi.addNetwork(cfg);
            if (id < 0 || !wifi.enableNetwork(id, true)) { host.tip("系统未接受网络配置，请检查密码和权限"); return false; }
            joining = id;
            deadline = SystemClock.elapsedRealtime() + 30000;
            message = "正在连接 " + ap.SSID + "…";
            host.tip(message);
            handler.removeCallbacks(repaint);
            handler.postDelayed(repaint, 1300);
            host.networkChanged();
            return true;
        } catch (RuntimeException error) { host.tip("连接失败，请检查无线网络设置或系统权限"); return false; }
    }

    /** WifiConfiguration expects quoted strings with embedded quotes and slashes escaped. */
    private static String quoted(String value) {
        return "\"" + value.replace("\\", "\\\\").replace("\"", "\\\"") + "\"";
    }
}
