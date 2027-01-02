package cn.tide.tv;

/** Runs on the capture worker, including cancellation. A queued write is not an acknowledgement. */
final class RemoteMicStop {
    interface Link {
        boolean connected();
        boolean idle();
        boolean sendOff();
        boolean acknowledged() throws InterruptedException;
        boolean quiet();
    }

    static boolean release(Link link) {
        boolean interrupted = Thread.interrupted();
        try {
            for (int attempt = 0; attempt < 3 && link.connected(); attempt++) {
                try {
                    if (!link.idle()) {
                        // If a start acknowledgement was lost, make a last best-effort
                        // stop. Its callback could belong to the old write. Fail closed.
                        if (attempt == 2 && link.connected() && link.sendOff()) link.quiet();
                        continue;
                    }
                    if (!link.sendOff()) continue;
                    if (link.acknowledged() && link.quiet() && link.connected()) return true;
                } catch (InterruptedException stopped) {
                    // A cancelled utterance must still send mic-off.
                    interrupted = true;
                } catch (RuntimeException unavailable) {
                    // Some vendor stacks temporarily reject writes while the HID channel is busy.
                }
            }
            return false;
        } finally {
            if (interrupted) Thread.currentThread().interrupt();
        }
    }

    private RemoteMicStop() { }
}
