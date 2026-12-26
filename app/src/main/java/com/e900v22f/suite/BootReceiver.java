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
    private static final ComponentName GENTV = new ComponentName("com.gentv.tv", "com.gentv.tv.MainActivity");
    private static final ComponentName MBOX = new ComponentName("com.droidlogic.mboxlauncher", "com.droidlogic.mboxlauncher.Launcher");
    public static final String VOICE_COMPONENT = "com.e900v22f.suite/com.e900v22f.suite.VoiceKeyService";

    @Override public void onReceive(Context c, Intent i) {
        if (Intent.ACTION_LOCKED_BOOT_COMPLETED.equals(i.getAction())) {
            // On non-FBE builds the user can already be unlocked here.
            if (!unlocked(c)) launch(c, MBOX);
        } else if (Intent.ACTION_BOOT_COMPLETED.equals(i.getAction())) {
            openHome(c);
            enableVoiceService(c);
        }
    }

    private static boolean unlocked(Context c) {
        return c.getSystemService(UserManager.class).isUserUnlocked();
    }

    private static boolean launch(Context c, ComponentName target) {
        Intent intent = new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)
                .setComponent(target).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED);
        try {
            c.startActivity(intent);
            Log.i(TAG, "Requested HOME " + target.flattenToShortString());
            return true;
        } catch (RuntimeException e) {
            Log.w(TAG, "Unavailable HOME " + target.flattenToShortString(), e);
            return false;
        }
    }

    static boolean openHome(Context c) {
        return (unlocked(c) && launch(c, GENTV)) || launch(c, MBOX);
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

}
