package com.e900v22f.suite;

import android.content.BroadcastReceiver;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.os.UserManager;
import android.provider.Settings;
import android.util.Log;

/** The FH image needs an explicit launch when it misses the cold-boot HOME intent. */
public class BootReceiver extends BroadcastReceiver {
    static final ComponentName GENTV = new ComponentName("com.gentv.tv", "com.gentv.tv.MainActivity");
    static final ComponentName MBOX = new ComponentName("com.droidlogic.mboxlauncher", "com.droidlogic.mboxlauncher.Launcher");
    static final String VOICE_COMPONENT = "com.e900v22f.suite/com.e900v22f.suite.VoiceKeyService";

    @Override public void onReceive(Context c, Intent i) {
        String phase = i.getAction();
        boolean boot = Intent.ACTION_BOOT_COMPLETED.equals(phase);
        if (!boot && !Intent.ACTION_LOCKED_BOOT_COMPLETED.equals(phase) && !Intent.ACTION_MY_PACKAGE_REPLACED.equals(phase)) return;
        BootTrace.record(c, phase, "unlocked=" + unlocked(c));
        if (!unlocked(c)) return;
        SystemRoutes.publish(c);
        if (!SystemRoutes.system(c.getApplicationInfo())) return;
        if (boot) UpdateActivity.afterBoot(c);
        // Provision only once on the box. A service explicitly turned off stays off across reboots.
        SharedPreferences prefs = c.getSharedPreferences("first-start", Context.MODE_PRIVATE);
        ComponentName service = new ComponentName(c, VoiceKeyService.class);
        if (SystemRoutes.secure(c) && !prefs.getBoolean("keys-provisioned", false)) {
            boolean enabled = AccessibilityAccess.enabled(c, service) || AccessibilityAccess.set(c, service, true);
            if (enabled) keysConfigured(c);
            BootTrace.record(c, "voice_service", enabled ? "enabled" : "not enabled");
        }
        if (!boot && !Intent.ACTION_LOCKED_BOOT_COMPLETED.equals(phase)) return;
        int count = Settings.Global.getInt(c.getContentResolver(), Settings.Global.BOOT_COUNT, -1);
        if (count < 0 && !boot) return;
        if (count >= 0 && prefs.getInt("home-request", -1) == count) return;
        if (!HomeActivity.drawn && openHome(c)) prefs.edit().putInt("home-request", count).apply();
    }

    static void keysConfigured(Context c) {
        c.getSharedPreferences("first-start", Context.MODE_PRIVATE).edit().putBoolean("keys-provisioned", true).apply();
    }

    static boolean unlocked(Context c) {
        UserManager user = c.getSystemService(UserManager.class);
        return user != null && user.isUserUnlocked();
    }

    static boolean launch(Context c, ComponentName target) {
        if (target == null || !SystemRoutes.available(c, target)) return false;
        Intent intent = SystemRoutes.homeIntent().setComponent(target)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED);
        try {
            c.startActivity(intent);
            BootTrace.record(c, "home_request", "ok " + target.flattenToShortString());
            return true;
        } catch (RuntimeException e) {
            BootTrace.record(c, "home_request", "failed " + target.flattenToShortString());
            Log.w("E900Boot", "Unavailable HOME", e);
            return false;
        }
    }

    static boolean openHome(Context c) {
        if (!unlocked(c)) return false;
        ComponentName home = SystemRoutes.resolvedHome(c);
        SystemRoutes.publishHome(c, home);
        if (launch(c, home)) return true;
        if (home == null && !SystemRoutes.vendorHome(c) && SystemRoutes.homes(c).size() > 1) {
            try {
                c.startActivity(SystemRoutes.homeIntent().addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
                return true;
            } catch (RuntimeException ignored) { }
        }
        return launch(c, GENTV) || launch(c, MBOX) || launch(c, new ComponentName(c, HomeActivity.class));
    }
}
