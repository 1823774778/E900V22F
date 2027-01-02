package cn.tide.tv;

import java.util.Arrays;

/** One bounded utterance. The capture thread never waits for the recognizer. */
final class SpeechBuffer {
    static final int RATE = 16000;
    static final int SECONDS = 12;
    static final int FRAME = RATE / 50;
    private final short[] audio = new short[RATE * SECONDS];
    private int written, consumed;
    private volatile boolean ended;
    private String error = "";

    boolean ended() { return ended; }

    synchronized void append(short[] samples, int length) {
        if (ended) return;
        int count = Math.min(length, audio.length - written);
        System.arraycopy(samples, 0, audio, written, count);
        written += count;
        if (written == audio.length) ended = true;
        notifyAll();
    }

    synchronized boolean caughtUp() { return written - consumed < FRAME * 2; }

    // Ordinarily feed 20 ms at a time. Catch up in larger blocks after a cold start.
    synchronized int read(short[] output) throws InterruptedException {
        while (!ended && written - consumed < FRAME) wait();
        int count = Math.min(output.length, written - consumed);
        System.arraycopy(audio, consumed, output, 0, count);
        Arrays.fill(audio, consumed, consumed + count, (short) 0);
        consumed += count;
        return count;
    }

    synchronized void finish() {
        ended = true;
        notifyAll();
    }

    synchronized void fail(String reason) {
        if (ended) return;
        error = reason;
        discard();
    }

    synchronized String error() { return error; }

    synchronized void discard() {
        Arrays.fill(audio, consumed, written, (short) 0);
        consumed = written;
        finish();
    }
}
