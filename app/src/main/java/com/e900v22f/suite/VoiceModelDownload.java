package com.e900v22f.suite;

import android.widget.LinearLayout;
import android.widget.TextView;
import java.io.*;
import java.util.concurrent.atomic.AtomicBoolean;

/** Model data lives outside the firmware and OTA cache. Only verified downloads are renamed. */
final class VoiceModelDownload {
    private static final AtomicBoolean busy = new AtomicBoolean();
    private final VoiceWeights weights = new VoiceWeights();
    private volatile boolean cancelled;
    private int percent = -1;

    static void show(SettingsActivity host, VoiceOptions options) {
        File target = VoiceBrain.model(host);
        File part = new File(target.getPath()+".part");
        boolean ready = VoiceBrain.installed(host);
        host.row("本地小模型", ready ? "Qwen2.5 0.5B  ·  已启用，按确定管理" :
                part.length() > 0 ? "继续下载  ·  已保存 " + part.length()/1000000 + " MB" :
                "可选下载  ·  Qwen2.5 0.5B  ·  429 MB", () -> {
            if (busy.get()) { host.tip("正在处理模型，请稍候"); return; }
            if (ready) {
                host.confirm("移除本地小模型","释放约 429 MB 空间。仍可使用语音控制、天气、新闻和内置知识。","移除",() -> {
                    if (!target.delete()) host.tip("移除失败");
                    host.refresh();
                });
                return;
            }
            if (!options.online()) { host.tip("请先开启联网问答以下载模型"); return; }
            host.confirm("下载本地小模型","从 GitHub 下载通义千问 Qwen2.5 0.5B，约 429 MB。"
                    + "下载后可离线回答更多问题。生成可能较慢，内容可能出错。模型按 Apache 2.0 许可分发。"
                    + "请保留至少 600 MB 可用空间。","下载",() ->
                    new VoiceModelDownload().start(host, options.proxy(), part, target));
        });
        if (part.exists()) host.row("清理未完成的下载",part.length()/1000000+" MB",() -> {
            if (busy.get()) host.tip("请稍后再试");
            else if (part.delete()) host.refresh();
        });
    }

    private void start(SettingsActivity host, boolean proxy, File part, File target) {
        if (!busy.compareAndSet(false,true)) return;
        LinearLayout box = host.ui.box(true);
        SettingsUi.Modal dialog = host.ui.dialog("本地小模型", box);
        TextView status = host.ui.description("正在连接 GitHub…");
        box.addView(status,-1,-2);
        TextView cancel = host.ui.action("暂停并保留进度",dialog::dismiss);
        box.addView(cancel,-1,host.px(46));
        box.setKeepScreenOn(true);
        dialog.setOnDismissListener(() -> {
            cancelled = true;
            weights.cancel();
            if (!host.isDestroyed()) host.refresh();
        });
        host.ui.open(dialog);
        cancel.requestFocus();
        new Thread(() -> {
            String message = "下载未完成，请检查网络或存储空间后重试";
            try {
                if (part.getParentFile().getUsableSpace() < VoiceWeights.SIZE-part.length()+160000000L)
                    message = "可用空间不足，请清理存储后重试";
                else {
                    weights.install(proxy, part, target, (route,value) -> {
                        if (percent == value && value != 100) return;
                        percent = value;
                        status.post(() -> status.setText(route + "  " + value + "%"));
                    });
                    message = "本地小模型已启用";
                }
            } catch (Exception ignored) {
                // Incomplete data remains resumable and cannot be selected by the engine.
            } finally {
                busy.set(false);
                String result = message;
                host.runOnUiThread(() -> {
                    if (!cancelled && !host.isDestroyed()) {
                        dialog.dismiss();
                        host.tip(result);
                    }
                });
            }
        }, "voice-model").start();
    }
}
