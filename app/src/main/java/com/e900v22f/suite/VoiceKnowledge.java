package com.e900v22f.suite;

import java.io.IOException;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.format.DateTimeFormatter;
import java.util.Collections;
import java.util.Iterator;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.json.JSONArray;
import org.json.JSONObject;

/** Exact aliases and fixed categories only. Neither text nor aliases are executable. */
final class VoiceKnowledge {
    private static final String NUM = "([0-9]{1,6}|[零〇一二两三四五六七八九十百千万]{1,10})";
    private static final Pattern CALC = Pattern.compile("(?:算一算|算一下|计算一下|计算|算算)?" + NUM
            + "(加上|加|减去|减|乘以|乘|除以|[+*×÷-])" + NUM + "(?:等于几|等于多少|是多少|等于|多少)?");

    static List<VoiceFacts> say(String answer, String label) {
        return Collections.singletonList(new VoiceFacts(answer, answer, label));
    }

    private static int number(String value) {
        String digits = VoiceText.number(value);
        return digits.matches("[0-9]{1,6}") ? Integer.parseInt(digits) : -1;
    }

    static boolean canAsk(String phrase) {
        String q = VoiceCommand.normalize(phrase).replaceFirst("[?？]+$", "");
        if (q.matches("(?:请问)?怎么安装小模型")) return true;
        return q.length() >= 2 && q.length() <= 96 && !VoiceCommand.blocked(q)
                && !q.matches("^(打开|进入|启动|关闭|取消|播放|运行|音量|静音|退出|返回).*");
    }

    static List<VoiceFacts> local(String q, long now) {
        OffsetDateTime time = Instant.ofEpochSecond(now).atOffset(VoiceFacts.ZONE);
        if (q.matches("(?:现在|北京)?(?:时间|是几点了?|几点|几点了|几点钟|几点钟了|几点几分|是什么时间|是什么时候|时间是多少)"))
            return say("现在是北京时间" + time.format(DateTimeFormatter.ofPattern("H点mm分", Locale.CHINA)), "北京时间");
        if (q.matches("(?:今天|明天|后天|昨天)?是?(?:几月几号|几号|星期几|周几|几月几日|什么日期|日期|哪一天)")) {
            int delta = q.startsWith("明天") ? 1 : q.startsWith("后天") ? 2 : q.startsWith("昨天") ? -1 : 0;
            return say(new String[]{"昨天","今天","明天","后天"}[delta+1] + "是" + time.plusDays(delta)
                    .format(DateTimeFormatter.ofPattern("yyyy年M月d日，EEEE", Locale.CHINA)), "北京时间");
        }
        Matcher m = CALC.matcher(q);
        if (!m.matches()) return null;
        int a = number(m.group(1)), b = number(m.group(3));
        if (a < 0 || b < 0) return null;
        BigDecimal x = BigDecimal.valueOf(a), y = BigDecimal.valueOf(b), z;
        String label = "结果是";
        switch (m.group(2).charAt(0)) {
            case '加': case '+': z = x.add(y); break;
            case '减': case '-': z = x.subtract(y); break;
            case '乘': case '*': case '×': z = x.multiply(y); break;
            default:
                if (b == 0) return say("除数不能为零。","本机计算");
                z = x.divide(y,6,RoundingMode.HALF_UP);
                if (z.multiply(y).compareTo(x) != 0) label = "结果约为";
        }
        return say(label + z.stripTrailingZeros().toPlainString().replace("-","负"),"本机计算");
    }

    static List<VoiceFacts> find(JSONObject cards, String question, long now, String origin) throws Exception {
        String q = question.replaceFirst("^(?:今天的|每日|今日|今天)?(?:讲讲|讲|来|读|背|念|学|分享|推荐|朗诵|说)?(?:一个|一条|一首|首|个|点)?", "")
                .replaceFirst("^(?:每日|今日|今天的)", "");
        if (q.matches("小知识|冷知识|科普|知识|百科知识|百科小知识")) q = "百科";
        if (q.matches("生活小窍门|生活小妙招|生活小技巧|生活窍门")) q = "生活技巧";
        if (q.matches("诗|唐诗")) q = "古诗";
        for (Iterator<String> it = cards.keys(); it.hasNext();) {
            String category = it.next();
            if (!category.matches("百科|成语|古诗|生活技巧|盒子帮助")) continue;
            JSONArray rows = cards.getJSONArray(category);
            int daily = (int)Math.floorMod(Instant.ofEpochSecond(now).atOffset(VoiceFacts.ZONE).toLocalDate().toEpochDay(), (long)rows.length());
            for (int i=0; i<rows.length(); i++) {
                JSONArray entry = rows.getJSONArray(i);
                boolean matched = q.equals(category) && i == daily;
                for (String alias : entry.getString(0).split("\\|")) {
                    if (q.equals(alias)) matched = true;
                    if ("成语".equals(category) || "古诗".equals(category))
                        matched |= q.replaceFirst("^(?:什么是|解释一下|解释|成语|古诗)", "")
                                .replaceFirst("(?:的意思是什么|什么意思|是什么意思|怎么解释)$", "").equals(alias);
                }
                if (matched) {
                    String text = entry.getString(1);
                    if (text.length() > 72 || text.isEmpty() || text.matches("(?s).*[<>\\p{Cntrl}].*")) throw new IOException();
                    return say(text, category + "  ·  " + origin);
                }
            }
        }
        return null;
    }
}
