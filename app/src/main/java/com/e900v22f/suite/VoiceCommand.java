package com.e900v22f.suite;

import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Parse a complete utterance, never a partial transcript or an arbitrary substring. */
final class VoiceCommand {
    enum Action { HOME, HALOTV, HALO_SETTINGS, EXIT, SETTINGS, WIFI, BLUETOOTH, DISPLAY, SOUND, APPS, INFO,
        RAISE, LOWER, MUTE, UNMUTE, LEVEL, OPEN, STORAGE, DATE, LOCATION, ACCESS,
        HOMES, PLAY, PAUSE, NEXT, PREVIOUS, DICTATE, WEATHER, NEWS, SUN, UNKNOWN }

    final Action action;
    final String argument;

    private VoiceCommand(Action action) { this(action, ""); }
    private VoiceCommand(Action action, String argument) {
        this.action = action;
        this.argument = argument;
    }

    static String normalize(String s) {
        return VoiceText.compact(java.text.Normalizer.normalize(s, java.text.Normalizer.Form.NFKC))
                .toLowerCase(Locale.ROOT).replaceFirst("[。！!，,]+$", "");
    }

    static boolean blocked(String s) {
        return s.matches(".*(不要|不用|不想|别|禁止|停止打开|安装|卸载|刷机|恢复出厂|重置|关机|重启|删除|清除|然后|接着|再打开|并且|同时|[，。!?？！:：/;&]|\\[unk\\]).*");
    }

    private static final Pattern WEATHER = Pattern.compile(
            "(今天|今日|明天|后天|现在)?(?:的)?([一-龥]{2,8}?)??(今天|今日|明天|后天|现在)?的?"
            + "(?:天气(?:预报|情况)?(?:怎么样|怎样|如何|好不好|好吗|是什么样的|是什么|多少度|冷不冷|热不热|会下雨吗)?"
            + "|(?:气温|温度)(?:怎么样|是多少度|是多少|多少度|多少|如何)?|(?:会不会|会|要|有没有)?下雨吗?|(?:几点|什么时候)?(?:日出|日落|太阳升起|太阳落山)(?:时间|是几点|几点)?|要带伞吗|需要带伞吗|多少度)");

    private static final Pattern LEVEL = Pattern.compile(
            "(?:把|将)?(?:媒体|电视|盒子)?(?:音量|声音)(?:调到|调整到|调为|设为|设置为|设置成|调成|到|调整为|调至|设置到|调)?(?:百分之)?([0-9零〇一二两三四五六七八九十百]{1,3})(?:%|％)?");

    static VoiceCommand parse(String text) {
        if (text == null || text.length() > 128) return new VoiceCommand(Action.UNKNOWN);
        String t = normalize(text).replaceFirst("^(?:你好|小助手|语音助手)[,、]?", "")
                .replaceFirst("^(?:麻烦你|麻烦|请你|请)?(?:帮我|给我|替我|我想要|我想|我要)?", "")
                .replaceFirst("(?:一下吧|一下|吧|好吗)$", "");
        String question = t.replaceFirst("[?？]+$", "")
                .replaceFirst("^(?:查一查|查一下|查询一下|查询|查查|看看|看一下|告诉我|播报一下|播报|说说|听听|听|知道|了解一下|了解|请问|查)", "");
        if (!blocked(question) && !question.contains(",")) {
            if (question.matches("(?:现在|今天|今日|最近|近期|最新|这两天)?(?:有|都)?(?:什么|哪些)?(?:新鲜|重要|热点|最新)?的?(?:新闻|要闻|头条)(?:头条|快讯|播报)?(?:是什么|有哪些|有啥|有什么|都有什么|都有哪些|怎么样)?[啊呢吗呀]?"))
                return new VoiceCommand(Action.NEWS);
            String weather = question.replaceFirst("[啊呢呀]$", "");
            Matcher place = WEATHER.matcher(weather);
            if (place.matches()) {
                String city = place.group(2) == null ? "" : place.group(2);
                if (city.matches("本地|当地|这里|这边|我们这边|我这里")) city = "";
                if (!city.matches(".*(?:打开|进入|启动|播放|不要|取消|关闭|新闻|昨天|后天|明天|今天|下周|周末|最近|未来|这周|这几天|星期|现在|如何|不是|不查|不听|我的|想听|查看|几点|什么时候|为什么|告诉|可以|能否|请问|想知道|预报|有没有|出门|需要).*")
                        && (place.group(1) == null || place.group(3) == null)) {
                    String day = place.group(1) != null ? place.group(1) : place.group(3);
                    return new VoiceCommand(weather.matches(".*(日出|日落|太阳升起|太阳落山).*") ? Action.SUN : Action.WEATHER, ("明天".equals(day) ? "1" : "后天".equals(day) ? "2" : "0") + city);
                }
            }
        }
        if (blocked(t) || t.contains(",")) return new VoiceCommand(Action.UNKNOWN);
        switch (t) {
            case "回家": case "回主页": case "回桌面": case "回到首页": case "返回首页":
            case "首页": case "主屏": case "主页": case "桌面": case "回到桌面": case "返回桌面":
            case "返回主页": case "打开桌面": case "回到主页": case "返回主屏":
                return new VoiceCommand(Action.HOME);
            case "打开halotv": case "进入halotv": case "启动halotv": case "打开电视桌面":
            case "打开哈喽电视": case "打开哈啰电视": case "打开哈罗电视": case "打开光环桌面":
                return new VoiceCommand(Action.HALOTV);
            case "打开halotv设置": case "打开halotv桌面设置": case "打开电视桌面设置":
            case "打开桌面设置": case "打开哈喽电视设置": return new VoiceCommand(Action.HALO_SETTINGS);
            case "听写": case "开始听写": case "混合听写": case "打开听写": case "语音输入":
                return new VoiceCommand(Action.DICTATE);
            case "播放": case "继续播放": case "恢复播放": return new VoiceCommand(Action.PLAY);
            case "暂停": case "暂停播放": return new VoiceCommand(Action.PAUSE);
            case "下一首": case "下一个视频": case "下一集": return new VoiceCommand(Action.NEXT);
            case "上一首": case "上一个视频": case "上一集": return new VoiceCommand(Action.PREVIOUS);
            case "退出": case "返回": case "取消": case "关闭语音助手": case "关闭助手":
                return new VoiceCommand(Action.EXIT);
            case "音量加": case "音量加一": case "音量大一点": case "声音大一点": case "大声一点":
            case "音量加一格": case "再大声一点": case "声音大点": case "调大声音": case "调大音量": case "大点声":
            case "调高音量": case "增大音量": case "加大音量": return new VoiceCommand(Action.RAISE);
            case "音量减": case "音量减一": case "音量小一点": case "声音小一点": case "小声一点":
            case "音量减一格": case "再小声一点": case "声音小点": case "调小声音": case "调小音量": case "小点声":
            case "调低音量": case "减小音量": case "降低音量": return new VoiceCommand(Action.LOWER);
            case "静音": case "打开静音": case "开启静音": case "关闭声音": return new VoiceCommand(Action.MUTE);
            case "取消静音": case "解除静音": case "关闭静音": case "恢复声音": case "恢复音量":
            case "打开声音": return new VoiceCommand(Action.UNMUTE);
        }
        Matcher level = LEVEL.matcher(t);
        if (level.matches()) {
            int value = t.endsWith("百分之百") ? 100 : percent(level.group(1));
            if (value >= 0 && value <= 100) return new VoiceCommand(Action.LEVEL, String.valueOf(value));
            return new VoiceCommand(Action.UNKNOWN);
        }
        if (t.matches("(?:把|将)?(?:媒体)?(?:音量|声音)调(?:大|高)(?:一?点)?")) return new VoiceCommand(Action.RAISE);
        if (t.matches("(?:把|将)?(?:媒体)?(?:音量|声音)调(?:小|低)(?:一?点)?")) return new VoiceCommand(Action.LOWER);
        String target = t.replaceFirst("^(?:打开|进入|启动|运行|切换到)(?:一下)?", "");
        switch (target) {
            case "存储": case "存储空间": case "存储与内存": case "内存": return new VoiceCommand(Action.STORAGE);
            case "日期设置": case "日期与时间": case "时间设置": return new VoiceCommand(Action.DATE);
            case "位置信息": case "位置设置": case "定位设置": return new VoiceCommand(Action.LOCATION);
            case "无障碍": case "无障碍服务": case "无障碍设置": return new VoiceCommand(Action.ACCESS);
            case "默认桌面": case "默认桌面设置": return new VoiceCommand(Action.HOMES);
            case "设置": case "系统设置": return new VoiceCommand(Action.SETTINGS);
            case "无线": case "网络": case "wifi": case "wi-fi": case "无线网络": case "网络设置":
            case "无线设置": case "wifi设置": case "wi-fi设置": case "无线网络设置": case "wi-fi网络设置":
                return new VoiceCommand(Action.WIFI);
            case "蓝牙": case "蓝牙设置": case "蓝牙配对": return new VoiceCommand(Action.BLUETOOTH);
            case "显示设置": case "屏幕设置": case "亮度设置": return new VoiceCommand(Action.DISPLAY);
            case "媒体音量": case "音频设置": case "声音设置": case "音量设置": return new VoiceCommand(Action.SOUND);
            case "应用管理": case "应用设置": return new VoiceCommand(Action.APPS);
            case "关于设备": case "设备信息": case "系统信息": case "关于本机": return new VoiceCommand(Action.INFO);
        }
        if (!target.equals(t) && applicationName(target)
                && !target.matches(".*(更新|升级|语音助手|打开|进入|启动|取消|关闭|静音|调到|返回桌面|播放(?!器)|暂停).*")) {
            return new VoiceCommand(Action.OPEN, target);
        }
        return new VoiceCommand(Action.UNKNOWN);
    }

    // Character.isIdeographic works on both Android P and the JVM, including CJK extensions.
    private static boolean applicationName(String name) {
        int length = name.codePointCount(0, name.length());
        if (length < 2 || length > 40) return false;
        for (int i = 0; i < name.length();) {
            int c = name.codePointAt(i);
            if (!Character.isIdeographic(c) && !(c >= 'a' && c <= 'z') && !(c >= '0' && c <= '9')
                    && "+._·-".indexOf(c) < 0) return false;
            i += Character.charCount(c);
        }
        return true;
    }

    private static int percent(String raw) {
        String value = raw.replace('两', '二').replace('〇', '零');
        if (value.matches("0|[1-9][0-9]{0,2}")) return Integer.parseInt(value);
        if (value.equals("一百")) return 100;
        String digits = "零一二三四五六七八九";
        if (value.length() == 1 && !value.equals("十")) return digits.indexOf(value);
        if (!value.matches("[一二三四五六七八九]?十[一二三四五六七八九]?")) return -1;
        int tens = value.startsWith("十") ? 1 : digits.indexOf(value.charAt(0));
        return 10 * tens + (value.endsWith("十") ? 0 : digits.indexOf(value.charAt(value.length() - 1)));
    }
}
