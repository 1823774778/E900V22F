package com.e900v22f.suite;

import java.util.Arrays;
import java.util.function.LongSupplier;

/** All microphone sources deliver 16 kHz mono. One utterance may use only one source. */
final class VoiceSignal {
    static final int RATE = 16000, BLOCK = 320;
    private static final int FIRST_AUDIO_MS = 2200, STALL_MS = 1650;

    interface Source extends AutoCloseable {
        boolean open();
        String label();
        // Up to 20 ms of PCM, 0 while waiting (bounded poll), -1 on disconnect.
        int read(short[] pcm);
        boolean damaged();
        @Override void close();
    }

    interface Sink {
        boolean stopped();
        boolean finished();
        boolean hasAudio();
        void listening(String label);
        void append(short[] pcm, int count);
        void level(float value);
        void interrupted();
    }

    private VoiceSignal() {}

    static boolean receive(Source source, Sink sink, int seconds, boolean control, LongSupplier now) {
        short[] block = new short[BLOCK];
        int count = 0, voiced = 0, quiet = 0;
        int endpoint = control ? RATE * 11 / 25 : RATE * 3 / 2;
        try (Source mic = source) {
            if (sink.stopped() || !mic.open() || sink.stopped()) return false;
            long start = now.getAsLong(), last = start, meter = start - 50;
            sink.listening(mic.label());
            while (!sink.stopped() && count < seconds * RATE) {
                int n = mic.read(block);
                long time = now.getAsLong();
                if (sink.stopped()) break;
                if (n < 0 || n > BLOCK || time - start >= seconds * 1000L
                        || (n == 0 && time - last >= STALL_MS)) break;
                if (count == 0 && time - start >= FIRST_AUDIO_MS) break;
                if (n == 0) continue;
                last = time;
                double power = 0;
                for (int i = 0; i < n; i++) power += (double) block[i] * block[i];
                // Inactive TV inputs can return an endless stream of digital silence.
                if (count == 0 && power == 0) continue;
                if (count == 0) sink.append(new short[RATE / 5], RATE / 5);
                double rms = Math.sqrt(power / n);
                if (time - meter >= 50) {
                    sink.level((float) Math.min(1, Math.log1p(rms / 80) / 4.5));
                    meter = time;
                }
                sink.append(block, n);
                count += n;
                if (rms > 110) { voiced += n; quiet = 0; }
                else quiet += n;
                if (voiced >= RATE / 10 && quiet >= endpoint) break;
            }
            if (count == 0) return false;
            // Require confirmation for incomplete commands, including losses before a normal endpoint.
            if (mic.damaged() || (!sink.finished() && (voiced < RATE / 10 || quiet < endpoint))) sink.interrupted();
            return true;
        } finally {
            Arrays.fill(block, (short) 0);
        }
    }

    /** Convert narrowband PCM from a Bluetooth headset to the recognizer's rate. */
    static int expand8k(short[] input, int n, short[] output) {
        for (int i = 0; i < n; i++) {
            output[2 * i] = input[i];
            output[2 * i + 1] = i + 1 == n ? input[i] : (short) ((input[i] + input[i + 1]) / 2);
        }
        return n * 2;
    }
}
