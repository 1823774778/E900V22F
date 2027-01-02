package cn.tide.tv;

import android.app.AppOpsManager;
import android.content.ComponentName;
import android.content.Intent;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.content.pm.PermissionInfo;
import android.content.pm.ServiceInfo;
import android.os.PowerManager;
import android.provider.Settings;
import org.json.JSONArray;
import org.json.JSONObject;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import cn.tide.tv.AccessPolicy.Special;
import cn.tide.tv.HarborActivity.Entry;

final class WriteAccess {
    static Set<String> add(HarborActivity host, List<Entry> rows, PackageInfo info, Special first) {
        Set<String> shown = new HashSet<>();
        PackageManager pm = host.getPackageManager();
        ApplicationInfo app = info.applicationInfo;
        String pkg = info.packageName;
        if (pkg.equals(host.getPackageName())) return shown;
        if (!AccessPolicy.target(app.uid, info.sharedUserId) || android.os.Process.myUid() >= 100000) {
            rows.add(new Entry(R.drawable.ic_dot, "权限只读", "系统或共享身份",
                    () -> host.tip("此应用的权限由系统管理")));
            return shown;
        }
        JSONObject state = host.access.read(pkg, app.uid);
        List<Special> order = new java.util.ArrayList<>(java.util.Arrays.asList(Special.values()));
        if (first != null && order.remove(first)) order.add(0, first);
        for (Special access : order) {
            if (!access.applies(info, pm)) continue;
            if (access.permission != null) shown.add(access.permission);
            switch (access) {
                case NOTIFICATIONS:
                    remoteState(host, rows, app, state, "notifications", "允许发送通知", access);
                    // Android 9 uses the package notification switch even for newer APKs.
                    shown.add("android.permission.POST_NOTIFICATIONS");
                    break;
                case POLICY:
                    remoteState(host, rows, app, state, "policy", access.title, access);
                    break;
                case ACCESSIBILITY:
                case LISTENER:
                    if (access == Special.LISTENER && !Alerts.available(host)) break;
                    for (ServiceInfo service : info.services) {
                        if (!access.accepts(service)) continue;
                        ComponentName component = new ComponentName(pkg, service.name);
                        String title = access.title + " · " + service.loadLabel(pm);
                        if (Device.HOME.equals(pkg) && service.name.endsWith(".HomeGuardService")) title = "桌面守护";
                        boolean enabled = access == Special.LISTENER ? listed(host, component, "enabled_notification_listeners")
                                : Shortcuts.serviceEnabled(host, component);
                        row(host, rows, app, title, access.name() + "/" + service.name, enabled);
                    }
                    break;
                case BATTERY:
                    PowerManager power = host.getSystemService(PowerManager.class);
                    if (power != null) row(host, rows, app, access.title, access.name(), power.isIgnoringBatteryOptimizations(pkg));
                    break;
                default:
                    Boolean active = allowed(host, app, access.appOp, access.permission, access);
                    if (active == null) unavailable(host, rows, app, access.title);
                    else row(host, rows, app, access.title, access.name(), active);
            }
        }
        if (info.requestedPermissions == null) return shown;
        JSONArray locked = state == null ? null : state.optJSONArray("fixed");
        for (int i = 0; i < info.requestedPermissions.length; i++) {
            String permission = info.requestedPermissions[i];
            if (shown.contains(permission)) continue;
            PermissionInfo entry;
            try { entry = pm.getPermissionInfo(permission, 0); }
            catch (PackageManager.NameNotFoundException missing) { continue; }
            if (!AccessPolicy.permission(entry.protectionLevel)) continue;
            String op = "PERMISSION/" + permission;
            boolean granted = pm.checkPermission(permission, pkg) == PackageManager.PERMISSION_GRANTED;
            String title = entry.loadLabel(pm).toString();
            if (app.targetSdkVersion < 23) {
                String appOp = AppOpsManager.permissionToOp(permission);
                if (appOp == null) continue;
                op = "LEGACY/" + permission;
                Boolean mode = allowed(host, app, appOp, permission, null);
                if (mode == null) {
                    unavailable(host, rows, app, title);
                    shown.add(permission);
                    continue;
                }
                granted = mode;
            }
            boolean fixed = false;
            if (locked != null) for (int k = 0; k < locked.length(); k++) fixed |= i == locked.optInt(k, -1);
            if (fixed) rows.add(new Entry(R.drawable.ic_dot, title, (granted ? "已允许" : "未允许") + " · 系统固定",
                    () -> host.tip("此权限由系统或设备管理员管理")));
            else row(host, rows, app, title, op, granted);
            shown.add(permission);
        }
        return shown;
    }

    private static void remoteState(HarborActivity host, List<Entry> rows, ApplicationInfo app,
                                    JSONObject state, String key, String title, Special special) {
        if (state != null && state.has(key)) row(host, rows, app, title, special.name(), state.optBoolean(key));
        else unavailable(host, rows, app, title);
    }

    private static void unavailable(HarborActivity host, List<Entry> rows, ApplicationInfo app, String title) {
        rows.add(new Entry(R.drawable.ic_dot, title, host.access.pending() ? "正在读取系统状态…" : "无法读取 · 确定重试",
                () -> {
                    host.access.request(app.packageName, app.uid, "INSPECT", true);
                    host.redraw();
                }));
    }

    static Boolean allowed(HarborActivity host, ApplicationInfo app, String op, String permission, Special special) {
        try {
            AppOpsManager manager = host.getSystemService(AppOpsManager.class);
            if (manager == null) return null;
            int mode = manager.checkOpNoThrow(op, app.uid, app.packageName);
            boolean granted = permission != null && host.getPackageManager().checkPermission(permission, app.packageName)
                    == PackageManager.PERMISSION_GRANTED;
            return AccessPolicy.allowed(mode, special, granted);
        } catch (RuntimeException unavailable) { return null; }
    }

    private static boolean listed(HarborActivity host, ComponentName component, String key) {
        String raw = Settings.Secure.getString(host.getContentResolver(), key);
        if (raw != null) for (String part : raw.split(":"))
            if (component.equals(ComponentName.unflattenFromString(part))) return true;
        return false;
    }

    private static String warning(String op, boolean enabled) {
        if (op.equals("NOTIFICATIONS")) return enabled ? "系统将停止此应用的通知并清除现有通知。" : "此应用将可以发送通知。各通知渠道仍沿用原设置。";
        if (enabled) return "撤销权限可能使应用重启或部分功能不可用。";
        if (op.startsWith("LISTENER/")) return "此服务可读取和清除通知，包括通知中的个人信息。";
        if (op.startsWith("ACCESSIBILITY/")) return "此服务可读取屏幕内容并操作其他应用，请只允许信任的服务。";
        if (op.equals("SYSTEM_ALERT_WINDOW")) return "允许此应用在其他应用上层显示，可能遮挡操作界面。";
        if (op.equals("WRITE_SETTINGS")) return "允许此应用更改亮度、音量等系统设置。";
        if (op.equals("GET_USAGE_STATS")) return "允许此应用查看其他应用的使用记录。";
        if (op.equals("REQUEST_INSTALL_PACKAGES")) return "允许此应用请求安装其他应用。请只允许信任的来源。";
        if (op.equals("POLICY")) return "允许此应用更改勿扰模式，可能影响其他应用的声音和通知。";
        if (op.equals("BATTERY") || op.equals("RUN_ANY_IN_BACKGROUND")) return "后台运行可能增加设备耗电。";
        if (op.equals("PICTURE_IN_PICTURE")) return "允许此应用在其他界面显示小型播放窗口。";
        return "允许此应用使用这项权限？";
    }

    private static void row(HarborActivity host, List<Entry> rows, ApplicationInfo app, String title, String op, boolean enabled) {
        String name = app.loadLabel(host.getPackageManager()).toString();
        rows.add(new Entry(R.drawable.ic_tune, title, enabled ? "已允许" : "未允许", enabled, () ->
                host.confirm(title, name + "（" + app.packageName + "）\n" + warning(op, enabled), enabled ? "禁止" : "允许",
                        () -> {
                            if (!op.startsWith("ACCESSIBILITY/")) {
                                host.access.request(app.packageName, app.uid, op, !enabled);
                                return;
                            }
                            ComponentName service = new ComponentName(app.packageName, op.substring("ACCESSIBILITY/".length()));
                            boolean changed = accessibility(host, app, service, !enabled);
                            host.tip(changed ? "无障碍服务设置已生效" : "未能变更无障碍服务");
                            host.redraw();
                        })));
    }

    private static boolean accessibility(HarborActivity host, ApplicationInfo app, ComponentName service, boolean on) {
        try {
            PackageManager pm = host.getPackageManager();
            PackageInfo current = pm.getPackageInfo(app.packageName, 0);
            android.os.UserManager users = host.getSystemService(android.os.UserManager.class);
            if (!Device.unlocked(host) || android.os.Process.myUid() >= 100000 || current.applicationInfo.uid != app.uid
                    || !AccessPolicy.target(app.uid, current.sharedUserId) || users == null
                    || users.hasUserRestriction(android.os.UserManager.DISALLOW_APPS_CONTROL)) return false;
            Intent intent = new Intent("android.accessibilityservice.AccessibilityService").setPackage(app.packageName);
            for (android.content.pm.ResolveInfo item : pm.queryIntentServices(intent, 0)) {
                if (item.serviceInfo != null && service.getClassName().equals(item.serviceInfo.name)
                        && Special.ACCESSIBILITY.accepts(item.serviceInfo))
                    return Shortcuts.configureService(host, service, on);
            }
        } catch (PackageManager.NameNotFoundException | SecurityException unavailable) { return false; }
        return false;
    }

    private WriteAccess() { }
}
