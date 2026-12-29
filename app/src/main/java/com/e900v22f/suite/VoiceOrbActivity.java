package com.e900v22f.suite;

/** Private activity for trusted remote taps. No overlay permission is required. */
public final class VoiceOrbActivity extends VoiceAssistantActivity {
    @Override boolean compact() { return true; }
}
