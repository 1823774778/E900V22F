package cn.tide.tv;

import android.app.AppOpsManager;
import android.content.ComponentName;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.os.PowerManager;
import android.provider.Settings;
import android.text.TextUtils;

import java.util.ArrayList;
import java.util.List;
import cn.tide.tv.HarborActivity.Entry;

final class HaloAccess {
    private final HarborActivity host;

    HaloAccess(HarborActivity host) { this.host = host; }

    void show() {
        host.menu("应用管理", "HaloTV 权限", () -> {
            List<Entry> rows = new ArrayList<>();
            PackageManager pm = host.getPackageManager();
            try {
                ApplicationInfo app = pm.getApplicationInfo(Device.HOME, 0);
                rows.add(service("桌面守护", "HomeGuardService", Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES,
                        "允许 HaloTV 通过无障碍服务观察窗口和处理遥控按键。"));
                rows.add(notifications());
                rows.add(operation(app, "修改系统设置", "android:write_settings", "android.permission.WRITE_SETTINGS"));
                rows.add(operation(app, "悬浮窗", "android:system_alert_window", "android.permission.SYSTEM_ALERT_WINDOW"));
                rows.add(operation(app, "使用情况访问", "android:get_usage_stats", "android.permission.PACKAGE_USAGE_STATS"));
                rows.add(operation(app, "安装更新包", "android:request_install_packages", null));
                boolean exempt = host.getSystemService(PowerManager.class).isIgnoringBatteryOptimizations(Device.HOME);
                rows.add(queuedAccess("电池优化豁免", "battery", exempt, "允许 HaloTV 在设备空闲时保持后台活动。"));
                boolean startup = pm.checkPermission("android.permission.RECEIVE_BOOT_COMPLETED", Device.HOME)
                        == PackageManager.PERMISSION_GRANTED;
                rows.add(status("接收开机广播", startup ? "已授权" : "未授权"));
                boolean secure = pm.checkPermission("android.permission.WRITE_SECURE_SETTINGS", Device.HOME)
                        == PackageManager.PERMISSION_GRANTED;
                rows.add(status("写入安全设置", secure ? "已授权" : "未授权"));
            } catch (PackageManager.NameNotFoundException missing) {
                rows.add(status("HaloTV", "未安装"));
            }
            return rows;
        });
    }

    private Entry operation(ApplicationInfo app, String label, String op, String permission) {
        try {
            int mode = host.getSystemService(AppOpsManager.class).checkOpNoThrow(op, app.uid, Device.HOME);
            boolean allowed = mode == AppOpsManager.MODE_ALLOWED || (mode == AppOpsManager.MODE_DEFAULT
                    && permission != null && host.getPackageManager().checkPermission(permission, Device.HOME)
                    == PackageManager.PERMISSION_GRANTED);
            String code;
            switch (op) {
                case "android:write_settings": code = "WRITE_SETTINGS"; break;
                case "android:system_alert_window": code = "SYSTEM_ALERT_WINDOW"; break;
                case "android:get_usage_stats": code = "GET_USAGE_STATS"; break;
                case "android:request_install_packages": code = "REQUEST_INSTALL_PACKAGES"; break;
                default: return status(label, allowed ? "已允许" : "未允许");
            }
            return queuedAccess(label, code, allowed, "仅对 HaloTV 生效。");
        } catch (RuntimeException unavailable) {
            return status(label, "无法读取");
        }
    }

    private Entry notifications() {
        ComponentName listener = new ComponentName(Device.HOME, "app.orchard.tv.guard.RevivalListener");
        boolean enabled = listed(listener, "enabled_notification_listeners", new ArrayList<>());
        return queuedAccess("通知使用权", "notifications", enabled, "此权限允许 HaloTV 读取通知内容。");
    }

    private Entry queuedAccess(String title, String code, boolean enabled, String description) {
        String key = "tide_halo_" + code;
        String pending = Settings.Global.getString(host.getContentResolver(), key);
        boolean queued = "allow".equals(pending) || "ignore".equals(pending);
        String state = enabled ? "已允许" : "未允许";
        if ("allow".equals(pending)) state += " · 重启后允许";
        if ("ignore".equals(pending)) state += " · 重启后关闭";
        String action = queued ? "撤销修改" : enabled ? "关闭" : "允许";
        String choice = queued ? null : enabled ? "ignore" : "allow";
        return new Entry(R.drawable.ic_tune, title, state, () ->
                host.confirm(title, description + " 下次启动时应用修改，重启后请核对实际状态。", action, () -> {
                    try {
                        if (!Settings.Global.putString(host.getContentResolver(), key, choice))
                            host.tip("保存权限修改失败");
                        host.redraw();
                    } catch (SecurityException denied) { host.tip("无法保存权限修改"); }
                }));
    }

    private Entry status(String title, String state) {
        return new Entry(R.drawable.ic_dot, title, state + " · 只读",
                () -> host.tip("此权限由 Android 管理，潮汐仅可查看状态"));
    }

    private Entry service(String title, String name, String key, String description) {
        ComponentName component = new ComponentName(Device.HOME, "app.orchard.tv.guard." + name);
        boolean enabled = listed(component, key, new ArrayList<>());
        return new Entry(R.drawable.ic_tune, title, enabled ? "已启用" : "未启用", enabled, () ->
                host.confirm(title, enabled ? "关闭 HaloTV 的" + title + "？" : description,
                        enabled ? "关闭" : "允许", () -> {
                            try {
                                host.getPackageManager().getServiceInfo(component, 0);
                                List<String> others = new ArrayList<>();
                                listed(component, key, others);
                                if (!enabled) others.add(component.flattenToString());
                                boolean changed = Settings.Secure.putString(host.getContentResolver(), key, TextUtils.join(":", others));
                                if (changed && !enabled && key.equals(Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES))
                                    changed = Settings.Secure.putInt(host.getContentResolver(), Settings.Secure.ACCESSIBILITY_ENABLED, 1);
                                if (!changed || listed(component, key, new ArrayList<>()) == enabled)
                                    host.tip("系统未接受权限变更");
                                host.refreshSoon();
                            } catch (PackageManager.NameNotFoundException | SecurityException failed) {
                                host.tip("当前系统或桌面版本不支持该服务");
                            }
                        }));
    }

    private boolean listed(ComponentName component, String key, List<String> others) {
        String current = Settings.Secure.getString(host.getContentResolver(), key);
        boolean found = false;
        if (current != null) for (String item : current.split(":")) {
            if (component.equals(ComponentName.unflattenFromString(item))) found = true;
            else if (!item.isEmpty()) others.add(item);
        }
        return found;
    }
}
