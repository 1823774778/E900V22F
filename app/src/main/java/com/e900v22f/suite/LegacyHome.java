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

    private static final ComponentName FH = new ComponentName(SystemRoutes.START_HOME,
            SystemRoutes.START_HOME + ".MainActivity");
    private static final String SAVED = "fh-home-previous";
    private static final String HIDE = "hide-fh-tile";
    private LegacyHome() {}

    // HaloTV 5.4 adds a separate stock-home tile for exported HOME activities,
    // even when they have no LAUNCHER entry. Only manage the shipped FH trampoline.
    static boolean vendor(Context c) {
        try {
            android.content.pm.ActivityInfo info = c.getPackageManager().getActivityInfo(
                    FH, PackageManager.MATCH_DISABLED_COMPONENTS);
            return SystemRoutes.system(info.applicationInfo) && info.exported && info.applicationInfo.enabled
                    && (SystemRoutes.available(c, FH) || c.getSharedPreferences("home", 0).contains(SAVED));
        } catch (PackageManager.NameNotFoundException | RuntimeException missing) { return false; }
    }

    static boolean hidden(Context c) {
        return c.getSharedPreferences("home", 0).contains(SAVED) && !SystemRoutes.available(c, FH);
    }

    static boolean canManage(Context c) {
        return SystemRoutes.system(c.getApplicationInfo()) && vendor(c)
                && SystemRoutes.has(c, "android.permission.CHANGE_COMPONENT_ENABLED_STATE");
    }

    static void preferHidden(Context c, boolean hide) {
        c.getSharedPreferences("home", 0).edit().putBoolean(HIDE, hide).apply();
        sync(c, SystemRoutes.resolvedHome(c));
    }

    static boolean shouldHide(boolean requested, boolean haloSelected, boolean haloReady,
                              boolean hasOtherHome) {
        return requested && haloSelected && haloReady && !hasOtherHome;
    }

    static void sync(Context c, ComponentName selected) {
        if (!canManage(c)) return;
        SharedPreferences prefs = c.getSharedPreferences("home", 0);
        PackageManager pm = c.getPackageManager();
        try {
            boolean ready = false, other = false;
            for (ResolveInfo r : pm.queryIntentActivities(SystemRoutes.homeIntent(), PackageManager.MATCH_DEFAULT_ONLY)) {
                if (r.priority < 0 || !SystemRoutes.allowed(c, r.activityInfo)) continue;
                ComponentName component = new ComponentName(r.activityInfo.packageName, r.activityInfo.name);
                if (BootReceiver.HALOTV.equals(component)) ready = true;
                else if (!FH.equals(component)) other = true;
            }
            int current = pm.getComponentEnabledSetting(FH);
            int disabled = PackageManager.COMPONENT_ENABLED_STATE_DISABLED;
            if (shouldHide(prefs.getBoolean(HIDE, true), BootReceiver.HALOTV.equals(selected), ready, other)) {
                if (current != PackageManager.COMPONENT_ENABLED_STATE_DEFAULT
                        && current != PackageManager.COMPONENT_ENABLED_STATE_ENABLED) return;
                // Save the previous override before touching the dispatcher, including across reboot.
                if (!prefs.edit().putInt(SAVED, current).commit()) return;
                pm.setComponentEnabledSetting(FH, disabled, PackageManager.DONT_KILL_APP);
                if (BootReceiver.HALOTV.equals(SystemRoutes.homeIntent().resolveActivity(pm))) return;
            }
            if (prefs.contains(SAVED)) {
                if (pm.getComponentEnabledSetting(FH) == disabled)
                    pm.setComponentEnabledSetting(FH, prefs.getInt(SAVED, 0), PackageManager.DONT_KILL_APP);
                prefs.edit().remove(SAVED).apply();
            }
        } catch (RuntimeException failure) { Log.w("E900Settings", "Cannot update FH HOME tile", failure); }
    }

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
            for (String category : new String[]{Intent.CATEGORY_LEANBACK_LAUNCHER, Intent.CATEGORY_LAUNCHER, Intent.CATEGORY_HOME}) {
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
