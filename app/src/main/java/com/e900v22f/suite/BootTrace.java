package com.e900v22f.suite;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.SystemClock;
import android.provider.Settings;
import android.util.Log;

/**
 * Small device-protected boot trace that can be read from the TV without ADB.
 * It intentionally records milestones only; it never stores audio, network data,
 * serial numbers, or user content.
 */
final class BootTrace {
    private static final String TAG = "E900Boot";
    private static final String PREFS = "e900-boot-trace";
    private static final String EVENTS = "events";
    private static final int MAX_EVENTS = 24;

    private BootTrace() {}

    static synchronized void record(Context context, String phase, String detail) {
        try {
            Context device = context.createDeviceProtectedStorageContext();
            SharedPreferences prefs = device.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
            int boot = Settings.Global.getInt(context.getContentResolver(), Settings.Global.BOOT_COUNT, -1);
            String line = "#" + (boot < 0 ? "?" : boot) + "  " + SystemClock.elapsedRealtime() + " ms  " + phase +
                    (detail == null || detail.isEmpty() ? "" : "  " + detail);
            String old = prefs.getString(EVENTS, "");
            String[] previous = old.isEmpty() ? new String[0] : old.split("\\n");
            StringBuilder next = new StringBuilder();
            int start = Math.max(0, previous.length - MAX_EVENTS + 1);
            for (int i = start; i < previous.length; i++) {
                if (next.length() > 0) next.append('\n');
                next.append(previous[i]);
            }
            if (next.length() > 0) next.append('\n');
            next.append(line);
            prefs.edit().putString(EVENTS, next.toString()).apply();
            Log.i(TAG, line);
        } catch (RuntimeException error) {
            Log.w(TAG, "boot trace unavailable", error);
        }
    }

    static String read(Context context) {
        try {
            Context device = context.createDeviceProtectedStorageContext();
            String events = device.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                    .getString(EVENTS, "");
            return events.isEmpty() ? "暂无本机启动记录" : events;
        } catch (RuntimeException error) {
            return "启动记录暂不可读：" + error.getClass().getSimpleName();
        }
    }
}
