package com.e900v22f.suite;

import android.content.Context;
import android.content.Intent;
import android.location.LocationManager;
import android.os.Build;
import android.os.UserManager;
import android.provider.Settings;
import android.util.Log;

import java.util.List;

/** On 8188 both WifiSettingsStore and GattService gate scans on Secure.LOCATION_MODE.
 * LocationManager.isLocationEnabled() only counts registered providers on this P image. */
@SuppressWarnings("deprecation")
final class LocationAccess {
    private LocationAccess() {}

    private static boolean restricted(Context c, String rule) {
        UserManager users = c.getSystemService(UserManager.class);
        return users != null && users.hasUserRestriction(rule);
    }

    static boolean scanEnabled(Context c) {
        try {
            if (restricted(c, UserManager.DISALLOW_SHARE_LOCATION)) return false;
            if (Build.VERSION.SDK_INT == 28) {
                int mode = Settings.Secure.getInt(c.getContentResolver(), Settings.Secure.LOCATION_MODE, -1);
                if (mode >= 0) return mode != Settings.Secure.LOCATION_MODE_OFF;
            }
            LocationManager manager = c.getSystemService(LocationManager.class);
            return manager != null && manager.isLocationEnabled();
        } catch (RuntimeException unavailable) { return false; }
    }

    private static int supportedMode(Context c) {
        boolean gps = false, network = false;
        try {
            LocationManager manager = c.getSystemService(LocationManager.class);
            if (manager != null) {
                List<String> names = manager.getAllProviders();
                gps = names.contains(LocationManager.GPS_PROVIDER);
                network = names.contains(LocationManager.NETWORK_PROVIDER);
            }
        } catch (RuntimeException unavailable) { Log.w("E900Settings", "Location provider list unavailable"); }
        if (gps && network) return Settings.Secure.LOCATION_MODE_HIGH_ACCURACY;
        if (gps) return Settings.Secure.LOCATION_MODE_SENSORS_ONLY;
        if (network) return Settings.Secure.LOCATION_MODE_BATTERY_SAVING;
        return Settings.Secure.LOCATION_MODE_OFF;
    }

    static void row(SettingsActivity host) {
        boolean on = scanEnabled(host);
        if (!SystemRoutes.secure(host) && host.routeRow("位置信息", "管理系统定位开关",
                new Intent(Settings.ACTION_LOCATION_SOURCE_SETTINGS))) return;
        boolean provider = supportedMode(host) != Settings.Secure.LOCATION_MODE_OFF;
        String status = on ? "已开启" : "已关闭";
        host.toggle("位置信息", status + (provider ? "  ·  用于扫描附近的无线设备" : "  ·  仅控制扫描，未检测到定位服务"), on,
                () -> change(host, !scanEnabled(host), null));
    }

    static void change(SettingsActivity host, boolean enable, Runnable after) {
        if (restricted(host, UserManager.DISALLOW_CONFIG_LOCATION)
                || (enable && restricted(host, UserManager.DISALLOW_SHARE_LOCATION))) {
            host.info("位置信息受限", "当前用户或设备管理策略限制了位置设置，请联系设备管理员。");
            return;
        }
        if (!SystemRoutes.secure(host)) {
            if (!host.external(new Intent(Settings.ACTION_LOCATION_SOURCE_SETTINGS)))
                host.info("无法切换位置信息", "设置缺少系统写入权限，且设备未提供其他位置设置页。");
            return;
        }
        int supported = supportedMode(host);
        // A TV can support nearby discovery without a coordinate provider. Use the
        // network mode declared by the 8188 vendor image, never enable absent GPS.
        int mode = !enable ? Settings.Secure.LOCATION_MODE_OFF : supported != Settings.Secure.LOCATION_MODE_OFF
                ? supported : Settings.Secure.LOCATION_MODE_BATTERY_SAVING;
        String label = enable ? "开启" : "关闭";
        String body = enable ? "Android 9 扫描附近的 Wi-Fi 和蓝牙设备需要开启此开关。已获授权的应用也能访问位置信息。"
                : "关闭后可能无法扫描附近的 Wi-Fi 和蓝牙设备。";
        if (enable && supported == Settings.Secure.LOCATION_MODE_OFF)
            body += "\n\n此设备没有可用的定位服务。开启后可请求附近设备扫描，无法提供地理坐标。";
        host.confirm(label + "位置信息", body, label, () -> {
            boolean accepted;
            try {
                accepted = Settings.Secure.putInt(host.getContentResolver(), Settings.Secure.LOCATION_MODE, mode);
            } catch (RuntimeException denied) {
                Log.w("E900Settings", "Location mode rejected", denied);
                accepted = false;
            }
            // A provider change that was already applied can return false. Read it back.
            host.checkLocation(enable, after, accepted, 0);
        });
    }
}
