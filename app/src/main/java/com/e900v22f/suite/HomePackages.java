package com.e900v22f.suite;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

/** Restore the original HOME route if HaloTV becomes unavailable or a second HOME appears. */
public final class HomePackages extends BroadcastReceiver {
    @Override public void onReceive(Context c, Intent intent) {
        if (intent.getData() == null || !BootReceiver.unlocked(c) || !LegacyHome.canManage(c)) return;
        String pkg = intent.getData().getSchemeSpecificPart();
        if (SystemRoutes.START_HOME.equals(pkg) || c.getPackageName().equals(pkg)) return;
        if (Intent.ACTION_PACKAGE_REMOVED.equals(intent.getAction())
                && intent.getBooleanExtra(Intent.EXTRA_REPLACING, false)) return;
        SystemRoutes.publish(c);
    }
}
