package com.e900v22f.suite;

import android.content.BroadcastReceiver;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.os.UserManager;
import android.provider.Settings;
import android.util.Log;

/** This Android 9 build does not reliably issue an implicit HOME at cold boot. */
public class BootReceiver extends BroadcastReceiver {
    private static final String TAG = "E900Boot";
    static final ComponentName GENTV = new ComponentName("com.gentv.tv", "com.gentv.tv.MainActivity");
    static final ComponentName MBOX = new ComponentName("com.droidlogic.mboxlauncher", "com.droidlogic.mboxlauncher.Launcher");
    public static final String VOICE_COMPONENT = "com.e900v22f.suite/com.e900v22f.suite.VoiceKeyService";

    @Override public void onReceive(Context c, Intent i) {
        String phase = i.getAction();
        if (!Intent.ACTION_LOCKED_BOOT_COMPLETED.equals(phase) && !Intent.ACTION_BOOT_COMPLETED.equals(phase)) return;
        BootTrace.record(c, phase, "unlocked=" + unlocked(c) + " resolved=" + resolvedHome(c));
        // Retry on both broadcasts: direct-boot may be too early for secure
        // settings, while a fresh install must not depend on opening Settings.
        boolean voice = enableVoiceService(c);
        BootTrace.record(c, "voice_service", voice ? "enabled" : "not enabled");
        // This non-FBE build can already be unlocked at the first broadcast. Don't
        // wait for a second broadcast or steal focus if the user already left HOME.
        if (!HomeActivity.drawn) openHome(c);
    }

    static boolean unlocked(Context c) {
        return c.getSystemService(UserManager.class).isUserUnlocked();
    }

    // Never let an unavailable package resolver block explicit startup or log unrelated app names.
    private static String resolvedHome(Context c) {
        try {
            ComponentName home = new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)
                    .resolveActivity(c.getPackageManager());
            if (home == null) return "none";
            if (home.equals(new ComponentName(c, HomeActivity.class))) return "local";
            if (GENTV.equals(home)) return "GenTV";
            if (MBOX.equals(home)) return "Mbox";
            return "android".equals(home.getPackageName()) ? "resolver" : "other";
        } catch (RuntimeException ignored) { return "unknown"; }
    }

    static boolean launch(Context c, ComponentName target) {
        Intent intent = new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)
                .setComponent(target).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED);
        try {
            c.startActivity(intent);
            String destination = target.flattenToShortString();
            BootTrace.record(c, "home_request", "ok " + destination);
            return true;
        } catch (RuntimeException e) {
            BootTrace.record(c, "home_request", "failed " + target.flattenToShortString());
            Log.w(TAG, "Unavailable HOME " + target.flattenToShortString(), e);
            return false;
        }
    }

    static boolean openHome(Context c) {
        return launch(c, new ComponentName(c, HomeActivity.class)) || launch(c, MBOX)
                || (unlocked(c) && launch(c, GENTV));
    }

    public static boolean enableVoiceService(Context c) {
        try {
            String enabled = Settings.Secure.getString(c.getContentResolver(), Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES);
            if (enabled == null) enabled = "";
            ComponentName service = ComponentName.unflattenFromString(VOICE_COMPONENT);
            boolean present = false;
            for (String name : enabled.split(":")) {
                if (service.equals(ComponentName.unflattenFromString(name))) present = true;
            }
            if (!present) {
                enabled = enabled.length() == 0 ? VOICE_COMPONENT : enabled + ":" + VOICE_COMPONENT;
                Settings.Secure.putString(c.getContentResolver(), Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES, enabled);
            }
            Settings.Secure.putInt(c.getContentResolver(), Settings.Secure.ACCESSIBILITY_ENABLED, 1);
            String result = Settings.Secure.getString(c.getContentResolver(), Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES);
            if (result != null && Settings.Secure.getInt(c.getContentResolver(), Settings.Secure.ACCESSIBILITY_ENABLED, 0) == 1) {
                for (String name : result.split(":")) {
                    if (service.equals(ComponentName.unflattenFromString(name))) return true;
                }
            }
            return false;
        } catch (RuntimeException t) { Log.w(TAG, "enable accessibility", t); return false; }
    }

}
