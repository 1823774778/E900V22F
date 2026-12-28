package com.e900v22f.suite;

import org.json.JSONArray;
import org.json.JSONObject;

import static com.e900v22f.suite.VoiceText.Mode.*;
import static com.e900v22f.suite.VoiceAppMatch.*;

/** Host tests use the exact Vosk JSON structure. Times are relative to a single PCM buffer. */
final class VoiceTextTest {
    private static int checks;
    private static void expect(Object expected, Object actual) {
        if (!expected.equals(actual)) throw new AssertionError("expected " + expected + " got " + actual);
        checks++;
    }
    private static JSONObject words(String spec) {
        StringBuilder text = new StringBuilder();
        JSONArray result = new JSONArray();
        for (String w : spec.split(" ")) {
            String[] fields = w.split(":");
            if (text.length() != 0) text.append(' ');
            text.append(fields[0]);
            result.put(new JSONObject().put("word", fields[0]).put("start", Double.valueOf(fields[1]))
                    .put("end", Double.valueOf(fields[2])).put("conf", Double.valueOf(fields[3])));
        }
        return new JSONObject().put("text", text).put("result", result);
    }
    public static void main(String[] args) throws Exception {
        expect(18, new JSONArray(VoiceText.NUMBER_GRAMMAR).length());
        for (char c = 'a'; c <= 'z'; c++) expect(String.valueOf(Character.toUpperCase(c)), VoiceText.spell(String.valueOf(c)));
        expect("XYZ", VoiceText.spell("x y zee"));
        expect("ZZ", VoiceText.spell("double zed"));
        expect("OO0", VoiceText.spell("o oh zero"));
        expect("E900V22F", VoiceText.spell("e nine zero zero v two two f"));
        expect("0123456789", VoiceText.spell("zero one two three four five six seven eight nine"));
        expect("", VoiceText.spell("x [unk] z"));
        expect("", VoiceText.spell("x double"));
        expect("", VoiceText.spell(""));
        expect("", VoiceText.spell("xyz"));
        expect("00123456789", VoiceText.number("零〇 幺 两 三四五六七八九"));
        expect("1203", VoiceText.number("一千二百零三"));
        expect("12345", VoiceText.number("一万二千三百四十五"));
        expect("10000", VoiceText.number("一万"));
        expect("14", VoiceText.number("十四"));
        expect("0.006", VoiceText.number("零点零零六"));
        expect("192.168.0.1", VoiceText.number("幺九二点一六八点零点一"));
        expect("007", VoiceText.number("零 零 7"));
        for (String bad : new String[]{"", "[unk]二", "两百百", "十十", "一百二", "一百零", "三点点五", ".5", "三万万", "三点十"}) {
            expect("", VoiceText.number(bad));
        }
        expect("看一部电影", VoiceText.codes("看一部电影"));
        expect("北京ABC123", VoiceText.codes("北京ABC一二三"));
        expect("E900V22F", VoiceText.codes("E九零零V二二F"));
        expect("A1B2", VoiceText.codes("A一B二"));
        expect("一二三", VoiceText.format(CHINESE, "一 二 三"));
        expect("", VoiceText.format(CONTROL, "不要 [unk] 静音"));
        expect("", VoiceText.format(CONTROL, "打开 [unk] 设置"));
        expect("打开系统更新", VoiceText.format(CHINESE, "打开 系统 更新"));
        expect(true, VoiceText.likelyNumber("令一二三四五六七八角"));
        expect(false, VoiceText.likelyNumber("第三集"));
        JSONObject cn = words("北京:0.3:0.75:1 为:0.75:1.02:0.98 必须:1.02:1.44:0.53 一二三:1.45:2.16:1");
        JSONObject en = words("eight:0.37:0.57:.54 u:.57:.78:.85 a:.81:1.02:1 b:1.02:1.20:1 c:1.2:1.51:.94 e:1.51:1.65:.44 r:1.65:1.83:1 zed:1.83:2.16:1");
        expect(false, VoiceText.needsSpelling(words("打开:0:.4:1 新闻联播:.4:1:1")));
        expect(false, VoiceText.needsSpelling(words("十二:0:.5:.44")));
        expect(true, VoiceText.needsSpelling(cn));
        expect("12", VoiceText.result(MIXED, words("十二:0:.5:.44"), words("g:0:.2:1 r:.2:.5:1")).text);
        JSONObject separate = words("房间:0:.4:1 号:.4:.6:1 为:.6:.8:.95 一:.8:1:.85 零:1:1.2:.64 三:1.2:1.5:.67");
        expect("房间号为103", VoiceText.result(MIXED, separate, words("u:.8:1.1:.8 z:1.1:1.5:1")).text);
        JSONObject order = words("订单号:.3:.99:1 比:1.2:1.41:.83 一二三四:1.41:2.37:1");
        VoiceText.Result initial = VoiceText.result(MIXED, order, null);
        VoiceText.Initials span = VoiceText.initials(order, initial);
        expect(.99, span.start);
        expect(1.41, span.end);
        expect("订单号AB1234", span.refine(initial, words("a:.2:.4:.98 b:.4:.62:.93")).text);
        expect("订单号比1234", span.refine(initial, words("a:.2:.4:.5 b:.4:.62:.6")).text);
        expect("订单号比1234", span.refine(initial, words("a:.2:.4:.99 [unk]:.4:.62:1")).text);
        expect(true, VoiceText.initials(separate, VoiceText.result(MIXED, separate, null)) == null);
        VoiceText.Result mixed = VoiceText.result(MIXED, cn, en);
        expect(true, VoiceText.initials(cn, mixed) == null);
        expect(false, mixed.interrupted);
        expect(true, new VoiceText.Result("打开设置", "", true).interrupted);
        expect("北京ABC123", mixed.text);
        expect("北京为必须一二三", mixed.alternative);
        expect("北京为必须一二三", VoiceText.result(CHINESE, cn, en).text);
        expect("北京为必须一二三", VoiceText.result(CONTROL, cn, en).text);
        expect("22", VoiceText.result(MIXED, words("二:0:.3:.7 二:.3:.6:.8"), words("r:0:.3:.91 r:.3:.6:1")).text);
        expect("中文", VoiceText.result(MIXED, words("中文:0:1:1"), words("g:0:.4:.8 one:.4:1:.95")).text);
        expect("新闻联播", VoiceText.result(MIXED, words("新闻联播:0:1:1"), words("c:0:.3:1 one:.3:.6:1 m:.6:.8:1 four:.8:1:1")).text);
        expect("", VoiceText.result(MIXED, new JSONObject(), new JSONObject()).text);
        expect("", VoiceText.result(CONTROL, words("不要:0:.5:1 打开:.5:1:1"), en).alternative);
        VoiceText.Result retry = VoiceText.result(CONTROL, words("取消:0:.5:1 请请缨:.5:1:.4"), words("取消:0:.5:1 静音:.5:1:1"));
        expect("取消请请缨", retry.text);
        expect("取消静音", retry.alternative);
        expect(EXACT, score("Net flix", "Netflix"));
        expect(ALIAS, score("B站", "哔哩哔哩"));
        expect(ALIAS, score("爱奇艺", "银河奇异果"));
        expect(ALIAS, score("奈飞", "Netflix"));
        expect(ALIAS, score("CCTV五", "CCTV5"));
        expect(PARTIAL, score("腾讯视频", "腾讯视频TV版"));
        expect(NONE, score("视频", "播放器"));
        expect(NONE, score("电", "电视"));
        Dictation d = new Dictation();
        expect(true, d.append(mixed));
        d.swap(); expect("北京为必须一二三", d.text());
        d.swap(); expect("北京ABC123", d.text());
        d.toggleCase();
        expect(true, d.append(new VoiceText.Result("XY007", "")));
        expect("北京ABC123xy007", d.text());
        d.delete(); expect("北京ABC123xy00", d.text());
        d.undo(); d.undo(); expect("北京ABC123", d.text());
        d.clear(); expect("", d.text());
        d.undo(); expect("北京ABC123", d.text());
        expect(false, d.append(new VoiceText.Result(new String(new char[4096]), "")));
        d.clear();
        d.append(new VoiceText.Result("打开系统更新", ""));
        expect("打开系统更新", d.text());
        d.append(new VoiceText.Result("𠀀", ""));
        d.delete(); expect("打开系统更新", d.text());
        System.out.println("Offline transcription, application matching and editing checks passed: " + checks);
    }
}
