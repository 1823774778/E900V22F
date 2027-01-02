package cn.tide.tv;

import android.app.AlarmManager;
import android.content.ComponentName;
import android.content.Intent;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.content.res.Configuration;
import android.media.AudioDeviceInfo;
import android.media.AudioManager;
import android.os.Environment;
import android.provider.Settings;
import android.text.format.Formatter;
import android.view.Display;
import android.view.inputmethod.InputMethodInfo;
import android.view.inputmethod.InputMethodManager;

import java.io.File;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.TimeZone;

import cn.tide.tv.HarborActivity.Entry;
import cn.tide.tv.AccessPolicy.Special;

final class SystemPages {
    private final HarborActivity host;
    private final PackageManager pm;

    SystemPages(HarborActivity host) {
        this.host = host;
        pm = host.getPackageManager();
    }

    private Entry info(String name, String value) {
        return new Entry(R.drawable.ic_dot, name, value, () -> host.tip(value));
    }

    private boolean put(String key, String value) {
        try {
            if (Settings.Secure.putString(host.getContentResolver(), key, value)
                    && value.equals(Settings.Secure.getString(host.getContentResolver(), key))) return true;
        } catch (SecurityException denied) {
            // The standalone package cannot write secure settings.
        }
        host.tip("当前固件未授予写入权限");
        return false;
    }

    private Entry toggle(String title, String key, int fallback) {
        boolean on = Settings.Secure.getInt(host.getContentResolver(), key, fallback) == 1;
        return new Entry(R.drawable.ic_tune, title, on ? "已开启" : "已关闭", on, () -> {
            if (put(key, on ? "0" : "1")) host.redraw();
        });
    }

    boolean accessible() {
        return host.getSystemService(android.view.accessibility.AccessibilityManager.class) != null
                && host.checkSelfPermission("android.permission.WRITE_SECURE_SETTINGS") == PackageManager.PERMISSION_GRANTED;
    }

    List<Entry> accessibility() {
        List<Entry> rows = new ArrayList<>();
        if (!accessible()) return rows;
        rows.add(toggle("高对比度文字", "high_text_contrast_enabled", 0));
        if (host.getSystemService(android.view.accessibility.CaptioningManager.class) != null) {
            rows.add(toggle("系统字幕", "accessibility_captioning_enabled", 0));
            String key = "accessibility_captioning_font_scale";
            float scale = Settings.Secure.getFloat(host.getContentResolver(), key, 1f);
            rows.add(new Entry(R.drawable.ic_edit, "字幕大小", Math.round(scale * 100) + "%", () ->
                    host.menu("辅助功能", "字幕大小", () -> {
                        List<Entry> sizes = new ArrayList<>();
                        for (float value : new float[]{.75f, 1f, 1.25f, 1.5f, 2f}) {
                            sizes.add(new Entry(R.drawable.ic_edit, Math.round(value * 100) + "%",
                                    scale == value ? "当前" : "", () -> {
                                if (put(key, String.valueOf(value))) host.onBackPressed();
                            }));
                        }
                        return sizes;
                    })));
        }
        if (host.getSystemService(AudioManager.class) != null) {
            String key = "master_mono";
            boolean mono = Settings.System.getInt(host.getContentResolver(), key, 0) == 1;
            rows.add(new Entry(R.drawable.ic_audio, "单声道音频", mono ? "已开启" : "已关闭", mono, () -> {
                if (Device.write(host, key, mono ? 0 : 1, false)) host.redraw();
            }));
        }
        int timeout = Settings.Secure.getInt(host.getContentResolver(), "long_press_timeout", 500);
        rows.add(new Entry(R.drawable.ic_time, "长按延迟", timeout + " 毫秒", () ->
                host.menu("辅助功能", "长按延迟", () -> {
                    List<Entry> choices = new ArrayList<>();
                    for (int ms : new int[]{400, 500, 1000, 1500}) {
                        choices.add(new Entry(R.drawable.ic_time, ms + " 毫秒", timeout == ms ? "当前" : "", () -> {
                            if (put("long_press_timeout", String.valueOf(ms))) host.onBackPressed();
                        }));
                    }
                    return choices;
                })));
        return rows;
    }

    boolean dreamSupport() {
        for (ResolveInfo item : pm.queryIntentServices(new Intent("android.service.dreams.DreamService"), 0))
            if ("android.permission.BIND_DREAM_SERVICE".equals(item.serviceInfo.permission)) return true;
        return false;
    }

    void display() {
        host.menu("画面与声音", "显示输出", () -> {
            List<Entry> list = new ArrayList<>();
            Display screen = host.getWindowManager().getDefaultDisplay();
            list.add(info("当前输出", Device.display(host) + " · " + screen.getMode().getRefreshRate() + " Hz"));
            for (Display.Mode mode : screen.getSupportedModes()) {
                String label = mode.getPhysicalWidth() + " × " + mode.getPhysicalHeight() + " · " + mode.getRefreshRate() + " Hz";
                list.add(new Entry(R.drawable.ic_media, label, "潮汐窗口显示模式", () -> {
                    android.view.WindowManager.LayoutParams attrs = host.getWindow().getAttributes();
                    attrs.preferredDisplayModeId = mode.getModeId();
                    host.getWindow().setAttributes(attrs);
                    host.refreshSoon();
                }));
            }
            return list;
        });
    }

    void audio() {
        host.menu("画面与声音", "音频输出", () -> {
            List<Entry> list = new ArrayList<>();
            AudioManager audio = host.getSystemService(AudioManager.class);
            for (AudioDeviceInfo output : audio.getDevices(AudioManager.GET_DEVICES_OUTPUTS)) {
                list.add(info("输出设备", output.getProductName().toString()));
            }
            int current = Settings.Global.getInt(host.getContentResolver(), "encoded_surround_output", 0);
            String[] modes = {"自动协商", "关闭环绕声", "始终使用环绕声"};
            for (int i = 0; i < modes.length; i++) {
                int mode = i;
                list.add(new Entry(R.drawable.ic_audio, modes[i], current == mode ? "当前" : "", () -> {
                    if (Device.write(host, "encoded_surround_output", mode, true)) host.redraw();
                }));
            }
            return list;
        });
    }

    void dreams() {
        host.menu("画面与声音", "屏幕保护", () -> {
            List<Entry> list = new ArrayList<>();
            list.add(toggle("屏幕保护", "screensaver_enabled", 0));
            list.add(toggle("休眠前启动", "screensaver_activate_on_sleep", 0));
            String selected = Settings.Secure.getString(host.getContentResolver(), "screensaver_components");
            for (ResolveInfo item : pm.queryIntentServices(new Intent("android.service.dreams.DreamService"), 0)) {
                if (!"android.permission.BIND_DREAM_SERVICE".equals(item.serviceInfo.permission)) continue;
                ComponentName component = new ComponentName(item.serviceInfo.packageName, item.serviceInfo.name);
                String key = component.flattenToString();
                list.add(new Entry(R.drawable.ic_media, item.loadLabel(pm).toString(), key.equals(selected) ? "当前" : "", () -> {
                    if (put("screensaver_components", key)) host.redraw();
                }));
            }
            return list;
        });
    }

    void keyboard() {
        host.menu("遥控与按键", "输入法", () -> {
            List<Entry> list = new ArrayList<>();
            InputMethodManager manager = host.getSystemService(InputMethodManager.class);
            String selected = Settings.Secure.getString(host.getContentResolver(), Settings.Secure.DEFAULT_INPUT_METHOD);
            for (InputMethodInfo input : manager.getInputMethodList()) {
                String id = input.getId();
                String label = input.loadLabel(pm).toString();
                list.add(new Entry(R.drawable.ic_keyboard, label, id.equals(selected) ? "当前" : input.getPackageName(),
                        () -> host.confirm("使用 " + label, "此输入法可处理键入的文字，请确认你信任它。", "使用", () -> {
                            String enabled = Settings.Secure.getString(host.getContentResolver(), Settings.Secure.ENABLED_INPUT_METHODS);
                            boolean known = false;
                            if (enabled != null) for (String part : enabled.split(":"))
                                if (part.split(";")[0].equals(id)) known = true;
                            if (!known && !put(Settings.Secure.ENABLED_INPUT_METHODS,
                                    enabled == null || enabled.isEmpty() ? id : enabled + ":" + id)) return;
                            if (put(Settings.Secure.DEFAULT_INPUT_METHOD, id)) host.redraw();
                        })));
            }
            return list;
        });
    }

    void home() {
        host.menu("应用管理", "默认桌面", () -> {
            List<Entry> list = new ArrayList<>();
            Intent home = new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME);
            String current = Shortcuts.home(host).getComponent().getPackageName();
            for (ResolveInfo item : pm.queryIntentActivities(home, 0)) {
                if (!item.activityInfo.exported || item.priority < 0) continue;
                String pkg = item.activityInfo.packageName;
                ComponentName target = new ComponentName(pkg, item.activityInfo.name);
                list.add(new Entry(R.drawable.ic_apps, item.loadLabel(pm).toString(),
                        current.equals(pkg) ? "当前主页键目标" : pkg, () -> {
                    host.getSharedPreferences(Device.PREFS, 0).edit().putString("home", target.flattenToString()).apply();
                    host.redraw();
                }));
            }
            return list;
        });
    }

    void storage() {
        host.menu("设备与系统", "本机存储", () -> {
            List<Entry> list = new ArrayList<>();
            File data = Environment.getDataDirectory();
            list.add(info("总容量", Formatter.formatFileSize(host, data.getTotalSpace())));
            list.add(info("可用空间", Device.free(host)));
            list.add(info("已使用", Formatter.formatFileSize(host, data.getTotalSpace() - data.getFreeSpace())));
            android.app.ActivityManager manager = host.getSystemService(android.app.ActivityManager.class);
            if (manager != null) {
                android.app.ActivityManager.MemoryInfo memory = new android.app.ActivityManager.MemoryInfo();
                manager.getMemoryInfo(memory);
                list.add(info("运行内存", Formatter.formatFileSize(host, memory.totalMem)));
                list.add(info("可用运行内存", Formatter.formatFileSize(host, memory.availMem)));
            }
            for (File folder : host.getExternalFilesDirs(null)) {
                if (folder != null && Environment.isExternalStorageRemovable(folder))
                    list.add(info("移动存储可用空间", Formatter.formatFileSize(host, folder.getUsableSpace())));
            }
            return list;
        });
    }

    void zones() {
        host.menu("日期与时间", "时区", () -> {
            List<Entry> list = new ArrayList<>();
            boolean auto = Settings.Global.getInt(host.getContentResolver(), Settings.Global.AUTO_TIME_ZONE, 1) == 1;
            list.add(new Entry(R.drawable.ic_time, "自动设置时区", auto ? "已开启" : "已关闭", auto, () -> {
                if (Device.write(host, Settings.Global.AUTO_TIME_ZONE, auto ? 0 : 1, true)) host.redraw();
            }));
            if (auto) return list;
            String[] ids = TimeZone.getAvailableIDs();
            Arrays.sort(ids);
            for (String id : ids) {
                if (!id.contains("/")) continue;
                TimeZone zone = TimeZone.getTimeZone(id);
                Entry row = new Entry(R.drawable.ic_time, id, zone.getDisplayName(), () -> {
                    try {
                        host.getSystemService(AlarmManager.class).setTimeZone(id);
                        host.onBackPressed();
                    } catch (RuntimeException denied) { host.tip("无法切换时区"); }
                });
                if ("Asia/Shanghai".equals(id)) list.add(1, row);
                else list.add(row);
            }
            return list;
        });
    }

    void time() {
        SimpleDateFormat format = new SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.ROOT);
        format.setLenient(false);
        host.textEntry("日期与时间", format.format(new java.util.Date()), value -> {
            try {
                java.util.Date date = format.parse(value);
                if (date == null || !format.format(date).equals(value)) throw new IllegalArgumentException();
                host.getSystemService(AlarmManager.class).setTime(date.getTime());
                host.redraw();
            } catch (Exception error) { host.tip("请输入有效时间，例如 2027-01-01 12:00"); }
        });
    }

    void languages() {
        host.menu("设备与系统", "系统语言", () -> {
            List<Entry> list = new ArrayList<>();
            for (Locale language : new Locale[]{Locale.SIMPLIFIED_CHINESE, Locale.TRADITIONAL_CHINESE,
                    Locale.US, Locale.JAPAN, Locale.KOREA}) {
                String name = language.getDisplayName(language);
                list.add(new Entry(R.drawable.ic_globe, name, language.toLanguageTag(), () ->
                        host.confirm("系统语言", "切换到 " + name + "？", "切换", () -> {
                            try {
                                Object service = android.app.ActivityManager.class.getMethod("getService").invoke(null);
                                Configuration config = new Configuration(host.getResources().getConfiguration());
                                config.setLocale(language);
                                Configuration.class.getField("userSetLocale").setBoolean(config, true);
                                Class.forName("android.app.IActivityManager").getMethod("updatePersistentConfiguration",
                                        Configuration.class).invoke(service, config);
                                host.refreshSoon();
                            } catch (ReflectiveOperationException | RuntimeException blocked) {
                                host.tip("此系统未开放语言切换接口");
                            }
                        })));
            }
            return list;
        });
    }

    private boolean manageable(PackageInfo app) {
        return !Device.stock(app.packageName) && !host.getPackageName().equals(app.packageName)
                && AccessPolicy.target(app.applicationInfo.uid, app.sharedUserId);
    }

    void privacy() {
        host.menu("应用管理", "隐私与权限", () -> {
            List<Entry> rows = new ArrayList<>();
            for (Special access : Special.values()) {
                if (access == Special.LISTENER && !Alerts.available(host)) continue;
                if (access == Special.PICTURE_IN_PICTURE && !pm.hasSystemFeature(PackageManager.FEATURE_PICTURE_IN_PICTURE)) continue;
                rows.add(new Entry(R.drawable.ic_tune, access.title, "按应用管理", () -> special(access)));
            }
            List<PackageInfo> packages = pm.getInstalledPackages(PackageManager.GET_PERMISSIONS);
            java.util.Map<String, java.util.Set<String>> groups = new java.util.TreeMap<>();
            java.util.Set<String> seen = new java.util.HashSet<>();
            for (PackageInfo app : packages) {
                if (!manageable(app) || app.requestedPermissions == null) continue;
                for (String permission : app.requestedPermissions) try {
                    if (!seen.add(permission)) continue;
                    android.content.pm.PermissionInfo info = pm.getPermissionInfo(permission, 0);
                    if (!AccessPolicy.permission(info.protectionLevel)) continue;
                    String title = info.loadLabel(pm).toString();
                    if (info.group != null) try { title = pm.getPermissionGroupInfo(info.group, 0).loadLabel(pm).toString(); }
                    catch (PackageManager.NameNotFoundException ignored) { }
                    groups.computeIfAbsent(title, ignored -> new java.util.LinkedHashSet<>()).add(permission);
                } catch (PackageManager.NameNotFoundException ignored) { }
            }
            for (java.util.Map.Entry<String, java.util.Set<String>> group : groups.entrySet())
                permissionGroup(rows, packages, group.getKey(), group.getValue().toArray(new String[0]));
            return rows;
        });
    }

    void special(Special access) {
        host.menu("隐私与权限", access.title, () -> {
            List<Entry> apps = new ArrayList<>();
            int flags = PackageManager.GET_PERMISSIONS;
            if (access == Special.LISTENER || access == Special.ACCESSIBILITY) flags |= PackageManager.GET_SERVICES;
            if (access == Special.PICTURE_IN_PICTURE) flags |= PackageManager.GET_ACTIVITIES;
            for (PackageInfo item : pm.getInstalledPackages(flags)) {
                if (!manageable(item) || !access.applies(item, pm)) continue;
                if (access == Special.LISTENER && !Alerts.available(host)) continue;
                String name = item.applicationInfo.loadLabel(pm).toString();
                Boolean state = access.appOp == null ? null : WriteAccess.allowed(host, item.applicationInfo,
                        access.appOp, access.permission, access);
                apps.add(new Entry(R.drawable.ic_apps, name, state == null ? item.packageName : state ? "已允许" : "未允许",
                        () -> details(item.packageName, name, access)));
            }
            apps.sort((a, b) -> a.title.compareToIgnoreCase(b.title));
            if (access == Special.LISTENER && Alerts.available(host))
                apps.add(0, new Entry(R.drawable.ic_tune, "潮汐通知使用权", "在通知管理中设置",
                        () -> host.menu("通知管理", "潮汐通知管理", () -> Alerts.rows(host))));
            if (access == Special.ACCESSIBILITY)
                apps.add(0, new Entry(R.drawable.ic_pad, "潮汐全局按键服务", KeyRelay.connected ? "已连接" : "未连接",
                        () -> new Bindings(host, new Shortcuts(host)).show()));
            if (apps.isEmpty()) apps.add(info("没有适用的应用", "应用须声明对应权限或服务"));
            return apps;
        });
    }

    void systemAccess() {
        host.menu("应用管理", "系统设置权限", () -> {
            List<Entry> rows = new ArrayList<>();
            ResolveInfo target = pm.resolveActivity(new Intent(Settings.ACTION_SETTINGS), PackageManager.MATCH_DEFAULT_ONLY);
            boolean primary = target != null && host.getPackageName().equals(target.activityInfo.packageName);
            rows.add(info("默认系统设置", primary ? "潮汐设置" : "尚未接管"));
            rows.add(info("安装位置", host.getApplicationInfo().sourceDir.startsWith("/system/priv-app/Tide/")
                    ? "系统特权应用" : host.getApplicationInfo().sourceDir));
            for (String[] item : new String[][]{{"写入安全设置", "WRITE_SECURE_SETTINGS"},
                    {"读取应用操作", "GET_APP_OPS_STATS"}, {"系统时间", "SET_TIME"}, {"系统时区", "SET_TIME_ZONE"}})
                rows.add(info(item[0], host.checkSelfPermission("android.permission." + item[1]) == 0 ? "已授权" : "未授权"));
            rows.add(info("修改系统设置", Settings.System.canWrite(host) ? "已允许" : "未允许"));
            rows.add(info("悬浮窗", Settings.canDrawOverlays(host) ? "已允许" : "未允许"));
            Boolean usage = WriteAccess.allowed(host, host.getApplicationInfo(), Special.GET_USAGE_STATS.appOp,
                    Special.GET_USAGE_STATS.permission, Special.GET_USAGE_STATS);
            rows.add(info("使用情况访问", usage == null ? "无法读取" : usage ? "已允许" : "未允许"));
            rows.add(info("全局按键服务", KeyRelay.connected ? "已连接" : "未连接"));
            return rows;
        });
    }

    private void permissionGroup(List<Entry> rows, List<PackageInfo> packages, String title, String... permissions) {
        List<Entry> apps = permissionApps(packages, permissions);
        int count = 0;
        for (Entry app : apps) if ("已授权".equals(app.note)) count++;
        if (!apps.isEmpty()) rows.add(new Entry(R.drawable.ic_tune, title,
                count + " / " + apps.size() + " 个应用已授权", () -> host.menu("隐私与权限", title,
                () -> permissionApps(pm.getInstalledPackages(PackageManager.GET_PERMISSIONS), permissions))));
    }

    private List<Entry> permissionApps(List<PackageInfo> packages, String[] permissions) {
        List<Entry> apps = new ArrayList<>();
        for (PackageInfo info : packages) {
            if (info.requestedPermissions == null || !manageable(info)) continue;
            boolean requested = false, allowed = false;
            for (String permission : permissions) {
                if (!Arrays.asList(info.requestedPermissions).contains(permission)) continue;
                requested = true;
                String legacy = info.applicationInfo.targetSdkVersion < 23 ? android.app.AppOpsManager.permissionToOp(permission) : null;
                allowed |= legacy == null ? pm.checkPermission(permission, info.packageName) == PackageManager.PERMISSION_GRANTED
                        : Boolean.TRUE.equals(WriteAccess.allowed(host, info.applicationInfo, legacy, permission, null));
            }
            if (!requested) continue;
            String label = info.applicationInfo.loadLabel(pm).toString();
            apps.add(new Entry(R.drawable.ic_apps, label, allowed ? "已授权" : "未授权",
                    () -> details(info.packageName, label)));
        }
        apps.sort((a, b) -> a.title.compareToIgnoreCase(b.title));
        return apps;
    }

    void details(String pkg, String name) { details(pkg, name, null); }

    void details(String pkg, String name, Special first) {
        host.access.invalidate();
        host.menu("应用管理", name, () -> {
            List<Entry> list = new ArrayList<>();
            try {
                PackageInfo app = pm.getPackageInfo(pkg, PackageManager.GET_PERMISSIONS | PackageManager.GET_SERVICES
                        | (pm.hasSystemFeature(PackageManager.FEATURE_PICTURE_IN_PICTURE) ? PackageManager.GET_ACTIVITIES : 0));
                list.add(info("应用包名", pkg));
                list.add(info("版本", String.valueOf(app.versionName)));
                list.add(info("安装包大小", Formatter.formatFileSize(host, new File(app.applicationInfo.sourceDir).length())));
                java.util.Set<String> managed = WriteAccess.add(host, list, app, first);
                if (pkg.equals(host.getPackageName())) list.add(new Entry(R.drawable.ic_system, "系统设置权限", "查看当前授权", this::systemAccess));
                if (Device.HOME.equals(pkg)) list.add(new Entry(R.drawable.ic_tune, "HaloTV 权限", "管理", this::halo));
                if (Alerts.available(host) && (app.applicationInfo.flags & android.content.pm.ApplicationInfo.FLAG_SYSTEM) == 0)
                    list.add(Alerts.filter(host, pkg, name));
                if (app.requestedPermissions != null) for (int i = 0; i < app.requestedPermissions.length; i++) {
                    String permission = app.requestedPermissions[i];
                    if (managed.contains(permission)) continue;
                    boolean allowed = (app.requestedPermissionsFlags[i] & PackageInfo.REQUESTED_PERMISSION_GRANTED) != 0;
                    String label;
                    try { label = pm.getPermissionInfo(permission, 0).loadLabel(pm).toString(); }
                    catch (PackageManager.NameNotFoundException missing) { label = permission; }
                    list.add(info(label, (allowed ? "已授予" : "未授予") + " · 只读"));
                }
            } catch (PackageManager.NameNotFoundException removed) { list.add(info("应用已移除", pkg)); }
            return list;
        });
    }

    void halo() { new HaloAccess(host).show(); }
}
