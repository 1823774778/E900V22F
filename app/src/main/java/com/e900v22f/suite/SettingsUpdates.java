package com.e900v22f.suite;

import android.os.Build;
import android.os.RecoverySystem;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileReader;
import java.io.IOException;
import java.security.MessageDigest;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/** Foreground checks only. No reboot, BCB, partition writes or boot-time network work. */
final class SettingsUpdates {
    private static final ExecutorService IO = Executors.newSingleThreadExecutor();
    private final SettingsActivity host;
    private UpdateTransfer job;
    private Future<?> future;
    private boolean proxy = true;
    private String status = "尚未检查", stage;
    private long done, total;
    private UpdateManifest offer;
    private String[] diagnostics;
    private long firmware;

    SettingsUpdates(SettingsActivity host) { this.host = host; }

    void open() {
        host.push("系统更新", this::render);
        inspect();
    }

    private void render() {
        if (job != null) {
            host.row("取消", "停止本次操作，保留可续传的下载", () -> { cancel(); host.refresh(); });
            host.meter(stage, total == 0 ? "请稍候" : (done * 100 / total) + "%", done, total, null);
            return;
        }
        host.row("检查更新", status, this::check);
        if (offer != null) {
            UpdateManifest target = offer;
            host.row("下载并校验构建 " + target.build, size(target.size) + " · 仅校验，不安装",
                    () -> host.confirm("下载系统包", "该包只供校验，不会重启或写入系统分区。", "下载", () -> download(target)));
            host.row("版本说明", target.version, () -> host.info("版本说明", target.notes));
        }
        host.row("Recovery 诊断", "本机检测 · 无需 ADB", () -> {
            if (diagnostics == null) { inspect(); return; }
            host.push("Recovery 诊断", () -> {
                host.row("系统构建", firmware > 0 ? "构建 " + firmware : "未识别本项目固件", null);
                host.row("更新证书", diagnostics[0], null);
                host.row("Recovery 服务", diagnostics[1], null);
                host.row("安装记录", diagnostics[2], null);
                host.row("缓存目录", diagnostics[3], null);
                host.row("内部可用空间", diagnostics[4], null);
                host.row("启动与写入", "需实机验证 · 本页不触发重启", null);
            });
        });
        host.toggle("下载加速", proxy ? "gh-proxy.com · 失败后直连 GitHub" : "GitHub 直连", proxy,
                () -> { proxy = !proxy; host.refresh(); });
        host.row("系统安装", "尚未开放 · 单槽设备无自动回滚", null);
        host.row("清理下载", "仅删除本应用的 OTA 缓存", () ->
                host.confirm("清理下载", "删除已下载的 OTA 文件和断点？", "删除", this::clear));
    }

    void cancel() {
        if (job == null) return;
        job.cancel();
        future.cancel(true);
        job = null;
        status = "已取消，可重新检查";
    }

    private interface Work { Runnable run(UpdateTransfer transfer) throws Exception; }
    private void start(String label, Work work) {
        if (job != null) return;
        UpdateTransfer transfer = new UpdateTransfer(proxy);
        job = transfer;
        stage = label;
        total = done = 0;
        host.refresh();
        future = IO.submit(() -> {
            try {
                Runnable result = work.run(transfer);
                transfer.check();
                host.runOnUiThread(() -> complete(transfer, result));
            } catch (Exception e) {
                String error = e instanceof java.security.GeneralSecurityException ? "签名或系统兼容性校验失败"
                        : e instanceof java.io.InterruptedIOException ? "连接超时或操作中断"
                        : e instanceof IOException && e.getMessage() != null && e.getMessage().matches("[\\p{IsHan}，。、（） A-Za-z0-9]{1,55}")
                        ? e.getMessage() : "操作失败，请检查网络、系统时间和文件完整性";
                host.runOnUiThread(() -> complete(transfer, () -> { status = error; offer = null; }));
            }
        });
    }

    private void complete(UpdateTransfer transfer, Runnable result) {
        if (job != transfer) return;
        job = null;
        result.run();
        host.refresh();
    }

    private static String size(long bytes) {
        return String.format(Locale.ROOT, "%.1f MiB", bytes / 1048576.0);
    }

    private static long identity() {
        try { return FirmwareIdentity.read(new File("/system")); }
        catch (Exception unavailable) { return 0; }
    }

    private static boolean certificate() {
        try (ZipFile z = new ZipFile("/system/etc/security/otacerts.zip")) {
            ZipEntry entry = z.getEntry("ota.x509.pem");
            if (entry == null || z.size() != 1) return false;
            byte[] pem = UpdateTransfer.read(z.getInputStream(entry), 4096);
            return OtaPreflight.CERT_SHA.equals(OtaPreflight.hex(MessageDigest.getInstance("SHA-256").digest(pem)));
        } catch (Exception unavailable) { return false; }
    }

    private static String lastInstall() {
        File file = new File("/cache/recovery/last_install");
        if (!file.canRead() || file.length() > 65536) return "未找到或无读取权限";
        try (BufferedReader reader = new BufferedReader(new FileReader(file))) {
            reader.readLine(); // Never display a private file path or raw log.
            String result = reader.readLine();
            if ("1".equals(result)) return "上次安装返回成功 · 未核实启动";
            if ("0".equals(result)) return "上次安装返回失败";
            return "无法识别安装结果";
        } catch (IOException unavailable) { return "未找到或无读取权限"; }
    }

    private void inspect() {
        start("读取本机环境", transfer -> {
            long build = identity();
            String service;
            try { service = host.getSystemService("recovery") != null ? "可见 · 引导未验证" : "不可见"; }
            catch (RuntimeException denied) { service = "无权查询"; }
            String[] info = {certificate() ? "与项目证书一致" : "未匹配或不可读", service, lastInstall(),
                    new File("/cache/recovery").canRead() ? "可读 · 未测试写入" : "不可读或未挂载",
                    size(host.getNoBackupFilesDir().getUsableSpace())};
            return () -> { firmware = build; diagnostics = info; };
        });
    }

    private boolean compatible(long build) {
        return SystemRoutes.system(host.getApplicationInfo()) && certificate()
                && UpdateManifest.matches(OtaPreflight.CHANNEL, Build.FINGERPRINT, Build.DEVICE, Build.VERSION.SDK_INT, build);
    }

    private void check() {
        offer = null;
        start("获取公开版本", transfer -> {
            byte[] key = UpdateTransfer.read(host.getAssets().open("ota/release-public.der"), 1024);
            UpdateTransfer.Listing latest = transfer.listing(key);
            long build = identity();
            boolean allowed = latest.signed != null && latest.build > build && compatible(build);
            return () -> {
                firmware = build;
                offer = allowed ? latest.signed : null;
                status = "公开构建 " + latest.build + " · " + (latest.signed == null ? "仅 USB 与应用"
                        : latest.build <= build ? "无需升级" : allowed ? "签名已验证" : "本机条件不符");
            };
        });
    }

    private void progress(UpdateTransfer t, String label, long bytes, long count) {
        host.runOnUiThread(() -> {
            if (job != t) return;
            if (!label.equals(stage) || total != count || done * 100 / count != bytes * 100 / count) {
                stage = label;
                done = bytes;
                total = count;
                host.refresh();
            }
        });
    }

    private void download(UpdateManifest target) {
        long source = firmware;
        start("准备下载", t -> {
            UpdateManifest.require(source == identity() && compatible(source) && target.build > source && target.build > 23,
                    "系统环境已变化");
            File file = new File(host.getNoBackupFilesDir(), "ota-" + target.sha256 + ".zip");
            t.download(target, file, (n, max) -> progress(t, "下载系统包", n, max),
                    (n, max) -> progress(t, "校验文件摘要", n, max));
            t.check();
            progress(t, "核对签名和分区内容", 0, 1);
            OtaPreflight.inspect(file, source, target.build, true);
            t.check();
            RecoverySystem.verifyPackage(file, p -> progress(t, "系统签名与兼容性", p, 100), null);
            return () -> { offer = null; status = "构建 " + target.build + " 校验通过 · 未安装"; };
        });
    }

    private void clear() {
        start("清理下载", t -> {
            File[] files = host.getNoBackupFilesDir().listFiles();
            UpdateManifest.require(files != null, "无法读取下载目录");
            for (File file : files) {
                t.check();
                if (file.isFile() && file.getName().matches("ota-[a-f0-9]{64}\\.zip"))
                    UpdateManifest.require(file.delete(), "无法清理下载");
            }
            return () -> status = "已清理下载缓存";
        });
    }
}
