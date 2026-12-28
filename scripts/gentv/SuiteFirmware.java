package com.gentv.tv;

import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ActivityInfo;
import android.content.pm.ComponentInfo;
import android.content.pm.PackageManager;
import android.provider.Settings;
import android.widget.ImageView;

/** Bridge only to actual 8188 system activities. No privileged operations in the launcher. */
final class SuiteFirmware {
    private static final String SUITE = "com.e900v22f.suite";
    private SuiteFirmware() { }

    static Intent settings() {
        return new Intent(Settings.ACTION_SETTINGS).setPackage(SUITE);
    }

    static boolean settingsIcon(ImageView view) {
        Context context = view.getContext();
        ActivityInfo activity = SystemSettings.systemActivity(context, settings());
        if (activity == null) return false;
        try {
            view.setImageDrawable(context.getPackageManager().getApplicationIcon(activity.applicationInfo));
            return true;
        } catch (RuntimeException unavailable) { return false; }
    }

    // The device enables supported settings aliases at runtime. Android 9
    // may still report their manifest default in ComponentInfo.enabled.
    static boolean enabled(Context context, ComponentInfo info) {
        if (info.enabled) return true;
        try {
            return context.getPackageManager().getComponentEnabledSetting(
                    new ComponentName(info.packageName, info.name)) == PackageManager.COMPONENT_ENABLED_STATE_ENABLED;
        } catch (RuntimeException unavailable) { return false; }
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
