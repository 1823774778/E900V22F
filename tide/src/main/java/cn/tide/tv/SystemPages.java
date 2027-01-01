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

    void display() {
        host.menu("画面与声音", "显示输出", () -> {
            List<Entry> list = new ArrayList<>();
            Display screen = host.getWindowManager().getDefaultDisplay();
            list.add(info("当前输出", Device.display(host) + " · " + screen.getMode().getRefreshRate() + " Hz"));
            int brightness = Settings.System.getInt(host.getContentResolver(), Settings.System.SCREEN_BRIGHTNESS, 128);
            list.add(new Entry(R.drawable.ic_tune, "屏幕亮度", Math.round(brightness * 100f / 255) + "%", () ->
                    host.menu("显示输出", "屏幕亮度", () -> {
                        List<Entry> values = new ArrayList<>();
                        for (int n : new int[]{10, 25, 50, 75, 100}) {
                            values.add(new Entry(R.drawable.ic_media, n + "%", "仅适用于支持亮度控制的屏幕", () -> {
                                if (Device.write(host, Settings.System.SCREEN_BRIGHTNESS, Math.round(n * 2.55f), false))
                                    host.onBackPressed();
                            }));
                        }
                        return values;
                    })));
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
            list.add(toggle("接入底座时启动", "screensaver_activate_on_dock", 0));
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

    void details(String pkg, String name) {
        host.menu("应用管理", name, () -> {
            List<Entry> list = new ArrayList<>();
            try {
                PackageInfo app = pm.getPackageInfo(pkg, PackageManager.GET_PERMISSIONS);
                list.add(info("应用包名", pkg));
                list.add(info("版本", String.valueOf(app.versionName)));
                list.add(info("安装包大小", Formatter.formatFileSize(host, new File(app.applicationInfo.sourceDir).length())));
                if (Device.HOME.equals(pkg)) list.add(new Entry(R.drawable.ic_tune, "HaloTV 权限", "管理", this::halo));
                if (app.requestedPermissions != null) for (int i = 0; i < app.requestedPermissions.length; i++) {
                    String permission = app.requestedPermissions[i];
                    boolean allowed = (app.requestedPermissionsFlags[i] & PackageInfo.REQUESTED_PERMISSION_GRANTED) != 0;
                    String label;
                    try { label = pm.getPermissionInfo(permission, 0).loadLabel(pm).toString(); }
                    catch (PackageManager.NameNotFoundException missing) { label = permission; }
                    list.add(info(label, allowed ? "已授予" : "未授予"));
                }
            } catch (PackageManager.NameNotFoundException removed) { list.add(info("应用已移除", pkg)); }
            return list;
        });
    }

    void halo() { new HaloAccess(host).show(); }
}
