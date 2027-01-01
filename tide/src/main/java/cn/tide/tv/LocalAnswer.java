package cn.tide.tv;

import android.app.ActivityManager;
import android.content.Context;

import java.io.File;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.util.function.Consumer;

final class LocalAnswer {
    private volatile Process running;
    private volatile boolean cancelled;

    void cancel() {
        cancelled = true;
        Process child = running;
        if (child != null) child.destroyForcibly();
    }

    String run(Context context, String question, Consumer<String> progress) throws Exception {
        File engine = new File(context.getApplicationInfo().nativeLibraryDir, "libe900brain.so");
        File weights = SpeechFiles.QWEN.file(context);
        ActivityManager.MemoryInfo info = new ActivityManager.MemoryInfo();
        context.getSystemService(ActivityManager.class).getMemoryInfo(info);
        if (cancelled || info.lowMemory || info.availMem < weights.length() + (96L << 20)
                || question.length() > 96 || question.matches("(?s).*[<>\\p{Cntrl}].*")) {
            throw new IOException("Qwen unavailable");
        }
        Process process = new ProcessBuilder(engine.getPath(), weights.getPath())
                .redirectError(new File("/dev/null")).start();
        running = process;
        try {
            if (cancelled) throw new InterruptedException();
            try (OutputStream input = process.getOutputStream()) {
                input.write((question + "\n").getBytes(StandardCharsets.UTF_8));
            }
            try (Reader output = new InputStreamReader(process.getInputStream(), StandardCharsets.UTF_8)) {
                String text = stream(output, progress);
                if (cancelled || process.waitFor() != 0 || text.isEmpty()) throw new IOException("empty answer");
                return text;
            }
        } finally {
            process.destroyForcibly();
            running = null;
        }
    }

    // The native process flushes each token, including byte fragments of one Chinese character.
    String stream(Reader output, Consumer<String> progress) throws IOException {
        char[] chars = new char[64];
        StringBuilder text = new StringBuilder();
        int count;
        while (!cancelled && (count = output.read(chars)) != -1) {
            if (cancelled) break;
            text.append(chars, 0, count);
            String visible = text.toString().trim();
            if (!visible.isEmpty()) progress.accept(visible);
        }
        return text.toString().trim();
    }
}
