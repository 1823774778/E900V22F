package com.e900v22f.suite;

import android.Manifest;
import android.app.Activity;
import android.content.BroadcastReceiver;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ActivityInfo;
import android.content.pm.PackageManager;

/** Only expose the layout and appearance fields supported by HaloTV Standard. */
final class HaloSettings {
    static final String ACTION = "com.e900v22f.suite.HALO_SETTINGS";
    private static final String PKG = BootReceiver.HALOTV.getPackageName();
    private static final ComponentName CONFIG = new ComponentName(PKG, "app.orchard.tv.guard.ConfigReceiver");
    private static final String WALLPAPER = "wallpaper";
    private final SettingsActivity host;

    HaloSettings(SettingsActivity host) { this.host = host; }

    boolean available() {
        if (!SystemRoutes.secure(host) || !SystemRoutes.available(host, BootReceiver.HALOTV)) return false;
        try {
            PackageManager pm = host.getPackageManager();
            ActivityInfo receiver = pm.getReceiverInfo(CONFIG, 0);
            return SystemRoutes.allowed(host, receiver) && Manifest.permission.WRITE_SECURE_SETTINGS.equals(receiver.permission)
                    && pm.getPackageInfo(PKG, 0).getLongVersionCode() >= 443;
        } catch (PackageManager.NameNotFoundException | RuntimeException e) { return false; }
    }

    void open() {
        if (!available()) { host.tip("当前版本或权限不支持 HaloTV 桌面设置"); return; }
        host.push("HaloTV 桌面设置", () -> {
            if (!available()) { host.row("桌面设置不可用", "返回上一级", host::backOneLevel); return; }
            host.row("桌面布局", "每行应用数量、排列和名称", () -> host.push("桌面布局", this::layout));
            host.row("内置壁纸", "元旦列车、山海一日、黑胶唱片", () -> host.push("内置壁纸", () -> {
                choice("开往 2027 的第一班车", "元旦列车", WALLPAPER, "land:train2027");
                choice("山海一日", "山海风景", WALLPAPER, "land:sea");
                choice("黑胶唱片", "唱片场景", WALLPAPER, "land:vinyl");
            }));
            host.row("时钟样式", "大小与位置", () -> host.push("时钟样式", () -> {
                choice("左侧大时钟", "左侧显示", "clock_right", false, "large_clock", true);
                choice("右侧大时钟", "右侧显示", "clock_right", true, "large_clock", true);
                choice("左侧小时钟", "左侧显示", "clock_right", false, "large_clock", false);
                choice("右侧小时钟", "右侧显示", "clock_right", true, "large_clock", false);
            }));
            host.row("桌面动效", "自动、轻量或完整", () -> host.push("桌面动效", () -> {
                choice("自动", "由 HaloTV 根据设备性能选择", "effects", "auto");
                choice("轻量", "减少动画与特效", "effects", "lite");
                choice("完整", "保留完整动效", "effects", "full");
            }));
            host.row("HaloTV 屏保样式", "仅更改桌面屏保内容", () -> host.push("HaloTV 屏保样式", () -> {
                choice("时钟", "数字时钟", "screensaver", "clock");
                choice("翻页时钟", "翻页动画", "screensaver", "flip_clock");
                choice("系统屏保", "使用 Android 屏幕保护程序", "screensaver", "system");
            }));
            host.iconRow("打开 HaloTV", host.version(PKG), PKG, () -> {
                if (!BootReceiver.launch(host, BootReceiver.HALOTV)) host.tip("HaloTV 暂时无法打开");
            });
        });
    }

    private void layout() {
        host.row("每行应用数量", "4 至 8 个图标", () -> host.push("每行应用数量", () -> {
            for (int n = 4; n <= 8; n++) choice("每行 " + n + " 个", n == 6 ? "默认大小" : n < 6 ? "大图标" : "紧凑排列", "home_columns", n);
        }));
        choice("单行排列", "保留更多壁纸空间", "one_row_home", true);
        choice("多行排列", "显示更多应用", "one_row_home", false);
        choice("显示所有应用名称", "每个图标下方显示名称", "show_all_names", true);
        choice("仅显示选中应用名称", "聚焦时显示名称", "show_all_names", false);
    }

    private void choice(String title, String subtitle, String key, Object value) {
        choice(title, subtitle, key, value, null, false);
    }

    private void choice(String title, String subtitle, String key, Object value, String second, boolean flag) {
        host.row(title, subtitle, () -> {
            Intent request = request();
            if (value instanceof Integer) request.putExtra(key, (int) value);
            else if (value instanceof Boolean) request.putExtra(key, (boolean) value);
            else request.putExtra(key, (String) value);
            if (second != null) request.putExtra(second, flag);
            send(request, title, null);
        });
    }

    private Intent request() {
        return new Intent("app.orchard.tv.CONFIG").setComponent(CONFIG).addFlags(Intent.FLAG_INCLUDE_STOPPED_PACKAGES);
    }

    // HaloTV returns the previous wallpaper ID. A second, read-only request verifies the new one.
    private void send(Intent request, String title, String expected) {
        if (!available()) { host.tip("桌面设置不可用"); return; }
        try {
            host.sendOrderedBroadcast(request, null, new BroadcastReceiver() {
                @Override public void onReceive(Context context, Intent ignored) {
                    if (host.isFinishing() || host.isDestroyed()) return;
                    String result = getResultData();
                    String wallpaper = request.getStringExtra(WALLPAPER);
                    if (result != null && wallpaper != null && result.startsWith("wallpaper_before=")) {
                        if (expected == null) send(request().putExtra(WALLPAPER, ""), title, wallpaper);
                        else host.tip(result.startsWith("wallpaper_before=" + expected + " ")
                                ? "已应用 · " + title : "壁纸未生效，请在 HaloTV 中检查");
                    } else if (result != null && wallpaper == null && result.startsWith("keep_adb=")) {
                        host.tip("HaloTV 已接收 · " + title);
                    } else host.tip("未收到 HaloTV 确认，请检查桌面版本");
                }
            }, null, Activity.RESULT_CANCELED, null, null);
        } catch (RuntimeException unavailable) { host.tip("无法连接 HaloTV"); }
    }
}
