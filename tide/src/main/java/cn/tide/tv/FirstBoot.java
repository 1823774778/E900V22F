package cn.tide.tv;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

public final class FirstBoot extends BroadcastReceiver {
    @Override public void onReceive(Context context, Intent intent) {
        new Shortcuts(context).provision();
        initialize(context);
    }

    static void initialize(Context context) {
        if (android.os.Process.myUid() >= 100000) return;
        android.content.SharedPreferences prefs = context.getSharedPreferences(Device.PREFS, 0);
        if (!prefs.getBoolean("usb-default-set", false)) {
            try {
                if (android.provider.Settings.Global.putInt(context.getContentResolver(),
                        android.provider.Settings.Global.ADB_ENABLED, 1)) {
                    prefs.edit().putBoolean("usb-default-set", true).apply();
                }
            } catch (SecurityException denied) {
                android.util.Log.w("Tide", "USB debugging setting unavailable");
            }
        }
        android.content.pm.PackageManager pm = context.getPackageManager();
        for (String category : new String[]{Intent.CATEGORY_LAUNCHER, Intent.CATEGORY_LEANBACK_LAUNCHER}) {
            Intent launcher = new Intent(Intent.ACTION_MAIN).addCategory(category);
            for (android.content.pm.ResolveInfo entry : pm.queryIntentActivities(launcher, 0)) {
                android.content.pm.ActivityInfo item = entry.activityInfo;
                if (!Device.stock(item.packageName)) continue;
                try {
                    pm.setComponentEnabledSetting(new android.content.ComponentName(item.packageName, item.name),
                            android.content.pm.PackageManager.COMPONENT_ENABLED_STATE_DISABLED,
                            android.content.pm.PackageManager.DONT_KILL_APP);
                } catch (RuntimeException failed) {
                    android.util.Log.w("Tide", "Cannot hide " + item.name);
                }
            }
        }
    }
}
