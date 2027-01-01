package cn.tide.tv;

import android.content.ComponentName;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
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
                WriteAccess.add(host, rows, app);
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
