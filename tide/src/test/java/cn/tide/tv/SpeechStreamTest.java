package cn.tide.tv;

import org.junit.Test;

import java.io.ByteArrayInputStream;
import java.io.File;
import java.nio.file.Files;
import java.nio.file.Path;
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

    @org.junit.Rule public org.junit.rules.TemporaryFolder files = new org.junit.rules.TemporaryFolder();

    @Test public void decoderUsesTunedSearchWithoutOverwritingTheDownloadedModel() throws Exception {
        File source = files.newFolder("speech");
        assertEquals(source, SpeechFiles.decoderFolder(source));
        Path config = source.toPath().resolve("conf/model.conf");
        String baseline = "--max-active=5000\n--beam=12.0\n--lattice-beam=4.0\n";
        for (String item : SpeechFiles.inventory()) {
            Path path = source.toPath().resolve(item.split(" ")[0]);
            Files.createDirectories(path.getParent());
            Files.write(path, (path.equals(config) ? baseline : "fixture").getBytes(StandardCharsets.UTF_8));
        }
        File folder = SpeechFiles.decoderFolder(source);
        assertNotEquals(source, folder);
        assertEquals(folder, SpeechFiles.decoderFolder(source));
        assertEquals(baseline, new String(Files.readAllBytes(config), StandardCharsets.UTF_8));
        String profile = new String(Files.readAllBytes(folder.toPath().resolve("conf/model.conf")), StandardCharsets.UTF_8);
        assertTrue(profile.contains("--max-active=3000"));
        assertTrue(profile.contains("--beam=10.5"));
        assertTrue(profile.contains("--frames-per-chunk=12"));
        assertTrue(profile.contains("--lattice-beam=4.0"));
        assertTrue(Files.isSameFile(source.toPath().resolve("am/final.mdl"), folder.toPath().resolve("am/final.mdl")));
    }

    @Test public void decoderAcceptsLinksToVerifiedDataAndRejectsAnUnrelatedFile() throws Exception {
        File source = files.newFolder("linked-speech");
        for (String item : SpeechFiles.inventory()) {
            Path input = source.toPath().resolve(item.split(" ")[0]);
            Files.createDirectories(input.getParent());
            String value = item.startsWith("conf/model.conf ") ? "--max-active=5000\n--beam=12.0\n" : "data";
            Files.write(input, value.getBytes(StandardCharsets.UTF_8));
        }
        Path runtime = source.toPath().resolveSibling(source.getName() + "-tv");
        Path linked = runtime.resolve("am/final.mdl");
        Files.createDirectories(linked.getParent());
        Files.createSymbolicLink(linked, source.toPath().resolve("am/final.mdl"));
        assertEquals(runtime.toFile(), SpeechFiles.tunedDecoderFolder(source));
        Files.delete(linked);
        Files.write(linked, "unrelated".getBytes(StandardCharsets.UTF_8));
        assertEquals(source, SpeechFiles.decoderFolder(source));
        assertEquals("unrelated", new String(Files.readAllBytes(linked), StandardCharsets.UTF_8));
    }

    @Test public void onlyANewKeyFromTheReleasedRemoteCountsAsRecovery() {
        VoiceTrace first = new VoiceTrace(100);
        first.audio(210, true);
        first.text(420);
        first.text(620);
        VoiceTrace.key(12);
        first.release(900, 12, false);
        VoiceTrace.key(16);
        assertTrue(VoiceTrace.summary().contains("320 毫秒"));
        assertTrue(VoiceTrace.details().contains("尚未收到"));
        VoiceTrace.key(12);
        assertTrue(VoiceTrace.details().contains("已收到"));
        VoiceTrace second = new VoiceTrace(1100);
        first.finish(1200);
        assertFalse(VoiceTrace.details().contains("已收到"));
        second.cancel();
        second.release(1210, 12, true);
        assertTrue(VoiceTrace.summary().contains("释放未确认"));
        assertTrue(VoiceTrace.details().contains("已取消"));
    }

    @Test public void firstFrameDoesNotWaitForAnotherPacket() throws Exception {
        SpeechBuffer buffer = new SpeechBuffer();
        short[] frame = new short[SpeechBuffer.FRAME];
        frame[0] = 123;
        buffer.append(frame, frame.length);
        FutureTask<Integer> pending = new FutureTask<>(() -> buffer.read(frame));
        new Thread(pending).start();
        try {
            assertEquals(frame.length, pending.get(2, TimeUnit.SECONDS).intValue());
            assertEquals(123, frame[0]);
            assertTrue(buffer.caughtUp());
            buffer.append(new short[640], 640);
            assertFalse(buffer.caughtUp());
        } finally { buffer.discard(); }
    }

    @Test public void onlyStableCommandsWithRealTrailingSilenceMayFinishEarly() {
        SpeechEndpoint endpoint = new SpeechEndpoint();
        short[] quiet = new short[SpeechBuffer.RATE * 360 / 1000];
        endpoint.audio(new short[]{Short.MIN_VALUE}, 1);
        endpoint.update("打开", 8000);
        endpoint.audio(quiet, quiet.length);
        endpoint.update("打开", 14000);
        assertFalse(endpoint.canFinalize());
        endpoint.audio(new short[]{1800}, 1);
        endpoint.update("打开小白", 18000);
        endpoint.update("打开小白", 22000);
        assertFalse(endpoint.canFinalize());
        endpoint.audio(quiet, quiet.length - 1);
        assertFalse(endpoint.canFinalize());
        endpoint.audio(quiet, 1);
        assertTrue(endpoint.canFinalize());
        endpoint.audio(new short[]{-900}, 1);
        assertFalse(endpoint.canFinalize());
        endpoint.update("不要打开小白", 30000);
        endpoint.audio(quiet, quiet.length);
        assertFalse(endpoint.canFinalize());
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
