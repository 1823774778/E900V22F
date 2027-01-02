package cn.tide.tv;

/** A partial result can change the silence window. It can never execute a command. */
final class SpeechEndpoint {
    static final float NORMAL = .50f;
    private static final float COMMAND = .30f;
    private static final float WAIT_FOR_NAME = .90f;
    private static final int STABLE_SAMPLES = SpeechBuffer.RATE * 160 / 1000;
    private String previous = "";
    private int stableSince;
    private boolean command, needsTarget;
    private float delay = NORMAL;
    private int quietSamples;
    private boolean heardAudio;

    // Check the captured samples, not wall time. A busy CPU must never look like
    // silence. Limit early finalization to a stable, complete short command.
    void audio(short[] pcm, int count) {
        for (int i = 0; i < count; i++) {
            int amplitude = Math.abs((int) pcm[i]);
            if (amplitude >= 500) heardAudio = true;
            if (amplitude > 180) quietSamples = 0;
            else quietSamples++;
        }
    }

    boolean canFinalize() {
        return heardAudio && delay == COMMAND && quietSamples >= SpeechBuffer.RATE * 360 / 1000;
    }

    float delay() { return delay; }

    boolean update(String partial, int samples) {
        if (!partial.equals(previous)) {
            previous = partial;
            stableSince = samples;
            String query = TideLanguage.clean(partial);
            needsTarget = TideLanguage.needsTarget(query);
            command = TideLanguage.shortCommand(query);
        }
        float next = NORMAL;
        if (needsTarget) next = WAIT_FOR_NAME;
        else if (command && samples - stableSince >= STABLE_SAMPLES) next = COMMAND;
        if (next == delay) return false;
        delay = next;
        return true;
    }
}
