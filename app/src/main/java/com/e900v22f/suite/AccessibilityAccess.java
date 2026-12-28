package com.e900v22f.suite;

import android.accessibilityservice.AccessibilityServiceInfo;
import android.content.ComponentName;
import android.content.Context;
import android.content.pm.ServiceInfo;
import android.provider.Settings;
import android.text.TextUtils;
import android.view.accessibility.AccessibilityManager;

import java.util.ArrayList;
import java.util.List;

/** Only edit the selected entry. The system owns the global state of other services. */
final class AccessibilityAccess {
    private static final String KEY = Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES;
    private AccessibilityAccess() {}

    static List<ServiceInfo> installed(Context c) {
        List<ServiceInfo> entries = new ArrayList<>();
        AccessibilityManager manager = c.getSystemService(AccessibilityManager.class);
        if (manager != null) for (AccessibilityServiceInfo service : manager.getInstalledAccessibilityServiceList()) {
            if (service.getResolveInfo() == null) continue;
            ServiceInfo info = service.getResolveInfo().serviceInfo;
            if (info != null && info.enabled && info.applicationInfo.enabled && info.exported
                    && android.Manifest.permission.BIND_ACCESSIBILITY_SERVICE.equals(info.permission)) entries.add(info);
        }
        return entries;
    }

    static boolean enabled(Context c, ComponentName target) {
        String list = Settings.Secure.getString(c.getContentResolver(), KEY);
        if (list != null) for (String item : list.split(":")) {
            if (target.equals(ComponentName.unflattenFromString(item))) return true;
        }
        return false;
    }

    static synchronized boolean set(Context c, ComponentName target, boolean on) {
        if (!SystemRoutes.secure(c)) return false;
        try {
            boolean found = false;
            for (ServiceInfo info : installed(c)) {
                if (target.equals(new ComponentName(info.packageName, info.name))) found = true;
            }
            if (!found) return false;
            String list = Settings.Secure.getString(c.getContentResolver(), KEY);
            List<String> next = new ArrayList<>();
            if (list != null) for (String item : list.split(":")) {
                if (!item.isEmpty() && !target.equals(ComponentName.unflattenFromString(item))) next.add(item);
            }
            if (on) next.add(target.flattenToString());
            if (!Settings.Secure.putString(c.getContentResolver(), KEY, TextUtils.join(":", next))) return false;
            if (on || next.isEmpty()) {
                Settings.Secure.putInt(c.getContentResolver(), Settings.Secure.ACCESSIBILITY_ENABLED, on ? 1 : 0);
            }
            return enabled(c, target) == on && (!on || Settings.Secure.getInt(c.getContentResolver(),
                    Settings.Secure.ACCESSIBILITY_ENABLED, 0) == 1);
        } catch (RuntimeException e) { return false; }
    }
}
