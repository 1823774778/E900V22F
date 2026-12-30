package com.e900v22f.suite;

import android.Manifest;
import android.bluetooth.BluetoothAdapter;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ActivityInfo;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.media.AudioManager;
import android.net.wifi.WifiManager;
import android.os.Build;
import android.provider.Settings;
import android.util.Log;

import java.util.ArrayList;
import java.util.List;

/** Resolve the actual handler before advertising or starting an OEM settings route. */
final class SystemRoutes {
    static final String NOTIFICATION = "android.settings.ACTION_NOTIFICATION_LISTENER_SETTINGS";
    static final String DREAM = "android.settings.DREAM_SETTINGS";
    static final String ETHERNET = "android.settings.ETHERNET_SETTINGS";
    static final String START_HOME = "com.fiberhome.starthome";
    static final String FIBERHOME = "com.fiberhome.settings";
    private SystemRoutes() {}

    static boolean has(Context c, String permission) {
        return c.checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED;
    }

    static boolean secure(Context c) {
        return Build.VERSION.SDK_INT == 28 && has(c, Manifest.permission.WRITE_SECURE_SETTINGS);
    }

    static boolean allowed(Context c, ActivityInfo a) {
        return a != null && a.enabled && a.applicationInfo.enabled && a.exported
                && (a.permission == null || has(c, a.permission));
    }

    static boolean available(Context c, ComponentName component) {
        try { return allowed(c, c.getPackageManager().getActivityInfo(component, 0)); }
        catch (PackageManager.NameNotFoundException | RuntimeException e) { return false; }
    }

    static boolean system(ApplicationInfo app) {
        return (app.flags & (ApplicationInfo.FLAG_SYSTEM | ApplicationInfo.FLAG_UPDATED_SYSTEM_APP)) != 0;
    }

    /** Never follow our own action or a third-party lookalike to a permission dialog. */
    static Intent external(Context c, Intent query) {
        try {
            for (ResolveInfo r : c.getPackageManager().queryIntentActivities(query, PackageManager.MATCH_DEFAULT_ONLY)) {
                ActivityInfo a = r.activityInfo;
                if (!allowed(c, a) || c.getPackageName().equals(a.packageName) || !system(a.applicationInfo)
                        || a.name.endsWith(".EmptyStubActivity")) continue;
                return new Intent(query).setClassName(a.packageName, a.name);
            }
        } catch (RuntimeException ignored) { }
        return null;
    }

    static Intent fh(Context c, String page) {
        return external(c, new Intent("fiberhome.intent.action." + page).setPackage(FIBERHOME));
    }

    static Intent permissionPage(Context c) {
        Intent manager = external(c, new Intent("android.intent.action.MANAGE_APP_PERMISSIONS")
                .putExtra(Intent.EXTRA_PACKAGE_NAME, c.getPackageName()));
        return manager != null ? manager : external(c, new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                android.net.Uri.fromParts("package", c.getPackageName(), null)));
    }

    static boolean wifi(Context c) {
        if (!c.getPackageManager().hasSystemFeature(PackageManager.FEATURE_WIFI)) return false;
        try {
            WifiManager manager = c.getApplicationContext().getSystemService(WifiManager.class);
            return manager != null && manager.getWifiState() != WifiManager.WIFI_STATE_UNKNOWN;
        } catch (RuntimeException e) { return false; }
    }

    static BluetoothAdapter bluetooth(Context c) {
        try {
            if (Build.VERSION.SDK_INT > 30 || !c.getPackageManager().hasSystemFeature(PackageManager.FEATURE_BLUETOOTH)) return null;
            BluetoothAdapter adapter = BluetoothAdapter.getDefaultAdapter();
            return adapter != null && adapter.getState() != BluetoothAdapter.ERROR ? adapter : null;
        } catch (RuntimeException e) { return null; }
    }

    static boolean adjustableVolume(Context c) {
        try {
            AudioManager manager = c.getSystemService(AudioManager.class);
            return manager != null && !manager.isVolumeFixed() && manager.getStreamMaxVolume(AudioManager.STREAM_MUSIC) > 0;
        } catch (RuntimeException e) { return false; }
    }

    static Intent homeIntent() {
        return new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME).addCategory(Intent.CATEGORY_DEFAULT);
    }

    static List<ComponentName> homes(Context c) {
        List<ComponentName> result = new ArrayList<>();
        for (ResolveInfo r : c.getPackageManager().queryIntentActivities(homeIntent(), PackageManager.MATCH_DEFAULT_ONLY)) {
            ActivityInfo a = r.activityInfo;
            if (!allowed(c, a) || "android".equals(a.packageName) || c.getPackageName().equals(a.packageName)
                    || START_HOME.equals(a.packageName) || a.name.endsWith(".FallbackHome")) continue;
            ComponentName item = new ComponentName(a.packageName, a.name);
            if (!result.contains(item)) result.add(item);
        }
        if (vendorHome(c)) LegacyHome.filter(result);
        return result;
    }

    static boolean vendorHome(Context c) {
        return LegacyHome.vendor(c);
    }

    static void choose(Context c, ComponentName target) {
        if (!homes(c).contains(target)) throw new IllegalArgumentException("Not an installed home");
        c.getSharedPreferences("home", Context.MODE_PRIVATE).edit().putString("selected", target.flattenToString()).apply();
        publishHome(c, target);
        if (BootReceiver.HALOTV.equals(target) && vendorHome(c)) LegacyHome.migrate(c);
        LegacyHome.sync(c, target);
    }

    // The 8188 resolver points to FHStartHome. Report the actual downstream HOME.
    static void publishHome(Context c, ComponentName chosen) {
        if (!secure(c) || !system(c.getApplicationInfo()) || !vendorHome(c)) return;
        try {
            String key = "e900v22f_default_home";
            String value = chosen == null ? "" : chosen.flattenToString();
            if (!value.equals(Settings.Secure.getString(c.getContentResolver(), key)))
                Settings.Secure.putString(c.getContentResolver(), key, value);
        } catch (RuntimeException e) { Log.w("E900Settings", "Cannot report HOME selection", e); }
    }

    static ComponentName resolvedHome(Context c) {
        try {
            ComponentName current = homeIntent().resolveActivity(c.getPackageManager());
            List<ComponentName> options = homes(c);
            if (vendorHome(c)) {
                String saved = c.getSharedPreferences("home", Context.MODE_PRIVATE).getString("selected", "");
                ComponentName chosen = ComponentName.unflattenFromString(saved);
                if (options.contains(chosen)) return chosen;
                if (options.contains(BootReceiver.HALOTV)) return BootReceiver.HALOTV;
                if (options.contains(current)) return current;
                if (!options.isEmpty()) return options.get(0);
            }
            if (options.contains(current)) return current;
        } catch (RuntimeException ignored) { }
        return null;
    }

    static Intent homePicker(Context c) {
        if (vendorHome(c) || homes(c).size() < 2) return null;
        Intent system = external(c, new Intent(Settings.ACTION_HOME_SETTINGS));
        if (system != null) return system;
        ComponentName resolver = new ComponentName("android", "com.android.internal.app.ResolverActivity");
        if (available(c, resolver)) return homeIntent().setComponent(resolver);
        return resolvedHome(c) == null ? homeIntent() : null;
    }

    /** Keep optional system actions aligned with the hardware. */
    static void publish(Context c) {
        if (vendorHome(c)) {
            ComponentName home = resolvedHome(c);
            publishHome(c, home);
            if (BootReceiver.HALOTV.equals(home)) LegacyHome.migrate(c);
            LegacyHome.sync(c, home);
        }
        alias(c, "WifiSettings", wifi(c));
        alias(c, "BluetoothSettings", bluetooth(c) != null);
        alias(c, "EthernetSettings", c.getPackageManager().hasSystemFeature(PackageManager.FEATURE_ETHERNET)
                || fh(c, "ETHERNET") != null);
        alias(c, "AccessSettings", secure(c));
    }

    private static void alias(Context c, String name, boolean supported) {
        ComponentName alias = new ComponentName(c.getPackageName(), c.getPackageName() + "." + name);
        PackageManager pm = c.getPackageManager();
        int state = supported ? PackageManager.COMPONENT_ENABLED_STATE_ENABLED : PackageManager.COMPONENT_ENABLED_STATE_DISABLED;
        try {
            if (pm.getComponentEnabledSetting(alias) != state)
                pm.setComponentEnabledSetting(alias, state, PackageManager.DONT_KILL_APP);
        } catch (RuntimeException e) { Log.w("E900Settings", "Cannot publish " + name, e); }
    }
}
