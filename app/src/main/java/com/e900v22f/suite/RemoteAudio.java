package com.e900v22f.suite;

import java.util.Arrays;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.TimeUnit;

/** The Bluetooth callback only hands off 20-byte reports. Decode on the capture thread. */
final class RemoteAudio implements AutoCloseable {
    // 40 frames at 50 frames/s. Bound memory and the amount of delayed speech after a stall.
    private final ArrayBlockingQueue<byte[]> queue = new ArrayBlockingQueue<>(120);
    private final RemoteFrames frames = new RemoteFrames();
    private volatile boolean lost;
    private boolean active;
    private int corrupt, decoded;

    synchronized void start() {
        RemoteDecoder.reset();
        active = true;
    }

    synchronized void offer(byte[] value) {
        if (!active) return;
        if (value == null || value.length != 20 || !queue.offer(value.clone())) lost = true;
    }

    int read(short[] pcm) {
        try {
            byte[] value = queue.poll(18, TimeUnit.MILLISECONDS);
            if (value == null) return 0;
            byte[] frame = frames.offer(value);
            Arrays.fill(value, (byte) 0);
            if (frame == null) return 0;
            int status = RemoteDecoder.decode(frame, pcm);
            Arrays.fill(frame, (byte) 0);
            if (status != 1) {
                corrupt++;
                if (decoded == 0) return corrupt > 15 ? -1 : 0;
                if (status < 0) return -1;
            } else decoded++;
            return VoiceSignal.BLOCK;
        } catch (InterruptedException e) { Thread.currentThread().interrupt(); return -1; }
    }

    boolean damaged() { return lost || frames.dropped > 0 || corrupt > 0; }
    int received() { return decoded; }

    @Override public synchronized void close() {
        if (!active) return;
        active = false;
        lost |= frames.dropped > 0;
        frames.clear();
        byte[] data;
        while ((data = queue.poll()) != null) Arrays.fill(data, (byte) 0);
        RemoteDecoder.reset();
    }
}
