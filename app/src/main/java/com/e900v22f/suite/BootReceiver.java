package com.e900v22f.suite;

import android.content.BroadcastReceiver;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Process;
import android.provider.Settings;
import android.util.Log;

/** Runs on every boot: grants runtime permissions, enables the key filter and selects GenTV as Home. */
public class BootReceiver extends BroadcastReceiver {
    private static final String TAG = "E900Boot";
    public static final String VOICE_COMPONENT = "com.e900v22f.suite/com.e900v22f.suite.VoiceKeyService";

    @Override public void onReceive(Context c, Intent i) {
        grant(c, android.Manifest.permission.RECORD_AUDIO);
        grant(c, android.Manifest.permission.ACCESS_FINE_LOCATION);
        grant(c, android.Manifest.permission.ACCESS_COARSE_LOCATION);
        enableVoiceService(c);
        setHome(c);
    }

    private static void grant(Context c, String permission) {
        try {
            PackageManager pm = c.getPackageManager();
            if (c.checkSelfPermission(permission) != PackageManager.PERMISSION_GRANTED) {
                // PackageManager.grantRuntimePermission is a @SystemApi and is not in the
                // public android.jar, so invoke the real method on the privileged install.
                java.lang.reflect.Method grant = pm.getClass().getMethod("grantRuntimePermission",
                        String.class, String.class, android.os.UserHandle.class);
                grant.invoke(pm, c.getPackageName(), permission, Process.myUserHandle());
                Log.i(TAG, "granted " + permission);
            }
        } catch (Throwable t) { Log.w(TAG, "grant " + permission, t); }
    }

    public static void enableVoiceService(Context c) {
        try {
            String enabled = Settings.Secure.getString(c.getContentResolver(), Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES);
            if (enabled == null) enabled = "";
            if (!enabled.contains(VOICE_COMPONENT)) {
                enabled = enabled.length() == 0 ? VOICE_COMPONENT : enabled + ":" + VOICE_COMPONENT;
                Settings.Secure.putString(c.getContentResolver(), Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES, enabled);
            }
            Settings.Secure.putInt(c.getContentResolver(), Settings.Secure.ACCESSIBILITY_ENABLED, 1);
        } catch (Throwable t) { Log.w(TAG, "enable accessibility", t); }
    }

    public static void setHome(Context c) {
        try {
            PackageManager pm = c.getPackageManager();
            ComponentName home = new ComponentName("com.gentv.tv", "com.gentv.tv.MainActivity");
            Intent homeIntent = new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME).setComponent(home);
            // Only take over if GenTV is actually installed.
            if (pm.resolveActivity(homeIntent, 0) == null) return;
            IntentFilter filter = new IntentFilter(Intent.ACTION_MAIN);
            filter.addCategory(Intent.CATEGORY_HOME);
            filter.addCategory(Intent.CATEGORY_DEFAULT);
            pm.clearPackagePreferredActivities("com.gentv.tv");
            pm.addPreferredActivity(filter, IntentFilter.MATCH_CATEGORY_EMPTY, new ComponentName[]{home}, home);
        } catch (Throwable t) { Log.w(TAG, "set home", t); }
    }
}
