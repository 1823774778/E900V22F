package com.e900v22f.suite;

import java.util.Arrays;

/** Deterministic checks for the Android-independent parts of both capture routes. */
public final class RemoteVoiceTest {
    private static void expect(boolean result, String detail) {
        if (!result) throw new AssertionError(detail);
    }

    private static RemoteProfile profile() {
        RemoteProfile result = new RemoteProfile();
        result.add(2, new byte[]{1, 1}, true, false);
        result.add(3, new byte[]{(byte) 0xf8, 1}, true, false);
        result.add(4, new byte[]{(byte) 0xf9, 1}, true, false);
        return result;
    }

    private static void match() {
        RemoteProfile valid = profile();
        valid.add(6, new byte[]{(byte) 0xfc, 1}, true, false);
        valid.add(5, new byte[]{(byte) 0xfb, 3}, false, true);
        expect(valid.matches() && valid.command == 5 && valid.audio == 6, "unordered compatible reports");
        valid.add(7, new byte[]{(byte) 0xfb, 2}, false, true);
        expect(!valid.matches(), "ambiguous command");
        RemoteProfile other = new RemoteProfile();
        other.add(5, new byte[]{(byte) 0xfb, 2}, false, true);
        other.add(6, new byte[]{(byte) 0xfc, 1}, true, false);
        expect(!other.matches(), "missing CMCC signature");
        for (int i = 0; i < 6; i++) {
            RemoteProfile bad = profile();
            bad.add(5, new byte[]{(byte) 0xfb, (byte) (i == 0 ? 1 : 2)}, false, i != 1);
            bad.add(i == 2 ? 5 : 6, new byte[]{(byte) 0xfc, (byte) (i == 3 ? 2 : 1)}, i != 4, false);
            if (i == 5) bad.add(7, new byte[]{(byte) 0xfc, 1}, true, false);
            expect(!bad.matches(), "wrong report combination " + i);
        }
    }

    private static byte[] part(int sequence, int index) {
        byte[] data = new byte[20];
        data[0] = (byte) sequence;
        data[1] = (byte) (sequence >> 8);
        data[2] = (byte) index;
        for (int i = 4; i < 20; i++) data[i] = (byte) (16 * index + i - 4);
        return data;
    }

    private static byte[] feed(RemoteFrames frames, int seq) {
        expect(frames.offer(part(seq, 0)) == null && frames.offer(part(seq, 1)) == null, "premature frame");
        return frames.offer(part(seq, 2));
    }

    private static void fragments() {
        RemoteFrames frames = new RemoteFrames();
        byte[] pcm = feed(frames, 65535);
        expect(pcm != null && pcm.length == 40, "frame length");
        for (int i = 0; i < 40; i++) expect(pcm[i] == i, "bad join at " + i);
        expect(feed(frames, 0) != null && frames.dropped == 0, "normal sequence wrap");
        expect(feed(frames, 0) == null && feed(frames, 65535) == null, "duplicate/outdated payload replay");
        expect(frames.offer(part(1, 0)) == null && frames.offer(part(2, 1)) == null
                && frames.offer(part(2, 2)) == null, "interleaved frames");
        expect(frames.offer(part(2, 0)) == null && frames.offer(part(2, 2)) == null, "missing middle");
        expect(frames.offer(null) == null && frames.offer(new byte[19]) == null && frames.offer(part(3, 3)) == null,
                "malformed fragment");
        expect(feed(frames, 4) != null && frames.dropped > 0, "resynchronization");
        frames.clear();
        expect(Arrays.equals(pcm, new byte[40]) && frames.dropped == 0, "frame not cleared");
        expect(feed(frames, 1) != null && feed(frames, 3) != null && frames.dropped == 1, "missing complete frame");
    }

    private static final class Mic implements VoiceSignal.Source, VoiceSignal.Sink {
        long now;
        int reads, skip, voice, size, endAt = Integer.MAX_VALUE, finishAt = Integer.MAX_VALUE, cancelledAt = Integer.MAX_VALUE;
        int opened, closed, levels, notices;
        boolean fail, interrupted, damaged, stall;
        Mic(int voiced) { voice = voiced; }
        @Override public boolean open() { opened++; return !fail; }
        @Override public void close() { closed++; }
        @Override public String label() { return "mock"; }
        @Override public boolean damaged() { return damaged; }
        @Override public int read(short[] pcm) {
            now += 20;
            ++reads;
            if (reads > endAt) return stall ? 0 : -1;
            Arrays.fill(pcm, (short) ((reads > skip && reads <= skip + voice) ? 560 : 0));
            return pcm.length;
        }
        @Override public boolean stopped() { return finished() || reads >= cancelledAt; }
        @Override public boolean finished() { return reads >= finishAt; }
        @Override public boolean hasAudio() { return size > 0; }
        @Override public void interrupted() { interrupted = true; }
        @Override public void listening(String name) { expect("mock".equals(name), "wrong label"); notices++; }
        @Override public void append(short[] pcm, int count) { size += count; }
        @Override public void level(float value) { expect(value >= 0 && value <= 1, "bad meter"); levels++; }
        boolean run(boolean control) {
            boolean ok = VoiceSignal.receive(this, this, 9, control, () -> now);
            expect(closed == 1, "mic not released");
            return ok;
        }
    }

    private static void recording() {
        Mic mic = new Mic(10);
        mic.skip = 12;
        expect(mic.run(true) && !mic.interrupted && mic.notices == 1 && mic.reads == 72, "control silence endpoint");
        expect(mic.levels > 1 && mic.size == 3200 + 60 * 320, "missing lead-in or first word");
        mic = new Mic(10);
        expect(mic.run(false) && !mic.interrupted && mic.reads == 85, "dictation silence endpoint");
        mic = new Mic(0);
        expect(!mic.run(true) && mic.now == 2200 && mic.size == 0 && mic.levels == 0, "inactive digital input");
        mic = new Mic(500);
        expect(mic.run(true) && mic.interrupted && mic.now == 9000, "command cutoff");
        mic = new Mic(10);
        mic.damaged = true;
        expect(mic.run(true) && mic.interrupted, "a lost fragment must require confirmation");
        mic = new Mic(10);
        mic.endAt = 8;
        expect(mic.run(true) && mic.interrupted && mic.reads == 9, "disconnect must not mix routes");
        mic = new Mic(10);
        mic.stall = true;
        mic.endAt = 6;
        expect(mic.run(true) && mic.interrupted && mic.now < 1850, "stalled input");
        mic = new Mic(10);
        mic.fail = true;
        expect(!mic.run(true) && mic.notices == 0 && mic.reads == 0, "failed open");
        mic = new Mic(10);
        mic.cancelledAt = 0;
        expect(!mic.run(true) && mic.opened == 0, "cancel before start");
        mic = new Mic(10);
        mic.cancelledAt = 1;
        expect(!mic.run(true) && !mic.hasAudio(), "cancel during pending read");
        mic = new Mic(10);
        mic.finishAt = 7;
        expect(mic.run(true) && !mic.interrupted && mic.reads == 7, "manual end");
        short[] expanded = new short[6];
        expect(VoiceSignal.expand8k(new short[]{32767, 32767, -32768}, 3, expanded) == 6 &&
                Arrays.equals(expanded, new short[]{32767, 32767, 32767, 0, -32768, -32768}), "SCO PCM conversion");
    }

    public static void main(String[] args) {
        match();
        fragments();
        recording();
        System.out.println("Passed CMCC report selection, reassembly, cancellation, endpoint and audio loss tests");
    }
}
