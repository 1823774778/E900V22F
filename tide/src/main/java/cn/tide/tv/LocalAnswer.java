package cn.tide.tv;

import android.app.ActivityManager;
import android.content.Context;

import java.io.BufferedReader;
import java.io.File;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;

final class LocalAnswer {
    private volatile Process running;
    private volatile boolean cancelled;

    void cancel() {
        cancelled = true;
        Process child = running;
        if (child != null) child.destroyForcibly();
    }

    String run(Context context, String question) throws Exception {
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
            try (BufferedReader output = new BufferedReader(new InputStreamReader(
                    process.getInputStream(), StandardCharsets.UTF_8))) {
                String text = output.readLine();
                if (process.waitFor() != 0 || text == null || text.trim().isEmpty()) throw new IOException("empty answer");
                return text.trim();
            }
        } finally {
            process.destroyForcibly();
            running = null;
        }
    }
}
