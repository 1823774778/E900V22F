package cn.tide.tv;

import android.app.AppOpsManager;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.provider.Settings;
import java.util.Arrays;
import java.util.List;
import cn.tide.tv.HarborActivity.Entry;

final class WriteAccess {
    private static final String[][] OPS = {
        {"WRITE_SETTINGS", "修改系统设置", "WRITE_SETTINGS"},
        {"SYSTEM_ALERT_WINDOW", "悬浮窗", "SYSTEM_ALERT_WINDOW"},
        {"GET_USAGE_STATS", "使用情况访问", "PACKAGE_USAGE_STATS"},
        {"REQUEST_INSTALL_PACKAGES", "安装未知应用", "REQUEST_INSTALL_PACKAGES"}
    };
    private static final String[] RUNTIME = {"RECORD_AUDIO", "CAMERA", "ACCESS_FINE_LOCATION",
            "ACCESS_COARSE_LOCATION", "READ_EXTERNAL_STORAGE", "WRITE_EXTERNAL_STORAGE",
            "READ_CONTACTS", "WRITE_CONTACTS", "READ_CALENDAR", "WRITE_CALENDAR", "BODY_SENSORS"};

    static boolean managed(String permission) {
        for (String[] op : OPS) if (permission.equals("android.permission." + op[2])) return true;
        for (String code : RUNTIME) if (permission.equals("android.permission." + code)) return true;
        return false;
    }

    static void add(HarborActivity host, List<Entry> rows, ApplicationInfo app) {
        PackageManager pm = host.getPackageManager();
        String pkg = app.packageName;
        if (app.uid < 10000 || app.uid >= 100000 || pkg.equals(host.getPackageName())) return;
        try {
            android.content.pm.PackageInfo info = pm.getPackageInfo(pkg, PackageManager.GET_PERMISSIONS | PackageManager.GET_SERVICES);
            if (info.sharedUserId != null || info.applicationInfo.uid != app.uid) return;
            List<String> requested = info.requestedPermissions == null ? java.util.Collections.emptyList()
                    : Arrays.asList(info.requestedPermissions);
            for (String[] spec : OPS) {
                String permission = "android.permission." + spec[2];
                if (!requested.contains(permission)) continue;
                String op = "android:" + spec[0].toLowerCase(java.util.Locale.ROOT);
                int mode = host.getSystemService(AppOpsManager.class).checkOpNoThrow(op, app.uid, pkg);
                boolean allow = mode == AppOpsManager.MODE_ALLOWED || (mode == AppOpsManager.MODE_DEFAULT
                        && !spec[0].equals("REQUEST_INSTALL_PACKAGES") && pm.checkPermission(permission, pkg) == 0);
                row(host, rows, app, spec[1], spec[0], allow);
            }
            if (app.targetSdkVersion >= 23) for (String code : RUNTIME) {
                String permission = "android.permission." + code;
                if (!requested.contains(permission)) continue;
                if (code.equals("CAMERA") && !pm.hasSystemFeature(PackageManager.FEATURE_CAMERA_ANY)) continue;
                if (code.equals("BODY_SENSORS") && !pm.hasSystemFeature(PackageManager.FEATURE_SENSOR_HEART_RATE)) continue;
                row(host, rows, app, pm.getPermissionInfo(permission, 0).loadLabel(pm).toString(),
                        code, pm.checkPermission(permission, pkg) == 0);
            }
            if (info.services != null && Alerts.available(host)) for (android.content.pm.ServiceInfo service : info.services) {
                if (!"android.permission.BIND_NOTIFICATION_LISTENER_SERVICE".equals(service.permission)) continue;
                android.content.ComponentName component = new android.content.ComponentName(pkg, service.name);
                boolean enabled = android.provider.Settings.Secure.getString(host.getContentResolver(),
                        "enabled_notification_listeners") != null && listed(host, component);
                row(host, rows, app, "读取通知 · " + service.loadLabel(pm), "LISTENER/" + service.name, enabled);
            }
            android.os.PowerManager power = host.getSystemService(android.os.PowerManager.class);
            if (power != null && (Device.HOME.equals(pkg) || requested.contains("android.permission.REQUEST_IGNORE_BATTERY_OPTIMIZATIONS")))
                row(host, rows, app, "电池优化豁免", "BATTERY", power.isIgnoringBatteryOptimizations(pkg));
        } catch (PackageManager.NameNotFoundException | RuntimeException unavailable) {
            host.tip("无法读取应用授权");
        }
    }

    private static boolean listed(HarborActivity host, android.content.ComponentName component) {
        String raw = Settings.Secure.getString(host.getContentResolver(), "enabled_notification_listeners");
        if (raw != null) for (String part : raw.split(":"))
            if (component.equals(android.content.ComponentName.unflattenFromString(part))) return true;
        return false;
    }

    private static void row(HarborActivity host, List<Entry> rows, ApplicationInfo app, String title, String op, boolean enabled) {
        String name = app.loadLabel(host.getPackageManager()).toString();
        String note = op.startsWith("LISTENER/") ? "可读取和清除通知。" : "撤销权限可能使应用重新启动。";
        rows.add(new Entry(R.drawable.ic_tune, title, enabled ? "已允许" : "未允许", enabled, () ->
                host.confirm(title, name + "（" + app.packageName + "）\n" + note, enabled ? "禁止" : "允许",
                        () -> request(host, app.packageName, app.uid, op, !enabled))));
    }

    static void request(HarborActivity host, String pkg, int uid, String op, boolean grant) {
        java.io.File key = new java.io.File(host.getFilesDir(), "permission.request");
        String token = java.util.UUID.randomUUID().toString();
        String value = token + ":" + uid + ":" + pkg + ":" + op + ":" + (grant ? "allow" : "ignore");
        try {
            if (android.os.Process.myUid() >= 100000 || !Device.unlocked(host)) return;
            if (key.exists() && System.currentTimeMillis() >= key.lastModified() && System.currentTimeMillis() - key.lastModified() < 12000) { host.tip("请等待上次操作完成"); return; }
            java.io.File temp = new java.io.File(host.getFilesDir(), "permission.tmp");
            java.nio.file.Files.write(temp.toPath(), (value + "\n").getBytes(java.nio.charset.StandardCharsets.UTF_8));
            if (!temp.renameTo(key)) throw new java.io.IOException();
        } catch (SecurityException | java.io.IOException denied) { host.tip("当前固件不支持授权"); return; }
        host.tip("正在核对授权…");
        host.page.postDelayed(new Runnable() {
            int tries;
            public void run() {
                String result = Settings.Global.getString(host.getContentResolver(), "tide_write_result");
                if (token.equals(result) || ("failed-" + token).equals(result) || ++tries >= 30) {
                    try {
                        if (key.exists() && value.equals(new String(java.nio.file.Files.readAllBytes(key.toPath()),
                                java.nio.charset.StandardCharsets.UTF_8).trim())) key.delete();
                    } catch (java.io.IOException ignored) { }
                    if (host.isDestroyed() || host.isFinishing()) return;
                    host.tip(token.equals(result) ? "权限已生效" : "未确认授权，请查看实际状态");
                    host.redraw();
                } else host.page.postDelayed(this, 400);
            }
        }, 400);
    }
}
