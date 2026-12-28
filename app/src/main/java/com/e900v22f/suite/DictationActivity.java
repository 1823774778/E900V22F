package com.e900v22f.suite;

/** Always starts empty. No command mode, caller-provided text, callbacks or automatic recording. */
public final class DictationActivity extends VoiceAssistantActivity {
    @Override boolean dictationOnly() { return true; }
}
