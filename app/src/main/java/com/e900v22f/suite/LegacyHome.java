package com.e900v22f.suite;

import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.util.Log;

/** The old project launcher can survive a firmware change as an update in /data. */
final class LegacyHome {
    static final String PACKAGE = "com.gentv.tv";
    private static final String CERT = "6a8264ce6645cb5a2c9e9bea0413de9f9122f5db0a6c8cee238b2cb8031e6f5b";

    private LegacyHome() {}

    static void filter(java.util.List<ComponentName> homes) {
        if (homes.contains(BootReceiver.HALOTV))
            homes.removeIf(item -> PACKAGE.equals(item.getPackageName()));
    }

    static void migrate(Context c) {
        SharedPreferences prefs = c.getSharedPreferences("home", Context.MODE_PRIVATE);
        ComponentName saved = ComponentName.unflattenFromString(prefs.getString("selected", ""));
        if (saved != null && PACKAGE.equals(saved.getPackageName()))
            prefs.edit().putString("selected", BootReceiver.HALOTV.flattenToString()).apply();
        if (!SystemRoutes.system(c.getApplicationInfo()) ||
                !SystemRoutes.has(c, "android.permission.CHANGE_COMPONENT_ENABLED_STATE")) return;
        PackageManager pm = c.getPackageManager();
        try {
            byte[] digest = new byte[32];
            for (int i = 0; i < digest.length; i++)
                digest[i] = (byte) Integer.parseInt(CERT.substring(i * 2, i * 2 + 2), 16);
            if (!pm.hasSigningCertificate(PACKAGE, digest, PackageManager.CERT_INPUT_SHA256)) return;
            for (String category : new String[]{Intent.CATEGORY_LEANBACK_LAUNCHER, Intent.CATEGORY_LAUNCHER}) {
                Intent icons = new Intent(Intent.ACTION_MAIN).addCategory(category).setPackage(PACKAGE);
                for (ResolveInfo match : pm.queryIntentActivities(icons, 0)) {
                    if (match.activityInfo == null || !PACKAGE.equals(match.activityInfo.packageName)) continue;
                    ComponentName icon = new ComponentName(PACKAGE, match.activityInfo.name);
                    pm.setComponentEnabledSetting(icon, PackageManager.COMPONENT_ENABLED_STATE_DISABLED,
                            PackageManager.DONT_KILL_APP);
                }
            }
        } catch (RuntimeException unavailable) {
            Log.w("E900Settings", "Cannot hide legacy launcher entry", unavailable);
        }
    }
}
