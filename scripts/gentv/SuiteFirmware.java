package com.gentv.tv;

import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ActivityInfo;
import android.content.pm.ComponentInfo;
import android.content.pm.PackageManager;
import android.provider.Settings;

/** Bridge only to actual 8188 system activities. No privileged operations in the launcher. */
final class SuiteFirmware {
    private SuiteFirmware() { }

    // The device enables supported settings aliases at runtime. Android 9
    // may still report their manifest default in ComponentInfo.enabled.
    static boolean enabled(Context context, ComponentInfo info) {
        if (info.enabled) return true;
        try {
            return context.getPackageManager().getComponentEnabledSetting(
                    new ComponentName(info.packageName, info.name)) == PackageManager.COMPONENT_ENABLED_STATE_ENABLED;
        } catch (RuntimeException unavailable) { return false; }
    }

    static Intent update(Context context) {
        Intent query = new Intent("android.settings.SYSTEM_UPDATE_SETTINGS").setPackage("com.e900v22f.suite");
        ActivityInfo target = SystemSettings.systemActivity(context, query);
        return target == null ? null : query.setClassName(target.packageName, target.name);
    }

    static boolean canAuthorize(Context context, String action) {
        return SystemSettings.systemActivity(context, new Intent(action)) != null;
    }

    static ComponentName selectedHome(Context context) {
        try {
            String choice = Settings.Secure.getString(context.getContentResolver(), "e900v22f_default_home");
            if (choice == null) return null;
            ComponentName selected = ComponentName.unflattenFromString(choice);
            if (selected == null) return null;
            ActivityInfo info = context.getPackageManager().getActivityInfo(selected, 0);
            return enabled(context, info) && info.exported && info.applicationInfo.enabled ? selected : null;
        } catch (Exception unavailable) { return null; }
    }
}
