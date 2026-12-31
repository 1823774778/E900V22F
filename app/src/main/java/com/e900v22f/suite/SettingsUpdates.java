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

/** Only a foreground confirmation can hand a verified package to Android Recovery. */
final class SettingsUpdates {
    private static final String SOUTH_MIGRATION = "华南 Recovery · 需先用新版 USB 镜像线刷迁移";
    private static final ExecutorService IO = Executors.newSingleThreadExecutor();
    private final SettingsActivity host;
    private UpdateTransfer job;
    private Future<?> future;
    private boolean proxy = true;
    private String status = "尚未检查", stage;
    private long done, total;
    private UpdateManifest offer, verified;
    private boolean handingOff;
    private String[] diagnostics;
    private long firmware;

    SettingsUpdates(SettingsActivity host) { this.host = host; }

    void open() {
        host.push("系统更新", this::render);
        inspect();
    }

    private void render() {
        if (job != null) {
            if (handingOff) {
                host.row("正在交给 Recovery", "请勿断电或移除电源", null);
                return;
            }
            host.row("取消", "停止本次操作，保留可续传的下载", () -> { cancel(); host.refresh(); });
            host.meter(stage, total == 0 ? "请稍候" : (done * 100 / total) + "%", done, total, null);
            return;
        }
        host.row("检查更新", status, this::check);
        if (verified != null) {
            UpdateManifest target = verified;
            String problem = readiness();
            host.row("重启并安装构建 " + target.build, problem == null ? "实验性 OTA · 已校验" : problem,
                    problem == null ? () -> host.confirm("确认已备份并准备好线刷恢复？",
                            "将重启并写入 system 和 vendor。单槽无自动回滚，失败可能无法开机或丢失数据。请保持供电。",
                            "重启安装", () -> install(target)) : null);
        } else if (offer != null) {
            UpdateManifest target = offer;
            host.row("下载并校验构建 " + target.build, size(target.size) + " · 支持断点续传",
                    () -> host.confirm("下载系统包", "下载完成后需另行确认才会重启安装。", "下载", () -> download(target)));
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
                String problem = readiness();
                host.row("安装条件", problem == null ? "基础检查通过 · 未验证引导" : problem, null);
                host.row("启动与写入", "需实机验证 · 本页不触发重启", null);
            });
        });
        host.toggle("下载加速", proxy ? "gh-proxy.com · 失败后直连 GitHub" : "GitHub 直连", proxy,
                () -> { proxy = !proxy; host.refresh(); });
        host.row("系统安装", FirmwareIdentity.southUsb(firmware) ? SOUTH_MIGRATION : "实验性 OTA · 单槽无自动回滚", null);
        host.row("清理下载", "仅删除本应用的 OTA 缓存", () ->
                host.confirm("清理下载", "删除已下载的 OTA 文件和断点？", "删除", this::clear));
    }

    void cancel() {
        if (job == null || handingOff) return;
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
        handingOff = false;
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
        verified = offer = null;
        start("获取公开版本", transfer -> {
            byte[] key = UpdateTransfer.read(host.getAssets().open("ota/release-public.der"), 1024);
            UpdateTransfer.Listing latest = transfer.listing(key);
            long build = identity();
            boolean allowed = latest.build > 31 && latest.signed != null && latest.build > build && compatible(build);
            String problem = allowed ? readiness() : null;
            return () -> {
                firmware = build;
                offer = allowed && problem == null ? latest.signed : null;
                status = "公开构建 " + latest.build + " · " + (FirmwareIdentity.southUsb(build) ? SOUTH_MIGRATION
                        : latest.build <= 31 || latest.signed == null ? "OTA 暂停 · 仅 USB 与应用"
                        : latest.build <= build ? "无需升级" : problem != null ? problem : allowed ? "签名已验证" : "本机条件不符");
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
            UpdateManifest.require(source == identity() && compatible(source) && target.build > source && target.build >= 25,
                    "系统环境已变化");
            File file = new File(host.getNoBackupFilesDir(), "ota-" + target.sha256 + ".zip");
            t.download(target, file, (n, max) -> progress(t, "下载系统包", n, max),
                    (n, max) -> progress(t, "校验文件摘要", n, max));
            t.check();
            progress(t, "核对签名和分区内容", 0, 1);
            OtaPreflight.inspect(file, source, target.build, true);
            t.check();
            RecoverySystem.verifyPackage(file, p -> progress(t, "系统签名与兼容性", p, 100), null);
            return () -> { verified = target; offer = null; status = "构建 " + target.build + " 校验通过"; };
        });
    }

    private String readiness() {
        long build = identity();
        if (FirmwareIdentity.southUsb(build)) return SOUTH_MIGRATION;
        if (!compatible(build)) return "固件、机型或更新证书不匹配";
        for (String name : new String[]{"RECOVERY", "REBOOT", "ACCESS_CACHE_FILESYSTEM"}) {
            if (host.checkSelfPermission("android.permission." + name) != android.content.pm.PackageManager.PERMISSION_GRANTED)
                return "缺少系统升级权限，请先线刷新版固件";
        }
        try {
            if (host.getSystemService("recovery") == null) return "Recovery 服务不可用";
        } catch (RuntimeException denied) { return "无权访问 Recovery 服务"; }
        File cache = new File("/cache/recovery");
        if (!cache.isDirectory() || !cache.canWrite() || !cache.canRead() || cache.getUsableSpace() < (8L << 20))
            return "Recovery 缓存不可用或空间不足";
        return null;
    }

    private void install(UpdateManifest target) {
        if (verified != target || job != null) return;
        long source = firmware;
        start("安装前复核", t -> {
            File file = new File(host.getNoBackupFilesDir(), "ota-" + target.sha256 + ".zip");
            t.verify(file, target, (n, max) -> progress(t, "复核系统包", n, max));
            OtaPreflight.inspect(file, source, target.build, false);
            RecoverySystem.verifyPackage(file, p -> progress(t, "复核系统签名", p, 100), null);
            t.check();
            UpdateManifest.require(source == identity() && compatible(source) && target.build >= 25
                    && file.getCanonicalPath().startsWith("/data/"), "系统环境已变化");
            String problem = readiness();
            if (problem != null) throw new IOException(problem);
            return () -> handoff(target, file);
        });
    }

    // Serialized with onPause/back. Once Android starts preparing the reboot,
    // cancellation must never interrupt installPackage.
    private void handoff(UpdateManifest target, File file) {
        if (verified != target || !host.hasWindowFocus() || host.isFinishing() || host.isDestroyed()) {
            status = "安装已取消";
            return;
        }
        verified = null;
        handingOff = true;
        start("请求重启", t -> {
            try {
                RecoverySystem.installPackage(host, file);
            } catch (IOException | SecurityException failure) {
                throw new IOException("无法交给 Recovery，请检查升级权限和缓存");
            }
            throw new IOException("系统未重启，请查看 Recovery 诊断");
        });
    }

    private void clear() {
        verified = null;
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
