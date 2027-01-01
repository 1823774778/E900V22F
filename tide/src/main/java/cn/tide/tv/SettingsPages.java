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

    SettingsPages(HarborActivity host, RadioPages radios, Bindings bindings) {
        this.host = host;
        this.radios = radios;
        this.bindings = bindings;
    }

    void open(int index) {
        switch (index) {
            case 0: radios.network(); break;
            case 1: host.menu("潮汐设置", "画面与声音", this::media); break;
            case 2: host.menu("潮汐设置", "应用管理", this::applications); break;
            case 3: host.menu("潮汐设置", "遥控与按键", this::remote); break;
            case 4: host.menu("潮汐设置", "语音与模型", this::assistant); break;
            case 5: host.menu("潮汐设置", "设备与系统", this::system); break;
            default: throw new IllegalArgumentException("Unknown settings category");
        }
    }

    private Entry nativePanel(int icon, String label, String value, String route) {
        return new Entry(icon, label, value, () -> Device.panel(host, route));
    }

    private List<Entry> media() {
        List<Entry> result = new ArrayList<>();
        Display.Mode mode = host.getWindowManager().getDefaultDisplay().getMode();
        result.add(new Entry(R.drawable.ic_audio, "媒体音量", Device.percent(host) + "%", this::volume));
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
        result.add(nativePanel(R.drawable.ic_media, "显示输出", Device.display(host) + "   ·   "
                + Math.round(mode.getRefreshRate()) + " Hz", Settings.ACTION_DISPLAY_SETTINGS));
        result.add(nativePanel(R.drawable.ic_tune, "音频输出", "扬声器和外接设备", Settings.ACTION_SOUND_SETTINGS));
        result.add(nativePanel(R.drawable.ic_system, "屏幕保护", "原厂设置", Settings.ACTION_DREAM_SETTINGS));
        return result;
    }

    private void volume() {
        AudioManager sound = host.getSystemService(AudioManager.class);
        if (sound.isVolumeFixed()) {
            host.tip("当前音量由外接设备控制");
            return;
        }
        host.menu("画面与声音", "媒体音量", () -> {
            List<Entry> choices = new ArrayList<>();
            int current = Device.percent(host);
            for (int direction : new int[]{AudioManager.ADJUST_RAISE, AudioManager.ADJUST_LOWER}) {
                choices.add(new Entry(R.drawable.ic_audio, direction > 0 ? "调高一级" : "调低一级", current + "%", () -> {
                    try {
                        sound.adjustStreamVolume(AudioManager.STREAM_MUSIC, direction, AudioManager.FLAG_SHOW_UI);
                    } catch (SecurityException denied) {
                        host.tip("请使用音频设备调节音量");
                    }
                    host.redraw();
                }));
            }
            for (int percent : new int[]{0, 25, 50, 75}) {
                choices.add(new Entry(R.drawable.ic_signal, percent == 0 ? "静音" : "设为 " + percent + "%", "媒体音量", () -> {
                    Device.volume(host, percent);
                    host.redraw();
                }));
            }
            return choices;
        });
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

    private List<Entry> applications() {
        List<Entry> list = new ArrayList<>();
        list.add(nativePanel(R.drawable.ic_tune, "默认桌面", "选择主屏幕应用", Settings.ACTION_HOME_SETTINGS));
        list.add(nativePanel(R.drawable.ic_apps, "全部应用", "应用信息和权限", Settings.ACTION_MANAGE_APPLICATIONS_SETTINGS));
        for (Device.App app : Device.apps(host)) {
            list.add(new Entry(R.drawable.ic_apps, app.name, app.system ? "系统应用" : "用户应用", () -> appMenu(app)));
        }
        return list;
    }

    private void appMenu(Device.App app) {
        host.menu("应用管理", app.name, () -> {
            List<Entry> list = new ArrayList<>();
            list.add(new Entry(R.drawable.ic_apps, "打开应用", app.packageName, () -> {
                if (!Device.open(host, app.packageName)) host.tip("应用不可用，请检查安装状态");
            }));
            Uri uri = Uri.fromParts("package", app.packageName, null);
            list.add(new Entry(R.drawable.ic_dot, "应用信息", "权限和存储", () -> Device.panel(host,
                    new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, uri))));
            if (!app.system) list.add(new Entry(R.drawable.ic_remove, "卸载应用", "进入系统确认页", () -> {
                if (Device.start(host, new Intent(Intent.ACTION_DELETE, uri))) host.onBackPressed();
                else host.tip("请在系统应用管理中卸载");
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
        list.add(nativePanel(R.drawable.ic_keyboard, "输入法", "语言与输入", Settings.ACTION_INPUT_METHOD_SETTINGS));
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
        result.add(new Entry(R.drawable.ic_system, "本地模型", "中文识别与小潮语言模型", this::models));
        return result;
    }

    private void inputs() {
        host.menu("语音与模型", "收音设备", () -> {
            List<Entry> list = new ArrayList<>();
            list.add(new Entry(R.drawable.ic_mic, "系统自动选择", "使用默认输入", () -> {
                Microphone.select(host, null);
                host.onBackPressed();
            }));
            for (android.media.AudioDeviceInfo input : Microphone.devices(host)) {
                list.add(new Entry(R.drawable.ic_mic, Microphone.name(input), "选择此设备", () -> {
                    Microphone.select(host, input);
                    host.onBackPressed();
                }));
            }
            return list;
        });
    }

    private void models() {
        host.menu("语音与模型", "本地模型", () -> {
            List<Entry> list = new ArrayList<>();
            list.add(new Entry(R.drawable.ic_mic, "中文语音识别", "Vosk  ·  小型中文 0.22", () ->
                    host.confirm("语音识别", "首次使用时释放模型到本机。音频仅用于本次识别，支持系统提供的录音输入。", "试用", () -> TalkActivity.open(host, true))));
            list.add(new Entry(R.drawable.ic_voice, "小潮语言模型", "本机运行   ·   中文三元模型", () ->
                    host.confirm("小潮语言模型", "使用内置中文语料学习连续字的条件概率，判断设备控制、时间、天气等问题，支持接着问明天的天气。", "试用", () -> TalkActivity.open(host, false))));
            list.add(new Entry(R.drawable.ic_globe, "联网数据来源", "Open-Meteo 与维基百科", () ->
                    host.confirm("数据来源", "天气来自 Open-Meteo，城市数据来自 GeoNames。百科条目摘要来自维基百科贡献者，遵循 CC BY-SA 4.0。", "知道了", () -> {})));
            list.add(new Entry(R.drawable.ic_dot, "开源许可", "Apache 2.0", () -> {
                try {
                    String notice = SpeechFiles.text(host, "NOTICE.txt") + "\n\n" + SpeechFiles.text(host, "Apache-2.0.txt");
                    host.confirm("开源许可", notice, "知道了", () -> {});
                } catch (java.io.IOException missing) { host.tip("许可文件缺失"); }
            }));
            return list;
        });
    }

    private List<Entry> system() {
        List<Entry> result = new ArrayList<>();
        result.add(new Entry(R.drawable.ic_upgrade, "系统更新", "查看更新内容与下载进度",
                () -> Device.start(host, new Intent(host, UpdatesActivity.class))));
        result.add(new Entry(R.drawable.ic_system, "关于本机", Build.MODEL + "   ·   Android " + Build.VERSION.RELEASE,
                () -> host.confirm("关于本机", "设备  " + Build.MODEL + "\n系统  Android " + Build.VERSION.RELEASE
                        + "\n固件标识  " + Build.DISPLAY + "\n潮汐设置  " + version(), "知道了", () -> {})));
        result.add(new Entry(R.drawable.ic_time, "日期与时间", TimeZone.getDefault().getID(), this::clock));
        result.add(nativePanel(R.drawable.ic_apps, "本机存储", "可用 " + Device.free(host) + " / "
                + Formatter.formatFileSize(host, Environment.getDataDirectory().getTotalSpace()), Settings.ACTION_INTERNAL_STORAGE_SETTINGS));
        result.add(nativePanel(R.drawable.ic_globe, "系统语言", Locale.getDefault().getDisplayName(), Settings.ACTION_LOCALE_SETTINGS));
        result.add(new Entry(R.drawable.ic_tune, "原厂高级设置", "打开设备内置面板", () -> Device.original(host)));
        return result;
    }

    private String version() {
        try {
            return host.getPackageManager().getPackageInfo(host.getPackageName(), 0).versionName;
        } catch (android.content.pm.PackageManager.NameNotFoundException missing) {
            return "未知";
        }
    }

    private void clock() {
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
            result.add(nativePanel(R.drawable.ic_tune, "时区和时间", TimeZone.getDefault().getID(), Settings.ACTION_DATE_SETTINGS));
            return result;
        });
    }
}
