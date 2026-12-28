package com.e900v22f.suite;

import java.util.Arrays;

/** One G.722.1 frame is sent as three numbered CMCC HID report values, without a report ID. */
final class RemoteFrames {
    private final byte[] frame = new byte[40];
    private int current = -1, last = -1, next;
    int dropped;

    // The caller must consume a complete frame before the next offer.
    byte[] offer(byte[] report) {
        if (report == null || report.length != 20) return discard();
        int sequence = (report[0] & 255) | ((report[1] & 255) << 8);
        int index = report[2] & 255;
        if (report[3] != 0 || index > 2) return discard();
        if (index == 0) {
            if (next != 0) discard();
            int delta = (sequence - last) & 0xffff;
            if (last >= 0 && (delta == 0 || delta >= 0x8000)) return discard();
            if (last >= 0 && delta > 1) dropped++;
            current = sequence;
        }
        if (sequence != current || index != next) return discard();
        System.arraycopy(report, 4, frame, 16 * index, index == 2 ? 8 : 16);
        if (++next != 3) return null;
        next = 0;
        last = current;
        current = -1;
        return frame;
    }

    private byte[] discard() {
        dropped++;
        next = 0;
        current = -1;
        return null;
    }

    void clear() {
        Arrays.fill(frame, (byte) 0);
        last = current = -1;
        next = dropped = 0;
    }
}
