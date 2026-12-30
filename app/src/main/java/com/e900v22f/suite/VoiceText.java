package com.e900v22f.suite;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Offline decoder output. Only CONTROL's full, original transcript may dispatch a command. */
final class VoiceText {
    enum Mode {
        CONTROL("控制盒子", "试试“今天天气怎么样”或“最近的新闻是什么”"),
        MIXED("混合听写", "例如“北京 A B C 一二三”，也可以切换模式分段说"),
        CHINESE("中文", "按原话输入中文，保留中文数字"),
        SPELL("字母拼读", "逐个读英文字母和英文数字，O 读 oh，0 读 zero"),
        DIGITS("数字", "用中文逐位读，零零七写作 007，也支持小数和 IP 地址");
        final String label, guide;
        Mode(String label, String guide) { this.label = label; this.guide = guide; }
    }

    static final String NUMBER_GRAMMAR = "[\"幺\",\"零\",\"一\",\"二\",\"两\",\"三\",\"四\",\"五\",\"六\",\"七\",\"八\",\"九\",\"十\",\"百\",\"千\",\"万\",\"点\",\"[unk]\"]";
    static final String AUDIO_GRAMMAR = "[\"取消 静音\",\"关闭 静音\",\"解除 静音\",\"恢复 声音\",\"打开 静音\",\"不要\",\"别\",\"不\",\"[unk]\"]";
    private static final List<String> NUMBERS = Arrays.asList("zero", "one", "two", "three", "four", "five", "six", "seven", "eight", "nine");
    private static final String DIGITS = "零一二三四五六七八九";
    private static final Pattern SEQUENCE = Pattern.compile("[零〇幺一二两三四五六七八九0-9]+(?:点[零〇幺一二两三四五六七八九0-9]+)*");
    private VoiceText() {}

    static final class Result {
        final String text, alternative;
        final boolean interrupted;
        Result(String text, String alternative) { this(text, alternative, false); }
        Result(String text, String alternative, boolean interrupted) {
            this.interrupted = interrupted;
            this.text = text;
            this.alternative = text.equals(alternative) ? "" : alternative;
        }
    }

    static String compact(String raw) { return raw.replaceAll("[\\s　]+", ""); }

    private static String symbol(String word) {
        String token = word.toLowerCase(Locale.ROOT);
        if (token.matches("[a-z0-9]")) return token.toUpperCase(Locale.ROOT);
        if (token.equals("oh")) return "O";
        if (token.equals("zee") || token.equals("zed")) return "Z";
        int index = NUMBERS.indexOf(token);
        return index < 0 ? "" : String.valueOf(index);
    }

    static String spell(String raw) {
        StringBuilder output = new StringBuilder();
        boolean twice = false;
        for (String word : raw.trim().split("\\s+")) {
            if (word.equals("double") && !twice) { twice = true; continue; }
            String code = symbol(word);
            if (code.isEmpty()) return ""; // Never drop an unrecognized part of an identifier.
            if (twice) output.append(code);
            twice = false;
            output.append(code);
        }
        return twice ? "" : output.toString();
    }

    private static String integer(String s) {
        StringBuilder digits = new StringBuilder();
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            int d = DIGITS.indexOf(c);
            digits.append(d >= 0 ? (char)('0' + d) : c);
        }
        if (digits.toString().matches("[0-9]+")) return digits.toString();
        int high = 0, sum = 0, last = 10000, pending = -1;
        boolean zero = false;
        for (int i = 0; i < digits.length(); i++) {
            char c = digits.charAt(i);
            if (c == '0') {
                if (i == 0 || zero || pending != -1 || i == digits.length() - 1) return "";
                zero = true;
            } else if (c >= '1' && c <= '9') {
                if (pending != -1) return "";
                pending = c - '0';
            } else if (c == '万') {
                if (high != 0 || (pending < 0 && sum == 0) || (zero && pending < 0)) return "";
                high = (sum + Math.max(0, pending)) * 10000;
                sum = 0; last = 10000; pending = -1; zero = false;
            } else {
                int unit = c == '十' ? 10 : c == '百' ? 100 : c == '千' ? 1000 : 0;
                if (unit == 0 || unit >= last) return "";
                if (pending < 0 && unit == 10 && sum == 0 && !zero) pending = 1;
                if (pending < 0) return "";
                sum += pending * unit;
                last = unit; pending = -1; zero = false;
            }
        }
        if (pending >= 0 && !zero && last > 10 && sum + high > 0) return "";
        return String.valueOf(high + sum + Math.max(0, pending));
    }

    static String number(String raw) {
        String s = compact(raw).replace('〇', '零').replace('幺', '一').replace('两', '二').replace('点', '.');
        StringBuilder output = new StringBuilder();
        for (String part : s.split("\\.", -1)) {
            if (part.isEmpty() || (output.length() > 0 && part.matches(".*[十百千万].*"))) return "";
            String value = integer(part);
            if (value.isEmpty()) return "";
            if (output.length() > 0) output.append('.');
            output.append(value);
        }
        return output.toString();
    }

    static String codes(String text) {
        Matcher runs = SEQUENCE.matcher(text);
        StringBuffer out = new StringBuffer();
        while (runs.find()) {
            String run = runs.group();
            boolean adjacent = (runs.start() > 0 && asciiLetter(text.charAt(runs.start() - 1)))
                    || (runs.end() < text.length() && asciiLetter(text.charAt(runs.end())));
            if (adjacent || run.length() >= 2 || run.length() == text.length()) runs.appendReplacement(out, number(run));
        }
        return runs.appendTail(out).toString();
    }

    private static boolean asciiLetter(char c) { return c >= 'a' && c <= 'z' || c >= 'A' && c <= 'Z'; }

    static String format(Mode mode, String raw) {
        if (mode == Mode.SPELL) return spell(raw);
        if (mode == Mode.DIGITS) return number(raw);
        if (mode == Mode.CONTROL && raw.contains("[unk]")) return "";
        return compact(raw.replace("[unk]", ""));
    }

    private static final class Word {
        final String token;
        final double start, end, confidence;
        Word(JSONObject json) throws JSONException {
            this(json.getString("word"), json.getDouble("start"), json.getDouble("end"), json.optDouble("conf", 0));
        }
        Word(String token, double start, double end, double confidence) {
            this.token = token;
            this.start = start;
            this.end = end;
            this.confidence = confidence;
        }
        double middle() { return (start + end) / 2; }
    }

    private static List<Word> words(JSONObject json) throws JSONException {
        List<Word> result = new ArrayList<>();
        JSONArray items = json.optJSONArray("result");
        if (items != null) for (int i = 0; i < items.length(); i++) {
            Word word = new Word(items.getJSONObject(i));
            if (word.start >= 0 && word.end > word.start) result.add(word);
        }
        return result;
    }

    private static boolean protectedChinese(Word w) {
        return !w.token.equals("[unk]") && w.token.length() >= 2 && (w.confidence >= .90 || SEQUENCE.matcher(w.token).matches());
    }

    /** Skip spelling when the first pass found only reliable Chinese phrases or a complete number. */
    static boolean needsSpelling(JSONObject primary) throws JSONException {
        if (!number(primary.optString("text")).isEmpty()) return false;
        List<Word> cn = words(primary);
        for (Word w : cn) if (!protectedChinese(w)) return true;
        return cn.isEmpty();
    }

    // Protect a sequence of individual digit words just as we protect a compound word.
    private static List<Word> joinDigits(List<Word> input) {
        List<Word> result = new ArrayList<>();
        for (int i = 0; i < input.size();) {
            Word w = input.get(i++);
            if (SEQUENCE.matcher(w.token).matches()) {
                while (i < input.size() && SEQUENCE.matcher(input.get(i).token).matches()) {
                    Word next = input.get(i++);
                    w = new Word(w.token + next.token, w.start, next.end, Math.min(w.confidence, next.confidence));
                }
            }
            result.add(w);
        }
        return result;
    }

    /** Both decoders see identical samples. Preserve confident Chinese phrases and replace
     * uncertain spans only when several adjacent spelling tokens agree in time. */
    private static String merge(List<Word> cn, List<Word> en) {
        StringBuilder out = new StringBuilder();
        int next = 0;
        for (int i = 0; i < en.size();) {
            int first = i;
            double score = 0;
            StringBuilder run = new StringBuilder();
            while (i < en.size()) {
                Word e = en.get(i);
                String code = symbol(e.token);
                if (code.isEmpty() || e.confidence < .34 || (i > first && e.start - en.get(i - 1).end > .45)) break;
                boolean protectedWord = false;
                for (Word w : cn) if (w.start <= e.middle() && e.middle() < w.end && protectedChinese(w)) {
                    protectedWord = true; break;
                }
                if (protectedWord) break;
                score += e.confidence;
                run.append(code);
                i++;
            }
            if (i == first) { i++; continue; }
            if (run.length() < 2 || score / run.length() < .69) continue;
            double start = en.get(first).start, end = en.get(i - 1).end;
            int left = next;
            while (left < cn.size() && cn.get(left).middle() < start) left++;
            int right = left;
            boolean uncertain = false, keep = false;
            while (right < cn.size() && cn.get(right).middle() < end) {
                Word w = cn.get(right++);
                keep |= protectedChinese(w);
                uncertain |= w.token.equals("[unk]") || w.confidence < .8;
            }
            if (keep || (!uncertain && right > left)) continue;
            while (next < left) out.append(cn.get(next++).token);
            out.append(run);
            next = right;
        }
        while (next < cn.size()) out.append(cn.get(next++).token);
        return out.toString().replace("[unk]", "");
    }

    /** A short uncertain interval between a Chinese label and an identifier, e.g. 订单号 AB 1234.
     * A separate spelling pass can recover initials masked by the surrounding Mandarin speech. */
    static final class Initials {
        final double start, end;
        final String prefix, digits;
        Initials(double start, double end, String prefix, String digits) {
            this.start = start;
            this.end = end;
            this.prefix = prefix;
            this.digits = digits;
        }

        Result refine(Result first, JSONObject letters) throws JSONException {
            String code = spell(letters.optString("text"));
            if (!code.matches("[A-Z]{2,12}")) return first;
            List<Word> parts = words(letters);
            double confidence = 0;
            for (Word w : parts) confidence += w.confidence;
            if (parts.isEmpty() || confidence / parts.size() < .82) return first;
            return new Result(prefix + code + digits, first.text);
        }
    }

    static Initials initials(JSONObject primary, Result first) throws JSONException {
        if (first.text.matches(".*[a-zA-Z].*") || first.text.isEmpty()) return null;
        List<Word> cn = joinDigits(words(primary));
        if (cn.size() < 3) return null;
        int tail = cn.size() - 1;
        Word suffix = cn.get(tail);
        if (!SEQUENCE.matcher(suffix.token).matches() || suffix.token.length() < 2 || suffix.confidence < .60) return null;
        int label = tail - 1;
        boolean uncertain = false;
        while (label >= 0 && !protectedChinese(cn.get(label))) {
            uncertain |= cn.get(label).confidence < .85;
            label--;
        }
        if (!uncertain || label < 0) return null;
        StringBuilder prefix = new StringBuilder();
        for (int i = 0; i <= label; i++) prefix.append(cn.get(i).token);
        double start = cn.get(label).end, end = suffix.start;
        if (end - start < .30 || end - start > 3 || prefix.indexOf("[unk]") >= 0) return null;
        return new Initials(start, end, prefix.toString(), number(suffix.token));
    }

    static boolean likelyNumber(String raw) {
        if (raw.length() < 3 || SEQUENCE.matcher(raw).matches()) return false;
        int count = 0;
        Matcher matcher = SEQUENCE.matcher(raw);
        while (matcher.find()) count += matcher.group().length();
        return count >= 3 && count * 2 >= raw.length();
    }

    static boolean retryAudio(String text) {
        return text.matches("(?:取消|解除|恢复|关闭).{1,4}") && VoiceCommand.parse(text).action == VoiceCommand.Action.UNKNOWN;
    }

    static Result result(Mode mode, JSONObject primary, JSONObject other) throws JSONException {
        String raw = primary.optString("text");
        String original = format(mode, raw);
        if (mode == Mode.DIGITS || mode == Mode.SPELL || mode == Mode.CHINESE) return new Result(original, "");
        if (mode == Mode.CONTROL && (original.isEmpty() || VoiceCommand.blocked(original))) return new Result(original, "");
        if (mode == Mode.MIXED) {
            String numeric = number(original);
            if (!numeric.isEmpty()) return new Result(numeric, original);
        }
        if (other == null) return new Result(mode == Mode.MIXED ? codes(original) : original, mode == Mode.MIXED ? original : "");
        if (mode == Mode.CONTROL && retryAudio(original)) {
            String retry = compact(other.optString("text"));
            return new Result(original, VoiceCommand.parse(retry).action == VoiceCommand.Action.UNMUTE ? retry : "");
        }
        List<Word> cn = joinDigits(words(primary)), en = words(other);
        String spelling = spell(other.optString("text"));
        if (mode == Mode.MIXED && spelling.length() >= 4 && !en.isEmpty()) {
            double score = 0;
            int reliable = 0;
            for (Word w : en) score += w.confidence;
            for (Word w : cn) if (protectedChinese(w)) reliable += w.token.length();
            // Long, uninterrupted spelling with no reliable Chinese clause, e.g. ABC one two three.
            if (score / en.size() > .93 && reliable * 2 < original.length()
                    && !SEQUENCE.matcher(original).find()) return new Result(spelling, original);
        }
        String merged = codes(merge(cn, en));
        if (merged.isEmpty()) merged = codes(original);
        return mode == Mode.CONTROL ? new Result(original, merged) : new Result(merged, original);
    }
}
