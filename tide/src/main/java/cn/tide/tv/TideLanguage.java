package cn.tide.tv;

import java.util.Locale;

/** Device commands never depend on a downloaded language model. */
final class TideLanguage {
    enum Topic { TIME, SPACE, NETWORK, LOUDER, SOFTER, WEATHER, HELP, KNOWLEDGE }

    static String clean(String phrase) {
        return phrase.toLowerCase(Locale.ROOT).replaceAll("[\\s，。？！、,.!?]+", "")
                .replaceFirst("^(小潮)?(麻烦你|请你|请|帮我|给我)?", "");
    }

    Topic infer(String input) {
        String phrase = clean(input);
        if (phrase.matches("^(不要|不能|别|禁止|不用|取消|不想).*")) return Topic.HELP;
        if (phrase.matches(".*(天气|气温|下雨|带伞|下雪|冷不冷|热不热|多少度).*")) return Topic.WEATHER;
        if (phrase.matches("^(为什么|谁是|什么是|介绍|查一查).*")) return Topic.KNOWLEDGE;
        if (phrase.matches(".*(几点|时间|几号|几月|星期几|周几).*")) return Topic.TIME;
        if (phrase.matches(".*(空间|内存|容量|存储).*")) return Topic.SPACE;
        if (phrase.matches(".*(网络|无线网|ip地址|wifi).*")) return Topic.NETWORK;
        if (phrase.matches(".*(小点声|调小音量|减小音量|太吵|降低声音|声音小|音量调低).*")) return Topic.SOFTER;
        if (phrase.matches(".*(大点声|调大音量|提高音量|太小声|增大声音|声音大|音量调高).*")) return Topic.LOUDER;
        if (phrase.matches("你好|你是谁|你能做什么|有什么功能|怎么用")) return Topic.HELP;
        return Topic.KNOWLEDGE;
    }
}
