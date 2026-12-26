package com.e900v22f.suite;

import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Parse a complete utterance, never a partial transcript or an arbitrary substring. */
final class VoiceCommand {
    enum Action { HOME, GENTV, EXIT, SETTINGS, WIFI, BLUETOOTH, DISPLAY, SOUND, APPS, INFO,
        UPDATE, RAISE, LOWER, MUTE, UNMUTE, LEVEL, OPEN, UNKNOWN }

    final Action action;
    final String argument;

    private VoiceCommand(Action action) { this(action, ""); }
    private VoiceCommand(Action action, String argument) {
        this.action = action;
        this.argument = argument;
    }

    static String normalize(String s) {
        return s.toLowerCase(Locale.ROOT).replaceAll("[\\s　]+", "").replaceFirst("[。！!，,]+$", "");
    }

    private static final Pattern LEVEL = Pattern.compile(
            "(?:把)?(?:媒体)?(?:音量|声音)(?:调到|调整到|调为|设为|设置为|设置成|调成|到)?(?:百分之)?([0-9零〇一二两三四五六七八九十百]{1,3})(?:%|％)?");

    static VoiceCommand parse(String text) {
        String t = normalize(text).replaceFirst("^(请帮我|帮我|请)", "");
        switch (t) {
            case "首页": case "主屏": case "主页": case "桌面": case "回到桌面": case "返回桌面":
            case "返回主页": case "打开桌面": case "回到主页": case "返回主屏":
                return new VoiceCommand(Action.HOME);
            case "打开gentv": case "打开电视桌面":
                return new VoiceCommand(Action.GENTV);
            case "退出": case "返回": case "取消": case "关闭语音助手": case "关闭助手":
                return new VoiceCommand(Action.EXIT);
            case "音量加": case "音量加一": case "音量大一点": case "声音大一点": case "大声一点":
            case "调高音量": case "增大音量": case "加大音量": return new VoiceCommand(Action.RAISE);
            case "音量减": case "音量减一": case "音量小一点": case "声音小一点": case "小声一点":
            case "调低音量": case "减小音量": case "降低音量": return new VoiceCommand(Action.LOWER);
            case "静音": case "打开静音": case "开启静音": case "关闭声音": return new VoiceCommand(Action.MUTE);
            case "取消静音": case "解除静音": case "关闭静音": case "恢复声音": case "恢复音量":
            case "打开声音": return new VoiceCommand(Action.UNMUTE);
        }
        Matcher level = LEVEL.matcher(t);
        if (level.matches()) {
            int value = percent(level.group(1));
            if (value >= 0 && value <= 100) return new VoiceCommand(Action.LEVEL, String.valueOf(value));
            return new VoiceCommand(Action.UNKNOWN);
        }
        String target = t.replaceFirst("^(打开|进入|启动)", "");
        switch (target) {
            case "系统更新": case "系统升级": case "系统更新页面": case "固件更新": case "检查更新":
                return new VoiceCommand(Action.UPDATE);
            case "设置": case "系统设置": return new VoiceCommand(Action.SETTINGS);
            case "无线": case "网络": case "wifi": case "wi-fi": case "无线网络": case "网络设置":
            case "无线设置": case "wifi设置": case "wi-fi设置": case "无线网络设置": case "wi-fi网络设置":
                return new VoiceCommand(Action.WIFI);
            case "蓝牙": case "蓝牙设置": case "蓝牙配对": return new VoiceCommand(Action.BLUETOOTH);
            case "显示设置": case "屏幕设置": case "亮度设置": return new VoiceCommand(Action.DISPLAY);
            case "声音设置": case "音量设置": return new VoiceCommand(Action.SOUND);
            case "应用管理": case "应用设置": return new VoiceCommand(Action.APPS);
            case "设备信息": case "系统信息": case "关于本机": return new VoiceCommand(Action.INFO);
        }
        if (target.length() >= 2 && target.length() <= 32 && !target.equals(t)
                && !target.matches(".*(安装|刷机|更新|升级|恢复出厂|重置|语音助手|卸载|关机|重启|然后|，|。).*")) {
            return new VoiceCommand(Action.OPEN, target);
        }
        return new VoiceCommand(Action.UNKNOWN);
    }

    private static int percent(String raw) {
        String value = raw.replace('两', '二').replace('〇', '零');
        if (value.matches("0|[1-9][0-9]{0,2}")) return Integer.parseInt(value);
        if (value.equals("一百") || value.equals("百")) return 100;
        String digits = "零一二三四五六七八九";
        if (value.length() == 1 && !value.equals("十")) return digits.indexOf(value);
        if (!value.matches("[一二三四五六七八九]?十[一二三四五六七八九]?")) return -1;
        int tens = value.startsWith("十") ? 1 : digits.indexOf(value.charAt(0));
        return 10 * tens + (value.endsWith("十") ? 0 : digits.indexOf(value.charAt(value.length() - 1)));
    }
}
