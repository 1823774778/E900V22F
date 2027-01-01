package cn.tide.tv;

import org.junit.Test;

import java.io.ByteArrayInputStream;
import java.io.InputStreamReader;
import java.io.StringReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;

import static org.junit.Assert.*;

public final class SpeechStreamTest {
    @Test public void shortSilenceIsOnlyUsedAfterAStableCompleteCommand() {
        SpeechEndpoint endpoint = new SpeechEndpoint();
        assertTrue(endpoint.update("打开", 8000));
        assertTrue(endpoint.delay() > SpeechEndpoint.NORMAL);
        assertFalse(endpoint.update("打开", 12000));
        assertTrue(endpoint.update("打开小白", 16000));
        assertEquals(SpeechEndpoint.NORMAL, endpoint.delay(), 0f);
        assertFalse(endpoint.update("打开小白", 17280));
        assertTrue(endpoint.update("打开小白", 18560));
        assertTrue(endpoint.delay() < SpeechEndpoint.NORMAL);
        assertTrue(endpoint.update("不要打开小白", 20000));
        assertEquals(SpeechEndpoint.NORMAL, endpoint.delay(), 0f);
        assertFalse(endpoint.update("不要打开小白", 24000));
        assertFalse(endpoint.update("今天天气怎么样", 30000));
        assertTrue(endpoint.update("今天天气怎么样", 34000));
        assertTrue(endpoint.delay() < SpeechEndpoint.NORMAL);
        assertTrue(endpoint.update("", 36000));
        assertEquals(SpeechEndpoint.NORMAL, endpoint.delay(), 0f);
    }

    @Test public void delayedRecognitionKeepsTheFirstFrameAndDrainsTheTailOnStop() throws Exception {
        SpeechBuffer buffer = new SpeechBuffer();
        short[] block = new short[SpeechBuffer.FRAME];
        for (short n = 1; n <= 150; n++) {
            Arrays.fill(block, n);
            buffer.append(block, block.length);
        }
        buffer.append(new short[]{123, 456}, 2);
        buffer.finish();
        buffer.append(new short[]{999}, 1);

        short[] batch = new short[SpeechBuffer.FRAME * 5];
        for (int i = 0; i < 30; i++) {
            assertEquals(batch.length, buffer.read(batch));
            for (int f = 0; f < 5; f++) assertEquals(i * 5 + f + 1, batch[f * SpeechBuffer.FRAME]);
        }
        assertEquals(2, buffer.read(batch));
        assertEquals(123, batch[0]);
        assertEquals(456, batch[1]);
        assertEquals(0, buffer.read(batch));
    }

    @Test public void cancellationWakesRecognitionAndDropsUnfinishedAudio() throws Exception {
        SpeechBuffer buffer = new SpeechBuffer();
        buffer.append(new short[]{77}, 1);
        FutureTask<Integer> pending = new FutureTask<>(() -> buffer.read(new short[640]));
        Thread reader = new Thread(pending);
        reader.start();
        try {
            buffer.discard();
            assertEquals(0, pending.get(2, TimeUnit.SECONDS).intValue());
            assertTrue(buffer.ended());
            buffer.append(new short[]{88}, 1);
            assertEquals(0, buffer.read(new short[640]));
        } finally {
            pending.cancel(true);
        }
    }

    @Test public void failedCaptureCannotExecuteBufferedSpeech() throws Exception {
        SpeechBuffer buffer = new SpeechBuffer();
        buffer.append(new short[640], 640);
        buffer.fail("权限已撤回");
        assertEquals("权限已撤回", buffer.error());
        assertEquals(0, buffer.read(new short[640]));
    }

    @Test public void speechHasAHardLimitEvenWithoutASilenceEndpoint() throws Exception {
        SpeechBuffer buffer = new SpeechBuffer();
        short[] block = new short[SpeechBuffer.FRAME];
        for (int n = 0; n < 800; n++) buffer.append(block, block.length);
        assertTrue(buffer.ended());
        int total = 0, count;
        while ((count = buffer.read(block)) > 0) total += count;
        assertEquals(12 * 16000, total);
    }

    @Test public void recognitionHintsKeepOnlyVerifiedRemoteReportIndices() {
        RemoteProfile profile = new RemoteProfile();
        profile.add(0, new byte[]{(byte) 0xf8, 1}, true, false);
        profile.add(1, new byte[]{(byte) 0xf9, 1}, true, false);
        profile.add(3, new byte[]{(byte) 0xfb, 2}, false, true);
        profile.add(4, new byte[]{(byte) 0xfc, 1}, true, false);
        assertTrue(profile.matches());
        assertFalse(profile.includes(2));
        for (int i : new int[]{0, 1, 3, 4}) assertTrue(profile.includes(i));
        profile.add(5, new byte[]{(byte) 0xfc, 1}, true, false);
        assertFalse(profile.matches());
    }

    @Test public void localAnswersArriveBeforeEofWithSplitUtf8Characters() throws Exception {
        LocalAnswer answer = new LocalAnswer();
        List<String> chunks = new ArrayList<>();
        String text = "行星围绕恒星运行。";
        ByteArrayInputStream raw = new ByteArrayInputStream(text.getBytes(StandardCharsets.UTF_8)) {
            @Override public int read(byte[] data, int offset, int length) {
                return super.read(data, offset, Math.min(length, 2));
            }
            @Override public int available() { return 0; }
        };
        assertEquals(text, answer.stream(new InputStreamReader(raw, StandardCharsets.UTF_8), chunks::add));
        assertTrue(chunks.size() > 1);
        for (String chunk : chunks) assertTrue(text.startsWith(chunk));
        assertEquals(text, chunks.get(chunks.size() - 1));
        answer.cancel();
        assertEquals("", answer.stream(new StringReader("过期答案"), ignored -> fail("late answer")));
    }
}
