package cn.tide.tv;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Device commands never depend on a downloaded language model. */
final class TideLanguage {
    enum Topic { TIME, SPACE, NETWORK, LOUDER, SOFTER, WEATHER, HELP, KNOWLEDGE }

    private static final Pattern SPACING = Pattern.compile("[\\s，。？！、,.!?]+");
    private static final Pattern REQUEST = Pattern.compile("^(小潮)?(麻烦你|麻烦|请你|请问|请|帮我|帮忙|给我|我想知道|我想问|我想)*");
    private static final Pattern OPEN = Pattern.compile("^(打开|启动|进入|切换到|前往)(一下)?(.*)$");
    private static final Pattern REVERSED = Pattern.compile("^把(.+?)(打开|启动)$");
    private static final Pattern SOFTER = Pattern.compile(
            "(把)?(音量|声音)(往|调|调到|放)?(小|低|轻)(一点点|一点|点|一些|一格)?"
            + "|(把)?(调小|调低|减小|降低|减低)(一点|点)?(音量|声音)(一点|点)?"
            + "|(调小|调低|小声)(一点|点)|小(一点|点)声|太吵了?|声音太大了?");
    private static final Pattern LOUDER = Pattern.compile(
            "(把)?(音量|声音)(往|调|调到|放)?(大|高|响)(一点点|一点|点|一些|一格)?"
            + "|(把)?(调大|调高|增大|提高|加大)(一点|点)?(音量|声音)(一点|点)?"
            + "|(调大|调高|大声)(一点|点)|大(一点|点)声|太小声了?|声音太小了?");

    static String clean(String phrase) {
        String compact = SPACING.matcher(phrase.toLowerCase(Locale.ROOT)).replaceAll("");
        return REQUEST.matcher(compact).replaceFirst("");
    }

    static boolean fragment(String query) {
        return query.codePointCount(0, query.length()) < 2 || needsTarget(query)
                || query.matches("[嗯啊哦呃唉哎]+|那个|就是|查一下|怎么样|怎么|一下");
    }

    static boolean needsTarget(String query) {
        Matcher open = OPEN.matcher(query);
        return open.matches() && open.group(3).isEmpty();
    }

    static boolean shortCommand(String query) {
        String name = destination(query);
        if (name != null) return name.length() >= 2;
        return SOFTER.matcher(query).matches() || LOUDER.matcher(query).matches()
                || query.matches("(现在)?几点(了|钟)?|.{0,10}天气(怎么样|如何|咋样)");
    }

    /** Supported navigation names and explicit app-opening requests have a destination. */
    static String destination(String query) {
        String words = query.replaceFirst("(吧|好吗|谢谢)$", "");
        if (words.matches("(回|回到|返回|返回到|切回)?(桌面|主页|首页|主界面)")) return "桌面";
        if (words.matches("设置|潮汐设置|系统设置|网络设置|声音设置|音量设置|小白文件管理器")) return words;
        Matcher open = OPEN.matcher(words);
        if (open.matches()) return open.group(3);
        Matcher reversed = REVERSED.matcher(words);
        return reversed.matches() ? reversed.group(1) : null;
    }

    static List<Device.App> matchingApps(String name, List<Device.App> apps) {
        List<Device.App> exact = new ArrayList<>();
        List<Device.App> partial = new ArrayList<>();
        if (name.isEmpty()) return exact;
        for (Device.App app : apps) {
            String label = SPACING.matcher(app.name.toLowerCase(Locale.ROOT)).replaceAll("");
            if (label.equals(name)) exact.add(app);
            else if (name.length() >= 2 && label.contains(name)) partial.add(app);
        }
        return exact.isEmpty() ? partial : exact;
    }

    Topic infer(String input) {
        String phrase = clean(input);
        if (phrase.matches("^(不要|不能|别|禁止|不用|取消|不想|先别|先不要).*")) return Topic.HELP;
        if (phrase.matches("^(为什么|谁是|什么是|介绍).*")) return Topic.KNOWLEDGE;
        if (phrase.matches(".*(天气|气温|下雨|带伞|下雪|冷不冷|热不热|冷吗|热吗|多少度).*")) return Topic.WEATHER;
        if (phrase.matches(".*(几点|时间|几号|几月|星期几|周几).*")) return Topic.TIME;
        if (phrase.matches(".*(空间|内存|容量|存储).*")) return Topic.SPACE;
        if (phrase.matches(".*(网络|无线网|ip地址|wifi).*")) return Topic.NETWORK;
        String command = phrase.replaceFirst("(吧|好吗|谢谢)$", "");
        if (SOFTER.matcher(command).matches()) return Topic.SOFTER;
        if (LOUDER.matcher(command).matches()) return Topic.LOUDER;
        if (phrase.matches("你好|你是谁|你能做什么|有什么功能|怎么用")) return Topic.HELP;
        return Topic.KNOWLEDGE;
    }
}
