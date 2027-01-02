package cn.tide.tv;

/** Only the last request in this process. Never retain speech, key codes or device addresses. */
final class VoiceTrace {
    private static volatile VoiceTrace latest;
    private final long start;
    private volatile long firstAudio = -1, firstText = -1, finished = -1, released = -1;
    private volatile int remote = -1;
    private volatile boolean keySeen, cancelled, failed;
    private volatile String source = "等待输入";

    VoiceTrace(long now) {
        start = now;
        latest = this;
    }

    void audio(long now, boolean direct) {
        source = direct ? "遥控器直连" : "系统收音";
        firstAudio = now - start;
    }

    void text(long now) {
        if (firstText < 0) firstText = now - start;
    }

    void cancel() { cancelled = true; }
    void finish(long now) { finished = now - start; }

    void release(long now, int inputId, boolean problem) {
        failed = problem;
        remote = inputId;
        released = now - start;
    }

    static void key(int inputId) {
        VoiceTrace trace = latest;
        if (trace != null && trace.released >= 0 && inputId >= 0 && inputId == trace.remote)
            trace.keySeen = true;
    }

    private static String ms(long time) { return time < 0 ? "—" : time + " 毫秒"; }

    static String summary() {
        VoiceTrace trace = latest;
        if (trace == null) return "本次启动后尚未收音";
        if (trace.failed) return "遥控器释放未确认";
        if (trace.cancelled) return "已取消 · " + trace.source;
        return trace.source + " · 首字 " + ms(trace.firstText);
    }

    static String details() {
        VoiceTrace trace = latest;
        if (trace == null) return "请先使用一次小潮。这里只显示最近一次收音的状态，进程退出后清空。";
        String status = trace.released < 0 ? "尚未释放" : trace.failed ? "未确认，请检查遥控器连接" : ms(trace.released);
        String response = trace.remote < 0 ? "" : "\n同一遥控器释放后的按键    "
                + (trace.keySeen ? "已收到" : "尚未收到");
        return trace.source + (trace.cancelled ? " · 已取消" : "") + "    从发起收音开始计时"
                + "\n首帧    " + ms(trace.firstAudio) + "      首字    " + ms(trace.firstText)
                + "\n识别结束    " + ms(trace.finished) + "\n设备释放    " + status + response
                + "\n只保留本次进程的最近一次状态，不记录语音、文字或键值。";
    }
}
