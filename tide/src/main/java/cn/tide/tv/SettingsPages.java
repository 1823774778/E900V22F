package cn.tide.tv;

import android.content.Intent;
import android.media.AudioManager;
import android.net.Uri;
import android.os.Build;
import android.os.Environment;
import android.provider.Settings;
import android.text.format.DateFormat;
import android.text.format.Formatter;
import android.view.Display;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.TimeZone;

import cn.tide.tv.HarborActivity.Entry;

/** Settings read back live platform values rather than maintaining shadow switches. */
final class SettingsPages {
    private final HarborActivity host;
    private final RadioPages radios;
    private final Bindings bindings;
    private final SystemPages controls;

    SettingsPages(HarborActivity host, RadioPages radios, Bindings bindings) {
        this.host = host;
        controls = new SystemPages(host);
        this.radios = radios;
        this.bindings = bindings;
    }

    boolean supports(int index) {
        if (index == 5) return Alerts.available(host);
        if (index == 6) return controls.accessible();
        return true;
    }

    void open(int index) {
        switch (index) {
            case 0: radios.network(); break;
            case 1: host.menu("潮汐设置", "画面与声音", this::media); break;
            case 2: host.menu("潮汐设置", "应用管理", this::applications); break;
            case 3: host.menu("潮汐设置", "遥控与按键", this::remote); break;
            case 4: host.menu("潮汐设置", "语音与模型", this::assistant); break;
            case 5: host.menu("潮汐设置", "通知管理", () -> Alerts.rows(host)); break;
            case 6: host.menu("潮汐设置", "辅助功能", controls::accessibility); break;
            case 7: host.menu("潮汐设置", "设备与系统", this::system); break;
            default: throw new IllegalArgumentException("Unknown settings category");
        }
    }

    private List<Entry> media() {
        List<Entry> result = new ArrayList<>();
        Display.Mode mode = host.getWindowManager().getDefaultDisplay().getMode();
        result.add(new Entry(R.drawable.ic_audio, "媒体音量", Device.percent(host) + "%", () -> host.changeVolume(android.view.KeyEvent.KEYCODE_VOLUME_MUTE)));
        boolean clicks = Settings.System.getInt(host.getContentResolver(), Settings.System.SOUND_EFFECTS_ENABLED, 1) == 1;
        result.add(new Entry(R.drawable.ic_signal, "按键提示音", clicks ? "开启" : "关闭", clicks, () -> {
            if (Device.write(host, Settings.System.SOUND_EFFECTS_ENABLED, clicks ? 0 : 1, false)) {
                AudioManager audio = host.getSystemService(AudioManager.class);
                if (clicks) audio.unloadSoundEffects();
                else audio.loadSoundEffects();
                host.redraw();
            }
        }));
        int timeout = Settings.System.getInt(host.getContentResolver(), Settings.System.SCREEN_OFF_TIMEOUT, 0);
        String duration = timeout >= 60_000 && timeout < Integer.MAX_VALUE ? (timeout / 60_000) + " 分钟" : "系统默认";
        result.add(new Entry(R.drawable.ic_time, "无操作休眠", duration, this::sleep));
        result.add(new Entry(R.drawable.ic_media, "显示输出", Device.display(host) + "   ·   "
                + Math.round(mode.getRefreshRate()) + " Hz", controls::display));
        result.add(new Entry(R.drawable.ic_tune, "音频输出", "音频设备与环绕声", controls::audio));
        if (controls.dreamSupport()) result.add(new Entry(R.drawable.ic_system, "屏幕保护", "选择屏保与启动条件", controls::dreams));
        return result;
    }

    private void sleep() {
        host.menu("画面与声音", "无操作休眠", () -> {
            List<Entry> list = new ArrayList<>();
            int current = Settings.System.getInt(host.getContentResolver(), Settings.System.SCREEN_OFF_TIMEOUT, 0);
            for (int minutes : new int[]{1, 5, 10, 15, 30, 60}) {
                int value = minutes * 60_000;
                list.add(new Entry(R.drawable.ic_time, minutes + " 分钟", current == value ? "当前" : "", () -> {
                    if (Device.write(host, Settings.System.SCREEN_OFF_TIMEOUT, value, false)) host.onBackPressed();
                }));
            }
            return list;
        });
    }

    int appHeaderCount;

    private List<Entry> applications() {
        List<Entry> list = new ArrayList<>();
        list.add(new Entry(R.drawable.ic_tune, "默认桌面", "主页键与桌面应用", controls::home));
        list.add(new Entry(R.drawable.ic_system, "系统设置权限", "潮汐系统集成与授权状态", controls::systemAccess));
        list.add(new Entry(R.drawable.ic_system, "HaloTV 权限", "桌面守护、通知和特殊权限", controls::halo));
        list.add(new Entry(R.drawable.ic_apps, "全部应用", "应用信息和权限", this::allApps));
        list.add(new Entry(R.drawable.ic_tune, "隐私与权限", "按权限查看当前授权", controls::privacy));
        appHeaderCount = list.size();
        for (Device.App app : Device.apps(host)) {
            list.add(new Entry(R.drawable.ic_apps, app.name, app.system ? "系统应用" : "用户应用", () -> appMenu(app)));
        }
        return list;
    }

    void allApps() {
        host.menu("应用管理", "全部应用", () -> {
            List<Entry> entries = new ArrayList<>();
            android.content.pm.PackageManager pm = host.getPackageManager();
            for (android.content.pm.ApplicationInfo info : pm.getInstalledApplications(0)) {
                if (Device.stock(info.packageName)) continue;
                String name = info.loadLabel(pm).toString();
                entries.add(new Entry(R.drawable.ic_apps, name, info.packageName,
                        () -> controls.details(info.packageName, name)));
            }
            entries.sort((a, b) -> a.title.compareToIgnoreCase(b.title));
            return entries;
        });
    }

    private void appMenu(Device.App app) {
        host.menu("应用管理", app.name, () -> {
            List<Entry> list = new ArrayList<>();
            list.add(new Entry(R.drawable.ic_apps, "打开应用", app.packageName, () -> {
                if (!Device.open(host, app.packageName)) host.tip("应用不可用，请检查安装状态");
            }));
            Uri uri = Uri.fromParts("package", app.packageName, null);
            list.add(new Entry(R.drawable.ic_dot, "应用信息与权限", "通知、权限与特殊访问",
                    () -> controls.details(app.packageName, app.name)));
            if (!app.system) list.add(new Entry(R.drawable.ic_remove, "卸载应用", "进入系统确认页", () -> {
                if (Device.start(host, new Intent(Intent.ACTION_DELETE, uri))) host.onBackPressed();
                else host.tip("此设备无法卸载该应用");
            }));
            return list;
        });
    }

    private List<Entry> remote() {
        List<Entry> list = new ArrayList<>();
        list.add(new Entry(R.drawable.ic_pad, "自定义按键", bindings.status(), bindings::show));
        list.add(bindings.voiceEntry());
        if (Device.bluetooth(host) != null) {
            list.add(new Entry(R.drawable.ic_bt, "蓝牙与配件", Device.bluetoothOn(host) ? "已开启" : "已关闭", radios::bluetooth));
        }
        if (host.getSystemService(android.view.inputmethod.InputMethodManager.class) != null)
            list.add(new Entry(R.drawable.ic_keyboard, "输入法", "选择键盘", controls::keyboard));
        return list;
    }

    private List<Entry> assistant() {
        List<Entry> result = new ArrayList<>();
        boolean online = AssistantPrefs.online(host);
        boolean spoken = AssistantPrefs.spoken(host);
        String city = AssistantPrefs.city(host);
        result.add(new Entry(R.drawable.ic_voice, "小潮助手", "语音或文字提问", () -> TalkActivity.open(host, false)));
        result.add(new Entry(R.drawable.ic_globe, "联网问答", online ? "天气与百科已开启" : "关闭", online, () -> {
            if (online) {
                AssistantPrefs.online(host, false);
                host.redraw();
            } else AssistantPrefs.askOnline(host, host::redraw);
        }));
        result.add(new Entry(R.drawable.ic_edit, "天气城市", city.isEmpty() ? "按提问中的城市查询" : city,
                () -> host.textEntry("输入城市名", city, value -> {
                    if (!Forecast.validPlace(value)) { host.tip("请输入城市名，例如杭州"); return; }
                    AssistantPrefs.city(host, value);
                    host.redraw();
                })));
        result.add(new Entry(R.drawable.ic_audio, "回答朗读", spoken ? "优先本机中文语音" : "关闭", spoken, () -> {
            AssistantPrefs.spoken(host, !spoken);
            host.redraw();
        }));
        result.add(new Entry(R.drawable.ic_mic, "收音设备", Microphone.label(host), this::inputs));
        result.add(new Entry(R.drawable.ic_system, "本地模型", "下载中文识别与 Qwen 0.5B", this::models));
        return result;
    }

    private void inputs() {
        host.menu("语音与模型", "收音设备", () -> {
            List<Entry> list = new ArrayList<>();
            list.add(new Entry(R.drawable.ic_mic, "自动选择", "优先匹配移动遥控器", () -> {
                Microphone.select(host, null);
                host.onBackPressed();
            }));
            list.add(new Entry(R.drawable.ic_mic, Microphone.SYSTEM_LABEL, "使用 Android 音频输入", () -> {
                Microphone.systemOnly(host);
                host.onBackPressed();
            }));
            list.add(new Entry(R.drawable.ic_signal, "上次收音与按键", VoiceTrace.summary(), () ->
                    host.confirm("上次收音与按键", VoiceTrace.details(), "知道了", () -> { })));
            for (android.media.AudioDeviceInfo input : Microphone.devices(host)) {
                list.add(new Entry(R.drawable.ic_mic, Microphone.name(input), "选择此设备", () -> {
                    Microphone.select(host, input);
                    host.onBackPressed();
                }));
            }
            return list;
        });
    }

    void models() {
        host.menu("语音与模型", "本地模型", () -> {
            List<Entry> list = new ArrayList<>();
            list.add(SpeechFiles.SPEECH.row(host, R.drawable.ic_mic));
            list.add(SpeechFiles.QWEN.row(host, R.drawable.ic_voice));
            list.add(new Entry(R.drawable.ic_globe, "联网数据来源", "Open-Meteo 与维基百科", () ->
                    host.confirm("数据来源", "天气来自 Open-Meteo，城市数据来自 GeoNames。百科条目摘要来自维基百科贡献者，遵循 CC BY-SA 4.0。", "知道了", () -> {})));
            list.add(new Entry(R.drawable.ic_dot, "开源许可", "MIT 与 Apache 2.0", () -> {
                try {
                    String notice = "HaloTV 6.0 · 设置组件与导航适配\n" + SpeechFiles.text(host, "HaloTV-MIT.txt") + "\n\n" + SpeechFiles.text(host, "NOTICE.txt") + "\n\n" + SpeechFiles.text(host, "Apache-2.0.txt");
                    host.confirm("开源许可", notice, "知道了", () -> {});
                } catch (java.io.IOException missing) { host.tip("许可文件缺失"); }
            }));
            return list;
        });
    }

    private List<Entry> system() {
        List<Entry> result = new ArrayList<>();
        result.add(new Entry(R.drawable.ic_upgrade, "系统更新", "检查更新、后台下载与线路测速",
                () -> Device.start(host, new Intent(host, UpdatesActivity.class))));
        result.add(new Entry(R.drawable.ic_system, "关于本机", Build.MODEL + "   ·   Android " + Build.VERSION.RELEASE,
                () -> host.confirm("关于本机", "设备  " + Build.MODEL + "\n系统  Android " + Build.VERSION.RELEASE
                        + "\n固件标识  " + Build.DISPLAY + "\n潮汐设置  " + version(), "知道了", () -> {})));
        if (host.getSystemService(android.app.AlarmManager.class) != null) result.add(new Entry(R.drawable.ic_time, "日期与时间", TimeZone.getDefault().getID(), this::clock));
        result.add(new Entry(R.drawable.ic_apps, "本机存储", "可用 " + Device.free(host) + " / "
                + Formatter.formatFileSize(host, Environment.getDataDirectory().getTotalSpace()), controls::storage));
        if (host.checkSelfPermission("android.permission.CHANGE_CONFIGURATION") == 0) result.add(new Entry(R.drawable.ic_globe, "系统语言", Locale.getDefault().getDisplayName(), controls::languages));
        if (NetworkDebug.available(host)) result.add(new Entry(R.drawable.ic_lan, "网络调试（ADB）",
                NetworkDebug.summary(host), () -> NetworkDebug.show(host)));
        boolean debug = Settings.Global.getInt(host.getContentResolver(), Settings.Global.ADB_ENABLED, 0) == 1;
        if (NetworkDebug.usbSupported(host)) result.add(new Entry(R.drawable.ic_tune, "USB 调试（ADB）", debug ? "已开启" : "已关闭", debug, () -> {
            Runnable change = () -> {
                if (debug) NetworkDebug.cancel(host);
                if (Device.write(host, Settings.Global.ADB_ENABLED, debug ? 0 : 1, true)) {
                    host.getSharedPreferences(Device.PREFS, 0).edit().putBoolean("usb-default-set", true).apply();
                    host.redraw();
                }
            };
            if (debug) change.run();
            else host.confirm("开启 USB 调试", "允许经你授权的电脑通过 USB 调试这台设备。", "开启", change);
        }));
        return result;
    }

    private String version() {
        try {
            return host.getPackageManager().getPackageInfo(host.getPackageName(), 0).versionName;
        } catch (android.content.pm.PackageManager.NameNotFoundException missing) {
            return "未知";
        }
    }

    void clock() {
        host.menu("设备与系统", "日期与时间", () -> {
            List<Entry> result = new ArrayList<>();
            boolean automatic = Settings.Global.getInt(host.getContentResolver(), Settings.Global.AUTO_TIME, 1) == 1;
            boolean use24 = DateFormat.is24HourFormat(host);
            result.add(new Entry(R.drawable.ic_globe, "网络自动校时", automatic ? "已开启" : "已关闭", automatic, () -> {
                if (Device.write(host, Settings.Global.AUTO_TIME, automatic ? 0 : 1, true)) host.redraw();
            }));
            result.add(new Entry(R.drawable.ic_time, "24 小时制", use24 ? "已开启" : "已关闭", use24, () -> {
                if (Device.write(host, Settings.System.TIME_12_24, use24 ? 12 : 24, false)) host.redraw();
            }));
            result.add(new Entry(R.drawable.ic_tune, "时区", TimeZone.getDefault().getID(), controls::zones));
            if (!automatic) result.add(new Entry(R.drawable.ic_edit, "设置日期与时间", "年-月-日 时:分", controls::time));
            return result;
        });
    }
}
