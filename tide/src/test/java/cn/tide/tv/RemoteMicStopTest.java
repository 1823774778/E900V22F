package cn.tide.tv;

import org.junit.Test;
import static org.junit.Assert.*;

public class RemoteMicStopTest {
    static class Fake implements RemoteMicStop.Link {
        int attempts, sent, replies, quietChecks;
        boolean connected = true;
        public boolean connected() { return connected; }
        public boolean idle() { attempts++; return true; }
        public boolean sendOff() { sent++; return true; }
        public boolean acknowledged() throws InterruptedException { replies++; return true; }
        public boolean quiet() { quietChecks++; return true; }
    }

    @Test public void requiresBothWriteCompletionAndQuietAudio() {
        Fake link = new Fake() {
            @Override public boolean acknowledged() { return ++replies > 1; }
            @Override public boolean quiet() { return ++quietChecks > 1; }
        };
        assertTrue(RemoteMicStop.release(link));
        assertEquals(3, link.sent);
        assertEquals(3, link.replies);
        assertEquals(2, link.quietChecks);
    }

    @Test public void cancellationWaitsForStartAndRetriesRejectedWrite() {
        Fake link = new Fake() {
            @Override public boolean idle() { return ++attempts > 1; }
            @Override public boolean sendOff() { return ++sent > 1; }
        };
        assertTrue(RemoteMicStop.release(link));
        assertEquals(3, link.attempts);
        assertEquals(2, link.sent);
        assertEquals(1, link.replies);
    }

    @Test public void timeoutAndDisconnectNeverReportSuccessfulRelease() {
        Fake missing = new Fake() {
            @Override public boolean acknowledged() { return false; }
        };
        assertFalse(RemoteMicStop.release(missing));
        assertEquals(3, missing.sent);
        assertEquals(0, missing.quietChecks);
        Fake lost = new Fake() {
            @Override public boolean quiet() { connected = false; return true; }
        };
        assertFalse(RemoteMicStop.release(lost));
        assertEquals(1, lost.sent);
        assertFalse(RemoteMicStop.release(lost));
        assertEquals(1, lost.sent);
    }

    @Test public void missingStartAcknowledgementStillMakesABestEffortStop() {
        Fake missing = new Fake() {
            @Override public boolean idle() { attempts++; return false; }
        };
        assertFalse(RemoteMicStop.release(missing));
        assertEquals(3, missing.attempts);
        assertEquals(1, missing.sent);
        assertEquals(0, missing.replies);
    }

    @Test public void interruptionDoesNotAbandonMicOff() {
        Fake link = new Fake() {
            @Override public boolean acknowledged() throws InterruptedException {
                if (++replies == 1) throw new InterruptedException();
                return true;
            }
        };
        try {
            assertTrue(RemoteMicStop.release(link));
            assertEquals(2, link.sent);
            assertTrue(Thread.currentThread().isInterrupted());
        } finally { Thread.interrupted(); }
    }
}
