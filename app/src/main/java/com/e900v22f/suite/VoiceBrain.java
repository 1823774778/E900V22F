package com.e900v22f.suite;

import android.content.Context;
import android.app.ActivityManager;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.List;

/** Only the fixed executable in the signed APK can run. Input goes to stdin. */
final class VoiceBrain {
    static final String FILE = "qwen2.5-0.5b-instruct-q4_0.gguf";
    static final long SIZE = 428730208L;
    static final String HASH = "7671c0c304e6ce5a7fc577bcb12aba01e2c155cc2efd29b2213c95b18edaf6ed";
    private volatile Process running;
    private volatile boolean stopped;

    static File model(Context context) { return new File(context.getNoBackupFilesDir(), FILE); }
    static boolean installed(Context context) { return model(context).length() == SIZE; }

    void cancel() {
        stopped = true;
        Process p = running;
        if (p != null) p.destroyForcibly();
    }

    List<VoiceFacts> answer(Context context, String question) throws Exception {
        File engine = new File(context.getApplicationInfo().nativeLibraryDir,"libe900brain.so");
        if (!installed(context) || !engine.canExecute() || question.length() > 96 || question.matches("(?s).*[<>\\p{Cntrl}].*"))
            throw new IOException("Model unavailable");
        ActivityManager.MemoryInfo info = new ActivityManager.MemoryInfo();
        context.getSystemService(ActivityManager.class).getMemoryInfo(info);
        if (info.lowMemory || info.availMem < SIZE + 96L*1024*1024) throw new IOException("Low memory");
        if (stopped) throw new InterruptedIOException();
        Process p = new ProcessBuilder(engine.getPath(), model(context).getPath())
                .redirectError(new File("/dev/null")).start();
        running = p;
        try {
            if (stopped) throw new InterruptedIOException();
            try (OutputStream out = p.getOutputStream()) {
                out.write((question+"\n").getBytes(StandardCharsets.UTF_8));
            }
            String text = new String(UpdateTransfer.read(p.getInputStream(),16384), StandardCharsets.UTF_8)
                    .replaceAll("[\\p{Cntrl}\\uFFFD]", "").trim();
            if (p.waitFor() != 0 || stopped || text.isEmpty()) throw new IOException("No answer");
            if (text.length() > 60) text = text.substring(0,59) + "…";
            return VoiceKnowledge.say(text, "本机 AI  ·  回答仅供参考");
        } finally {
            p.destroyForcibly();
            running = null;
        }
    }
}
