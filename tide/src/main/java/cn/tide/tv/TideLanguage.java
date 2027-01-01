package cn.tide.tv;

import java.util.EnumMap;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;

/** Intent-conditioned character language models with interpolated trigram backoff. */
final class TideLanguage {
    enum Topic {
        TIME("现在几点了 今天几号 今天星期几 现在时间 报一下时间 几点钟了 现在是几月几日"),
        SPACE("还剩多少空间 剩余存储空间 查看内存 还有多少容量 盒子空间够吗 存储还有多少"),
        NETWORK("检查网络 网络连接正常吗 当前网络 无线网连上了吗 查看网络地址 我的网络状态 ip地址"),
        LOUDER("大点声 音量调高一点 声音大一点 太小声了 调大音量 增大声音 提高音量"),
        SOFTER("小点声 音量调低一点 声音小一点 太吵了 降低声音 调小音量 减小音量"),
        WEATHER("明天会下雨吗 今天的天气 后天气温多少 天气怎么样 明天冷吗 今天要带伞吗 天气预报 今天热不热"),
        HELP("你好 你是谁 你能做什么 你叫什么名字 你好小潮 有什么功能 怎么用"),
        KNOWLEDGE("什么是 为什么 怎么形成的 有多高 谁发明了 是什么 谁是 告诉我 百科介绍 查一查 如何理解");

        final String examples;
        Topic(String examples) { this.examples = examples; }
    }

    private final Map<Topic, Counts> languages = new EnumMap<>(Topic.class);
    private final Counts all = new Counts();

    TideLanguage() {
        for (Topic topic : Topic.values()) {
            Counts table = new Counts();
            languages.put(topic, table);
            for (String example : topic.examples.split(" ")) {
                table.learn(example);
                all.learn(example);
            }
        }
    }

    private static final class Counts {
        final Map<String, Integer> frequencies = new HashMap<>();
        int count(String key) { return frequencies.getOrDefault(key, 0); }

        void learn(String phrase) {
            String sample = "^^" + phrase + "$";
            for (int end = 3; end <= sample.length(); end++) {
                for (int order = 0; order <= 3; order++) {
                    String gram = sample.substring(end - order, end);
                    frequencies.put(gram, count(gram) + 1);
                }
            }
        }

        double score(String phrase, Counts background) {
            String sample = "^^" + phrase + "$";
            double total = 0;
            for (int end = 3; end <= sample.length(); end++) {
                String one = sample.substring(end - 1, end);
                double prior = (background.count(one) + 0.1) / (background.count("") + 256);
                double probability = (count(one) + 30 * prior) / (count("") + 30);
                for (int order = 2; order <= 3; order++) {
                    String context = sample.substring(end - order, end - 1);
                    // Sentence beginnings have no standalone prefix observations.
                    int seen = context.endsWith("^") ? count("$") : count(context);
                    probability = (count(context + one) + 3 * probability) / (seen + 3);
                }
                total += Math.log(probability / prior);
            }
            return total;
        }
    }

    static String clean(String phrase) {
        return phrase.toLowerCase(Locale.ROOT).replaceAll("[\\s，。？！、,.!?]+", "")
                .replaceFirst("^(小潮)?(麻烦你|请你|请|帮我|给我)?", "");
    }

    Topic infer(String input) {
        String phrase = clean(input);
        if (phrase.matches("^(不要|不能|别|禁止|不用|取消|不想).*")) return Topic.HELP;
        if (phrase.matches(".*(天气|气温|下雨|带伞|下雪|冷不冷|热不热|多少度).*")) return Topic.WEATHER;
        if (phrase.matches("^(为什么|谁是|什么是|介绍|查一查).*")) return Topic.KNOWLEDGE;
        Topic best = Topic.KNOWLEDGE;
        double bestScore = 2.4;
        for (Topic t : Topic.values()) {
            double score = languages.get(t).score(phrase, all);
            if (score > bestScore) {
                best = t;
                bestScore = score;
            }
        }
        return best;
    }
}
