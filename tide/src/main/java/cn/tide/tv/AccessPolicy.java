package cn.tide.tv;

import android.content.pm.ActivityInfo;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.content.pm.PermissionInfo;
import android.content.pm.ServiceInfo;
import java.util.Arrays;

/** Shared by the settings UI and the fixed-operation system worker. */
final class AccessPolicy {
    enum Special {
        NOTIFICATIONS("通知权限", null, null),
        SYSTEM_ALERT_WINDOW("悬浮窗", "SYSTEM_ALERT_WINDOW", "android:system_alert_window"),
        WRITE_SETTINGS("修改系统设置", "WRITE_SETTINGS", "android:write_settings"),
        GET_USAGE_STATS("使用情况访问", "PACKAGE_USAGE_STATS", "android:get_usage_stats"),
        REQUEST_INSTALL_PACKAGES("安装未知应用", "REQUEST_INSTALL_PACKAGES", "android:request_install_packages"),
        LISTENER("读取通知", null, null),
        ACCESSIBILITY("无障碍服务", null, null),
        POLICY("勿扰模式使用权", "ACCESS_NOTIFICATION_POLICY", null),
        PICTURE_IN_PICTURE("画中画", null, "android:picture_in_picture"),
        RUN_ANY_IN_BACKGROUND("允许后台活动", null, "android:run_any_in_background"),
        BATTERY("电池优化豁免", null, null);

        final String title, permission, appOp;

        Special(String title, String permission, String appOp) {
            this.title = title;
            this.permission = permission == null ? null : "android.permission." + permission;
            this.appOp = appOp;
        }

        boolean applies(PackageInfo app, PackageManager pm) {
            if (permission != null) return requested(app, permission);
            if (this == PICTURE_IN_PICTURE) {
                if (!pm.hasSystemFeature(PackageManager.FEATURE_PICTURE_IN_PICTURE) || app.activities == null) return false;
                // ActivityInfo.FLAG_SUPPORTS_PICTURE_IN_PICTURE on Android 9.
                for (ActivityInfo activity : app.activities) if ((activity.flags & 0x400000) != 0) return true;
                return false;
            }
            if (this == LISTENER || this == ACCESSIBILITY) {
                if (app.services != null) for (ServiceInfo service : app.services)
                    if (accepts(service)) return true;
                return false;
            }
            return true;
        }

        boolean accepts(ServiceInfo service) {
            return service.enabled && (this == LISTENER
                    ? "android.permission.BIND_NOTIFICATION_LISTENER_SERVICE".equals(service.permission)
                    : this == ACCESSIBILITY && "android.permission.BIND_ACCESSIBILITY_SERVICE".equals(service.permission));
        }
    }

    static boolean target(int uid, String sharedUserId) {
        return uid >= 10000 && uid < 100000 && sharedUserId == null;
    }

    static boolean requested(PackageInfo app, String permission) {
        return app.requestedPermissions != null && Arrays.asList(app.requestedPermissions).contains(permission);
    }

    static boolean permission(int protection) {
        return (protection & PermissionInfo.PROTECTION_MASK_BASE) == PermissionInfo.PROTECTION_DANGEROUS;
    }

    static boolean fixed(int flags) {
        // PackageManager.FLAG_PERMISSION_POLICY_FIXED / FLAG_PERMISSION_SYSTEM_FIXED.
        return (flags & (4 | 16)) != 0;
    }

    static boolean allowed(int mode, Special special, boolean granted) {
        if (mode == android.app.AppOpsManager.MODE_ALLOWED) return true;
        if (mode != android.app.AppOpsManager.MODE_DEFAULT) return false;
        if (special == Special.REQUEST_INSTALL_PACKAGES) return false;
        return special == Special.PICTURE_IN_PICTURE || special == Special.RUN_ANY_IN_BACKGROUND || granted;
    }

    private AccessPolicy() { }
}
