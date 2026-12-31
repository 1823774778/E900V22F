package com.e900v22f.suite;

import android.Manifest;
import android.app.ActivityManager;
import android.content.ComponentName;
import android.content.ContentResolver;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.content.pm.ServiceInfo;
import android.content.res.Resources;
import android.media.AudioDeviceInfo;
import android.media.AudioManager;
import android.os.Build;
import android.os.Environment;
import android.os.StatFs;
import android.os.SystemClock;
import android.os.UserManager;
import android.provider.Settings;
import android.text.TextUtils;
import android.text.format.DateFormat;
import android.text.format.Formatter;
import android.view.Display;
import android.view.KeyEvent;
import android.view.inputmethod.InputMethodInfo;
import android.view.inputmethod.InputMethodManager;
import android.widget.LinearLayout;
import android.widget.SeekBar;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.TimeZone;

import static com.e900v22f.suite.SettingsActivity.CYAN;

/** System operations with a real local implementation or a resolvable preinstalled handler. */
final class SettingsDevice {
    private final SettingsActivity host;
    private final PackageManager pm;
    private final ContentResolver resolver;
    private static final String HALO = BootReceiver.HALOTV.getPackageName();
    private static final int MUSIC = AudioManager.STREAM_MUSIC;

    SettingsDevice(SettingsActivity host) {
        this.host = host;
        pm = host.getPackageManager();
        resolver = host.getContentResolver();
    }

    void home() {
        ComponentName current = SystemRoutes.resolvedHome(host);
        List<ComponentName> homes = SystemRoutes.homes(host);
        if (!homes.isEmpty()) {
            String summary = current == null ? "尚未选择" : host.label(current.getPackageName());
            if (homes.size() > 1) summary += "  ·  " + homes.size() + " 个可用桌面";
            host.row("默认桌面", summary, this::homes);
        }
        boolean halo = SystemRoutes.available(host, BootReceiver.HALOTV);
        if (halo) {
            HaloSettings settings = new HaloSettings(host);
            if (settings.available()) host.iconRow("HaloTV 桌面设置", "布局、时钟、壁纸与动效", HALO, settings::open);
            host.row("打开 HaloTV", "版本 " + host.version(HALO), () -> open(BootReceiver.HALOTV));
            host.row("HaloTV 应用详情", "权限与存储空间", () -> host.appDetails(HALO));
            if (LegacyHome.canManage(host)) {
                boolean hidden = LegacyHome.hidden(host);
                host.toggle("隐藏原桌面图标", hidden ? "已隐藏 · 保留厂商组件" : "仅在 HaloTV 为唯一可用桌面时生效",
                        hidden, () -> {
                            LegacyHome.preferHidden(host, !hidden);
                            host.refresh();
                            host.tip(LegacyHome.hidden(host) == hidden ? "请检查默认桌面和其他 HOME 入口" : "返回桌面查看变化");
                        });
            }
        }
        if (current != null && !BootReceiver.HALOTV.equals(current))
            host.row("返回默认桌面", host.label(current.getPackageName()), () -> open(current));
        if (SystemRoutes.secure(host) && !dreams().isEmpty()) {
            host.row("屏幕保护程序", dreamSummary(), this::openDreams);
        } else host.routeRow("屏幕保护程序", "选择系统屏保和启动时间", new Intent(SystemRoutes.DREAM));
        if (!BootReceiver.HALOTV.equals(current))
            host.routeRow("系统壁纸", "仅适用于使用系统壁纸的桌面", new Intent(Intent.ACTION_SET_WALLPAPER));
        if (homes.isEmpty()) host.row("桌面应用", "当前没有启用的桌面，查看已安装应用", () -> host.select(SettingsUi.Page.APPS));
    }

    private void open(ComponentName item) {
        if (!BootReceiver.launch(host, item)) { host.tip("桌面已不可用"); host.refresh(); }
    }

    void homes() {
        host.push("默认桌面", () -> {
            ComponentName selected = SystemRoutes.resolvedHome(host);
            List<ComponentName> options = SystemRoutes.homes(host);
            boolean vendor = SystemRoutes.vendorHome(host);
            Intent chooser = SystemRoutes.homePicker(host);
            if (chooser != null) host.row("更改系统默认桌面", "在 Android 选择器中指定常用桌面", () -> host.launch(chooser));
            for (ComponentName item : options) {
                String pkg = item.getPackageName();
                String title = host.label(pkg);
                boolean current = item.equals(selected);
                boolean canSet = vendor && !current;
                String details = (current ? "当前默认  ·  " : canSet ? "设为盒子默认桌面  ·  " : "打开  ·  ") + pkg;
                Runnable action = canSet ? () -> host.confirm("更改默认桌面", "开机、遥控器主页键和语音返回桌面将使用「" + title + "」。", "设为默认", () -> {
                    SystemRoutes.choose(host, item);
                    host.tip(item.equals(SystemRoutes.resolvedHome(host)) ? "已设为默认桌面" : "桌面选择未生效");
                    host.refresh();
                }) : () -> open(item);
                host.iconRow(title, details, pkg, action);
            }
            if (options.isEmpty()) host.row("暂无可用桌面", "返回上一级", host::backOneLevel);
        });
    }

    private List<ServiceInfo> dreams() {
        List<ServiceInfo> result = new ArrayList<>();
        Resources system = Resources.getSystem();
        int id = system.getIdentifier("config_dreamsSupported", "bool", "android");
        if (id == 0 || !system.getBoolean(id)) return result;
        Intent query = new Intent("android.service.dreams.DreamService");
        for (ResolveInfo match : pm.queryIntentServices(query, 0)) {
            ServiceInfo s = match.serviceInfo;
            if (s != null && s.exported && s.enabled && s.applicationInfo.enabled
                    && Manifest.permission.BIND_DREAM_SERVICE.equals(s.permission)) result.add(s);
        }
        return result;
    }

    private boolean dreamOn() { return Settings.Secure.getInt(resolver, "screensaver_enabled", 0) == 1; }
    private ComponentName dream() {
        String value = Settings.Secure.getString(resolver, "screensaver_components");
        return TextUtils.isEmpty(value) ? null : ComponentName.unflattenFromString(value.split(",", 2)[0]);
    }
    private String dreamSummary() {
        if (!dreamOn()) return "已关闭";
        ComponentName current = dream();
        for (ServiceInfo service : dreams()) if (new ComponentName(service.packageName, service.name).equals(current))
            return service.loadLabel(pm).toString();
        return "系统默认";
    }
    void openDreams() {
        if (SystemRoutes.secure(host) && !dreams().isEmpty()) host.push("屏幕保护程序", this::screenSaver);
        else if (!host.external(new Intent(SystemRoutes.DREAM))) host.tip("系统未提供屏保服务");
    }

    private void screenSaver() {
        ComponentName current = dream();
        boolean on = dreamOn();
        if (on) host.row("关闭屏幕保护", dreamSummary(), () -> {
            if (!Settings.Secure.putInt(resolver, "screensaver_enabled", 0) || dreamOn()) host.tip("系统未关闭屏幕保护");
            host.refresh();
        });
        for (ServiceInfo item : dreams()) {
            ComponentName target = new ComponentName(item.packageName, item.name);
            String label = item.loadLabel(pm).toString();
            host.row(label, on && target.equals(current) ? "当前屏保" : "选择并在休眠时启动", () -> {
                if (!Settings.Secure.putString(resolver, "screensaver_components", target.flattenToShortString())
                        || !Settings.Secure.putInt(resolver, "screensaver_activate_on_sleep", 1)
                        || !Settings.Secure.putInt(resolver, "screensaver_enabled", 1)
                        || !target.equals(dream()) || !dreamOn()) host.tip("系统未接受屏保设置");
                host.refresh();
            });
        }
        host.routeRow("系统屏保设置", "打开设备自带的屏保页面", new Intent(SystemRoutes.DREAM));
    }

    void media() {
        AudioManager audio = host.getSystemService(AudioManager.class);
        if (audio != null) audioRows(audio);
        else host.row("媒体音量", "设备未提供音频服务", null);
        Display display = host.getWindowManager().getDefaultDisplay();
        String mode = mode(display.getMode());
        host.row("当前显示模式", mode, () -> {
            List<String> values = new ArrayList<>();
            for (Display.Mode supported : display.getSupportedModes()) values.add(mode(supported));
            host.info("显示设备报告的模式", TextUtils.join("\n", values));
        });
        host.routeRow("分辨率设置", "使用系统支持的输出模式", SystemRoutes.fh(host, "RESOLUTION"));
        host.routeRow("画面设置", "打开设备自带的显示选项", SystemRoutes.fh(host, "DISPLAY"), new Intent(Settings.ACTION_DISPLAY_SETTINGS));
    }

    private void audioRows(AudioManager audio) {
        if (SystemRoutes.adjustableVolume(host)) {
            int current = audio.getStreamVolume(MUSIC), max = audio.getStreamMaxVolume(MUSIC);
            boolean muted = audio.isStreamMute(MUSIC) || current == 0;
            host.meter("媒体音量", current + " / " + max + (muted ? "  ·  已静音" : ""), current, max, () -> volume(audio));
            host.toggle("静音", muted ? "已静音  ·  按确定恢复声音" : "关闭媒体声音，保留原有音量", muted, () -> {
                audio.adjustStreamVolume(MUSIC, muted ? AudioManager.ADJUST_UNMUTE : AudioManager.ADJUST_MUTE, 0);
                if (muted && audio.getStreamVolume(MUSIC) == 0) audio.setStreamVolume(MUSIC, Math.max(1, max / 4), 0);
                if (audio.isStreamMute(MUSIC) == muted) host.tip("设备未切换静音状态");
                host.refresh();
            });
        } else host.row("媒体音量", "当前输出音量固定或无法调节，请使用电视或功放遥控器", null);
        List<String> names = new ArrayList<>();
        for (AudioDeviceInfo device : audio.getDevices(AudioManager.GET_DEVICES_OUTPUTS)) {
            String type;
            switch (device.getType()) {
                case AudioDeviceInfo.TYPE_BUILTIN_SPEAKER: type = "本机扬声器"; break;
                case AudioDeviceInfo.TYPE_BLUETOOTH_A2DP: case AudioDeviceInfo.TYPE_BLUETOOTH_SCO: type = "蓝牙音频"; break;
                case AudioDeviceInfo.TYPE_HDMI: case AudioDeviceInfo.TYPE_HDMI_ARC: type = "HDMI"; break;
                case AudioDeviceInfo.TYPE_USB_DEVICE: case AudioDeviceInfo.TYPE_USB_HEADSET: type = "USB 音频"; break;
                case AudioDeviceInfo.TYPE_WIRED_HEADPHONES: case AudioDeviceInfo.TYPE_WIRED_HEADSET: type = "有线耳机"; break;
                default: type = device.getProductName().toString(); break;
            }
            if (!TextUtils.isEmpty(type) && !names.contains(type)) names.add(type);
        }
        if (!names.isEmpty()) host.row("音频输出", TextUtils.join("、", names), null);
        host.routeRow("声音设置", "打开设备自带的音频选项", new Intent(Settings.ACTION_SOUND_SETTINGS));
    }

    private String mode(Display.Mode mode) {
        return String.format(Locale.ROOT, "%d × %d  ·  %.2f Hz", mode.getPhysicalWidth(), mode.getPhysicalHeight(), mode.getRefreshRate());
    }

    private void volume(AudioManager audio) {
        LinearLayout panel = host.ui.box(true);
        SettingsUi.Modal d = host.ui.dialog("媒体音量", panel);
        TextView current = host.ui.text("", 26, CYAN, true);
        panel.addView(current, -1, host.px(45));
        SeekBar level = new SeekBar(host);
        android.content.res.ColorStateList accent = android.content.res.ColorStateList.valueOf(CYAN);
        level.setProgressTintList(accent);
        level.setThumbTintList(accent);
        level.setMax(audio.getStreamMaxVolume(MUSIC));
        level.setMin(audio.getStreamMinVolume(MUSIC));
        level.setProgress(audio.getStreamVolume(MUSIC));
        level.setKeyProgressIncrement(1);
        level.setFocusable(true);
        level.setFocusableInTouchMode(true);
        Runnable update = () -> current.setText(level.getProgress() + " / " + level.getMax());
        update.run();
        level.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar view, int progress, boolean user) { update.run(); }
            @Override public void onStartTrackingTouch(SeekBar view) { }
            @Override public void onStopTrackingTouch(SeekBar view) { }
        });
        panel.addView(level, -1, host.px(52));
        panel.addView(host.ui.description("左右调整音量，按确定保存，按返回取消。"), -1, -2);
        TextView save = host.ui.action("保存音量", () -> {
            int value = level.getProgress();
            audio.setStreamVolume(MUSIC, value, 0);
            if (audio.getStreamVolume(MUSIC) != value) host.tip("设备限制了音量，已读取实际值");
            d.dismiss(); host.refresh();
        });
        panel.addView(save, -1, host.px(45));
        d.setOnKeyListener((v, key, event) -> {
            if (key == KeyEvent.KEYCODE_DPAD_LEFT || key == KeyEvent.KEYCODE_DPAD_RIGHT) {
                if (event.getAction() == KeyEvent.ACTION_DOWN)
                    level.incrementProgressBy(key == KeyEvent.KEYCODE_DPAD_LEFT ? -1 : 1);
                return true;
            }
            return d.confirm(event, save);
        });
        host.ui.open(d);
        save.requestFocus();
    }

    void system() {
        storageRow("存储与内存", this::storage);
        if (SystemRoutes.secure(host) && !AccessibilityAccess.installed(host).isEmpty())
            host.row("无障碍服务", "管理遥控按键与已安装的辅助服务", this::accessibility);
        else host.routeRow("无障碍服务", "管理已安装的辅助服务", new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS));
        host.routeRow("使用情况访问权限", "在系统中管理应用使用记录的访问权限", new Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS));
        host.routeRow("通知使用权", "在系统中管理通知监听权限", new Intent(SystemRoutes.NOTIFICATION));
        LocationAccess.row(host);
        host.row("日期与时间", DateFormat.format("yyyy年M月d日", new Date()) + "  ·  " + TimeZone.getDefault().getDisplayName(Locale.CHINA), this::date);
        InputMethodManager input = host.getSystemService(InputMethodManager.class);
        if (input != null) {
            List<InputMethodInfo> list = input.getEnabledInputMethodList();
            if (list.size() > 1) host.row("切换输入法", "选择已启用的输入法", input::showInputMethodPicker);
            else if (!list.isEmpty()) host.row("当前输入法", list.get(0).loadLabel(pm).toString(), null);
        }
        host.routeRow("输入法设置", "管理可用的输入法", new Intent(Settings.ACTION_INPUT_METHOD_SETTINGS));
        host.routeRow("系统语言", "管理系统界面语言", new Intent(Settings.ACTION_LOCALE_SETTINGS));
        host.routeRow("待机设置", "管理待机方式", SystemRoutes.fh(host, "STANDBY"));
        host.routeRow("定时待机", "打开设备的定时待机设置", SystemRoutes.fh(host, "ACTION_MORNINGSTANDBY"));
        host.routeRow("设备高级设置", "进入设备厂商提供的常规设置", SystemRoutes.fh(host, "ADVANCED"));
        systemAction("REBOOT", "重新启动", "重启将中断当前运行的应用。请先保存进度。", "继续");
        UserManager users = host.getSystemService(UserManager.class);
        if (users != null && users.isSystemUser() && !users.hasUserRestriction(UserManager.DISALLOW_FACTORY_RESET))
            systemAction("RESET", "恢复出厂设置", "此操作会清除应用、账号和个人数据。请先备份，在设备的重置页面再次确认。", "进入重置页面");
    }

    private void systemAction(String route, String title, String message, String accept) {
        Intent intent = SystemRoutes.fh(host, route);
        if (intent != null) host.row(title, message, true, () -> host.confirm(title, message, accept, () -> host.launch(intent)));
    }

    void accessibility() {
        host.push("无障碍服务", () -> {
            if (SystemRoutes.secure(host)) for (ServiceInfo item : AccessibilityAccess.installed(host)) {
                ComponentName target = new ComponentName(item.packageName, item.name);
                boolean enabled = AccessibilityAccess.enabled(host, target);
                String label = item.loadLabel(pm).toString();
                if (target.equals(new ComponentName(host, VoiceKeyService.class))) label = "遥控按键服务";
                String action = enabled ? "关闭" : "启用";
                String title = action + "「" + label + "」";
                String notice = item.packageName + "\n" + (enabled ? "关闭后，该服务提供的辅助操作将停止。" :
                        "无障碍服务可能读取屏幕内容、接收按键或控制操作。仅为你信任的应用启用此权限。");
                host.toggle(label, (enabled ? "已启用" : "未启用") + "  ·  " + host.label(item.packageName), enabled, () ->
                        host.confirm(title, notice, action, () -> {
                            if (!AccessibilityAccess.set(host, target, !enabled)) host.tip("系统未接受这项修改");
                            else if (target.equals(new ComponentName(host, VoiceKeyService.class))) BootReceiver.keysConfigured(host);
                            host.refresh();
                        }));
            }
            host.routeRow("系统无障碍设置", "使用设备自带的无障碍页面", new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS));
        });
    }

    void date() {
        host.push("日期与时间", () -> {
            Date now = new Date();
            host.row("本地时间", DateFormat.format("yyyy年M月d日", now) + "   " + DateFormat.getTimeFormat(host).format(now)
                    + "  ·  " + TimeZone.getDefault().getID(), null);
            if (SystemRoutes.secure(host)) {
                int auto = Settings.Global.getInt(resolver, Settings.Global.AUTO_TIME, 1);
                host.toggle("自动设置时间", auto == 1 ? "已开启" : "已关闭", auto == 1, () -> {
                    if (!Settings.Global.putInt(resolver, Settings.Global.AUTO_TIME, 1 - auto)
                            || Settings.Global.getInt(resolver, Settings.Global.AUTO_TIME, auto) == auto) host.tip("系统未更改自动时间");
                    host.refresh();
                });
            }
            if (Settings.System.canWrite(host)) {
                boolean twentyFour = DateFormat.is24HourFormat(host);
                host.toggle("24 小时制", twentyFour ? "已开启" : "使用 12 小时制", twentyFour, () -> {
                    if (!Settings.System.putString(resolver, Settings.System.TIME_12_24, twentyFour ? "12" : "24")) host.tip("系统未接受时钟格式");
                    host.refresh();
                });
            }
            host.routeRow("系统时间设置", "更改时间和时区", new Intent(Settings.ACTION_DATE_SETTINGS));
        });
    }

    private String bytes(long count) { return Formatter.formatShortFileSize(host, count); }
    private void storageRow(String title, Runnable action) {
        StatFs disk = new StatFs(Environment.getDataDirectory().getAbsolutePath());
        long available = disk.getAvailableBytes(), total = disk.getTotalBytes();
        host.meter(title, "已用 " + bytes(total - available) + "  /  共 " + bytes(total) + "  ·  可用 " + bytes(available),
                total - available, total, action);
    }

    void storage() {
        host.push("存储与内存", () -> {
            storageRow("内部存储", null);
            ActivityManager activity = host.getSystemService(ActivityManager.class);
            if (activity != null) {
                ActivityManager.MemoryInfo memory = new ActivityManager.MemoryInfo();
                activity.getMemoryInfo(memory);
                host.meter("运行内存", "已用 " + bytes(memory.totalMem - memory.availMem) + "  /  共 " + bytes(memory.totalMem)
                        + "  ·  可用 " + bytes(memory.availMem), memory.totalMem - memory.availMem, memory.totalMem, null);
            }
            host.routeRow("管理存储空间", "打开设备自带的空间管理工具", SystemRoutes.fh(host, "SPACEMANAGER"), new Intent(Settings.ACTION_INTERNAL_STORAGE_SETTINGS));
            host.row("刷新", "重新读取存储和运行内存", host::refresh);
        });
    }

    void about() {
        host.row("设备型号", Build.MANUFACTURER + "  ·  " + Build.MODEL, () -> host.info("设备信息",
                "型号  " + Build.MODEL + "\n设备  " + Build.DEVICE + "\n主板  " + Build.BOARD + "\n硬件  " + Build.HARDWARE + "\n\n" + Build.FINGERPRINT));
        host.routeRow("系统信息", "查看厂商提供的硬件和版本信息", SystemRoutes.fh(host, "INFORMATION"));
        host.row("Android 版本", Build.VERSION.RELEASE + "  ·  API " + Build.VERSION.SDK_INT, null);
        long version = host.ui.firmware();
        host.row("固件版本", (version > 0 ? "构建 " + version + "  ·  " : "") + Build.DISPLAY, null);
        host.row("系统更新", FirmwareIdentity.southUsb(version) ? "华南 Recovery · 需先 USB 线刷迁移"
                : "在线 OTA · 检查更新与 Recovery 诊断", host.updates::open);
        if (!TextUtils.isEmpty(Build.VERSION.SECURITY_PATCH)) host.row("安全补丁", Build.VERSION.SECURITY_PATCH, null);
        host.row("设置与语音助手", host.version(host.getPackageName()), null);
        if (SystemRoutes.available(host, BootReceiver.HALOTV)) host.row("HaloTV 桌面", host.version(HALO), () -> host.appDetails(HALO));
        long minutes = SystemClock.elapsedRealtime() / 60000;
        host.row("运行时间", minutes / 60 + " 小时 " + minutes % 60 + " 分钟", null);
        host.row("启动与按键记录", "仅保存在本机的最近 24 条事件", () -> host.info("启动与按键记录", BootTrace.read(host)));
        host.row("许可与隐私", "本地语音和联网数据来源", () -> host.info("许可与隐私", "语音识别在本机完成，不保存或上传录音。按键测试不上传数据。天气和新闻按需联网，来源及开关见语音助手 → 联网与播报。\n\nVosk 语音识别组件  ·  Apache License 2.0\nJNA  ·  Apache License 2.0 / LGPL 2.1\nMili TTS 苏晴、Chibi  ·  Apache License 2.0"));
    }
}
