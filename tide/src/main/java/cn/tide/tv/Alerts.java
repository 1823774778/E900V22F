package cn.tide.tv;

import android.app.NotificationManager;
import android.content.ComponentName;
import android.content.Context;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.provider.Settings;
import android.service.notification.NotificationListenerService;
import android.service.notification.StatusBarNotification;

import java.util.ArrayList;
import java.util.List;
import cn.tide.tv.HarborActivity.Entry;

/** Never persist notification bodies, intents or sender details. Only the chosen package names. */
public final class Alerts extends NotificationListenerService {
    private static final String PREFIX = "dismiss:";
    private static volatile Alerts current;

    @Override public void onListenerConnected() { current = this; }

    @Override public void onListenerDisconnected() {
        if (current == this) current = null;
    }

    @Override public void onDestroy() {
        if (current == this) current = null;
        super.onDestroy();
    }

    @Override public void onNotificationPosted(StatusBarNotification item) {
        if (item == null || !item.isClearable() || !android.os.Process.myUserHandle().equals(item.getUser())) return;
        String pkg = item.getPackageName();
        if (!getSharedPreferences(Device.PREFS, 0).getBoolean(PREFIX + pkg, false)) return;
        try {
            ApplicationInfo app = getPackageManager().getApplicationInfo(pkg, 0);
            if ((app.flags & ApplicationInfo.FLAG_SYSTEM) == 0) cancelNotification(item.getKey());
        } catch (PackageManager.NameNotFoundException | RuntimeException gone) {
            // App removed or listener access revoked.
        }
    }

    static boolean available(Context c) {
        android.app.ActivityManager am = c.getSystemService(android.app.ActivityManager.class);
        return c.getSystemService(NotificationManager.class) != null && android.os.Process.myUid() < 100000
                && am != null && (android.os.Build.VERSION.SDK_INT > 29 || !am.isLowRamDevice());
    }

    private static boolean granted(Context c) {
        try {
            return c.getSystemService(NotificationManager.class)
                    .isNotificationListenerAccessGranted(new ComponentName(c, Alerts.class));
        } catch (SecurityException unavailable) { return false; }
    }

    static List<Entry> rows(HarborActivity host) {
        List<Entry> rows = new ArrayList<>();
        if (!available(host)) return rows;
        NotificationManager manager = host.getSystemService(NotificationManager.class);
        boolean active = granted(host);
        String status = active ? current == null ? "等待服务连接" : "已连接" : "未授权";
        if (host.checkSelfPermission("android.permission.WRITE_SECURE_SETTINGS") == PackageManager.PERMISSION_GRANTED) {
            rows.add(new Entry(R.drawable.ic_tune, "潮汐通知使用权", status, () ->
                    host.confirm("通知使用权", "允许潮汐读取和清除通知，仅在本机处理，不保存通知正文。",
                            active ? "关闭" : "允许", () -> WriteAccess.request(host, host.getPackageName(),
                                    android.os.Process.myUid(), "LISTENER/cn.tide.tv.Alerts", !active))));
        }
        if (active && current != null)
            rows.add(new Entry(R.drawable.ic_signal, "当前通知", "查看来源与清除单条通知", () -> inbox(host)));
        rows.add(new Entry(R.drawable.ic_apps, "应用通知", "自动清除普通应用的可移除通知", () ->
                host.menu("通知管理", "应用通知", () -> {
                    List<Entry> apps = new ArrayList<>();
                    PackageManager pm = host.getPackageManager();
                    for (ApplicationInfo app : pm.getInstalledApplications(0)) {
                        if ((app.flags & ApplicationInfo.FLAG_SYSTEM) == 0 && app.enabled)
                            apps.add(filter(host, app.packageName, app.loadLabel(pm).toString()));
                    }
                    apps.sort((a, b) -> a.title.compareToIgnoreCase(b.title));
                    return apps;
                })));
        if (manager.isNotificationPolicyAccessGranted()) {
            int mode = manager.getCurrentInterruptionFilter();
            if (mode != NotificationManager.INTERRUPTION_FILTER_UNKNOWN) {
                boolean quiet = mode != NotificationManager.INTERRUPTION_FILTER_ALL;
                rows.add(new Entry(R.drawable.ic_audio, "勿扰模式", quiet ? "已开启" : "已关闭", quiet, () -> {
                    try {
                        manager.setInterruptionFilter(quiet ? NotificationManager.INTERRUPTION_FILTER_ALL
                                : NotificationManager.INTERRUPTION_FILTER_PRIORITY);
                        host.redraw();
                    } catch (SecurityException denied) { host.tip("系统未开放勿扰控制"); }
                }));
            }
        }
        for (android.app.NotificationChannel channel : manager.getNotificationChannels()) {
            String state = !manager.areNotificationsEnabled() || channel.getImportance() == NotificationManager.IMPORTANCE_NONE
                    ? "已关闭" : "已开启";
            rows.add(new Entry(R.drawable.ic_upgrade, "潮汐 · " + channel.getName(), state + " · 只读",
                    () -> host.tip("系统管理的通知渠道")));
        }
        return rows;
    }

    // The 8188 build does not grant SystemUI's status-bar permission to Tide.
    static Entry filter(HarborActivity host, String pkg, String label) {
        android.content.SharedPreferences prefs = host.getSharedPreferences(Device.PREFS, 0);
        boolean suppress = prefs.getBoolean(PREFIX + pkg, false);
        boolean ready = granted(host) && current != null;
        return new Entry(R.drawable.ic_signal, label, ready ? suppress ? "自动清除" : "保留通知" : "过滤未启用",
                () -> {
                    if (!ready) { host.tip("请先开启潮汐通知使用权并等待服务连接"); return; }
                    host.confirm(label, "仅自动清除该应用后续可移除的通知。提示音和横幅可能先出现，常驻通知会保留。",
                            suppress ? "保留通知" : "自动清除", () -> {
                                prefs.edit().putBoolean(PREFIX + pkg, !suppress).apply();
                                host.redraw();
                            });
                });
    }

    private static void inbox(HarborActivity host) {
        host.menu("通知管理", "当前通知", () -> {
            List<Entry> list = new ArrayList<>();
            list.add(new Entry(R.drawable.ic_signal, "刷新通知", "仅显示来源", host::redraw));
            Alerts listener = current;
            if (listener == null || !granted(host)) return list;
            try {
                StatusBarNotification[] active = listener.getActiveNotifications();
                if (active == null) return list;
                for (StatusBarNotification item : active) {
                    if (!android.os.Process.myUserHandle().equals(item.getUser())) continue;
                    String key = item.getKey();
                    boolean removable = item.isClearable();
                    String name = Device.appName(host, item.getPackageName());
                    list.add(new Entry(R.drawable.ic_apps, name, removable ? "清除此条" : "常驻通知", () -> {
                        if (!removable || listener != current) return;
                        try {
                            listener.cancelNotification(key);
                            host.refreshSoon();
                        } catch (RuntimeException denied) { host.tip("通知已变化，请刷新"); }
                    }));
                }
            } catch (RuntimeException disconnected) { host.tip("通知服务尚未连接"); }
            return list;
        });
    }
}
