package cn.tide.tv;

/** Only applies to an opted-in, idle voice shortcut. */
final class VoiceTap {
    static final int WINDOW_MS = 320;
    private int source;
    private long first;
    private boolean pending;

    boolean tap(int device, long time) {
        boolean twice = pending && device == source && time >= first && time - first <= WINDOW_MS;
        pending = !twice;
        first = time;
        source = device;
        return twice;
    }

    boolean pending() { return pending; }
    void clear() { pending = false; }
}
