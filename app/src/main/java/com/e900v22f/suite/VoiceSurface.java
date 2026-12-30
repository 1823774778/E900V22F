package com.e900v22f.suite;

import android.widget.LinearLayout;
import java.util.List;
import java.util.function.IntConsumer;

abstract class VoiceSurface extends LinearLayout {
    VoiceSurface(VoiceAssistantActivity host) { super(host); }
    abstract void mode(VoiceText.Mode mode, Dictation draft);
    abstract void prepare();
    abstract void processing();
    abstract void idle();
    abstract void listening(String label);
    abstract void level(float amplitude);
    abstract void show(String text, String hint, boolean warning);
    void answer(String text, String source, boolean hold) { show(text, source, false); }
    abstract void transcript(String text);
    abstract void suggestions(String label, List<String> names, IntConsumer select);
    abstract void permissionButton();
    void focusTalk() { requestFocus(); }
    void draft(Dictation draft, String hint, boolean warning) { throw new IllegalStateException(); }
    void preview(String text) { throw new IllegalStateException(); }
}
