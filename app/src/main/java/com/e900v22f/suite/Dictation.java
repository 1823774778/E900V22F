package com.e900v22f.suite;

import java.util.ArrayDeque;
import java.util.Locale;

/** An in-memory draft shared by the dictation modes. Never persisted or executed. */
final class Dictation {
    private static final int LIMIT = 4096;
    private final ArrayDeque<String> history = new ArrayDeque<>();
    private String text = "";
    private String previous, alternate;
    private boolean lower;

    String text() { return text; }
    boolean lower() { return lower; }
    void toggleCase() { lower = !lower; }
    String alternative() { return alternate == null ? "" : alternate; }
    boolean hasUndo() { return !history.isEmpty(); }
    private String letters(String value) { return lower ? value.toLowerCase(Locale.ROOT) : value.toUpperCase(Locale.ROOT); }
    private boolean change(String replacement) {
        if (replacement.length() > LIMIT || replacement.equals(text)) return false;
        if (history.size() >= 32) history.removeFirst();
        history.addLast(text);
        text = replacement;
        previous = alternate = null;
        return true;
    }
    boolean append(VoiceText.Result result) {
        String before = text;
        if (!change(before + letters(result.text))) return false;
        if (!result.alternative.isEmpty() && before.length() + result.alternative.length() <= LIMIT) {
            previous = before;
            alternate = letters(result.alternative);
        }
        return true;
    }
    void swap() {
        if (previous == null) return;
        String current = text.substring(previous.length());
        text = previous + alternate;
        alternate = current;
    }
    void undo() {
        if (!history.isEmpty()) text = history.removeLast();
        previous = alternate = null;
    }
    void delete() {
        if (!text.isEmpty()) change(text.substring(0, text.offsetByCodePoints(text.length(), -1)));
    }
    void clear() { change(""); }
}
