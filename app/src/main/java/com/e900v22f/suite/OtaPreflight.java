package com.e900v22f.suite;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.InterruptedIOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.Signature;
import java.security.cert.CertificateFactory;
import java.util.Arrays;
import java.util.HashSet;
import java.util.Set;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/** Android and the host test use the same fh8188-v1 device and package policy. */
final class OtaPreflight {
    static final long MIN_BUILD = 14, MAX_BUILD = 2100000000L, MAX_PACKAGE = 1024L << 20;
    static final String CHANNEL = "fh8188-v1", DEVICE = "p291_iptv";
    static final String FINGERPRINT = "S905L3S/p291_iptv/p291_iptv:9/PPR1/11.356350.01:userdebug/test-keys";
    static final String RECOVERY = "84deec9059f1d322107acbfa575516d3c865340f34310bd037dff3bbe7eb6c9e";
    static final String CERT_SHA = "5064ab1c9e30775ec60b0d879619f3270b657ca0b7cdb826400f45363ca33232";
    static final String BOOT = "4bc4bf6e684bd83b6274db25015c2ae8c70f7f9d69afa33f796556a5685b3c09";
    private static final String META = "META-INF/com/android/metadata", CERT = "META-INF/com/android/otacert";
    private static final String BINARY = "META-INF/com/google/android/update-binary", VINTF = "compatibility.zip";
    private static final Set<String> ENTRIES = new HashSet<>(Arrays.asList(
            META, META + ".sig", CERT, BINARY, VINTF, "system.img", "vendor.img"));
    private static final String HEADER = "ota-type=BLOCK\nota-required-cache=0\npre-device=" + DEVICE
            + "\npost-build=" + FINGERPRINT + "\npost-build-incremental=11.356350.01\npost-sdk-level=28\n"
            + "post-security-patch-level=2018-08-05\npost-timestamp=1717055604\nsuite-channel=" + CHANNEL
            + "\nsuite-mode=full-keep-data\nsuite-boot-sha256=" + BOOT + "\nsuite-recovery-sha256=" + RECOVERY + "\n";
    private OtaPreflight() {}

    static long decimal(String value, String label) throws IOException {
        if (value == null || !value.matches("[1-9][0-9]{0,9}")) throw new IOException(label + "无效");
        long v = Long.parseLong(value);
        require(v >= MIN_BUILD && v <= MAX_BUILD, label + "超出范围");
        return v;
    }

    static String hex(byte[] bytes) {
        StringBuilder result = new StringBuilder(bytes.length * 2);
        for (byte b : bytes) result.append(Character.forDigit((b >> 4) & 15, 16)).append(Character.forDigit(b & 15, 16));
        return result.toString();
    }

    private static void require(boolean ok, String message) throws IOException {
        if (!ok) throw new IOException(message);
    }

    private static byte[] control(ZipFile zip, String name, int limit) throws Exception {
        ZipEntry entry = zip.getEntry(name);
        require(entry != null && entry.getMethod() == ZipEntry.STORED && entry.getSize() > 0
                && entry.getSize() <= limit && entry.getSize() == entry.getCompressedSize(), "升级包控制文件异常");
        try (InputStream in = zip.getInputStream(entry)) {
            ByteArrayOutputStream result = new ByteArrayOutputStream();
            byte[] buffer = new byte[8192];
            int n;
            while ((n = in.read(buffer)) != -1) {
                require(result.size() + n <= limit, "控制文件超出限制");
                result.write(buffer, 0, n);
            }
            require(result.size() == entry.getSize(), "控制文件不完整");
            return result.toByteArray();
        }
    }

    private static String digest(byte[] bytes) throws Exception {
        return hex(MessageDigest.getInstance("SHA-256").digest(bytes));
    }

    private static void payload(ZipFile zip, String name, long size, String sha256, boolean expand) throws Exception {
        ZipEntry item = zip.getEntry(name);
        require(item != null && item.getSize() == size && item.getMethod() == ZipEntry.DEFLATED
                && item.getCompressedSize() > 0, name + " 分区格式或大小错误");
        if (!expand) return; // Whole ZIP signature and signed release digest checked at handoff. Recovery checks both expanded images.
        try (InputStream in = zip.getInputStream(item)) {
            MessageDigest hash = MessageDigest.getInstance("SHA-256");
            byte[] buffer = new byte[131072];
            int n;
            long total = 0;
            while ((n = in.read(buffer)) != -1) {
                if (Thread.currentThread().isInterrupted()) throw new InterruptedIOException("检查已取消");
                total += n;
                require(total <= size, "分区超出限制");
                hash.update(buffer, 0, n);
            }
            require(total == size && sha256.equals(hex(hash.digest())), name + " 分区摘要不符");
        }
    }

    static long inspect(File file, long current, long target, boolean expand) throws Exception {
        require(current >= MIN_BUILD && current <= MAX_BUILD, "无法确认本机构建号");
        require(!FirmwareIdentity.southUsb(current), "华南 Recovery 需先线刷迁移");
        require(file.isFile() && file.length() > 0 && file.length() <= MAX_PACKAGE, "升级包大小无效");
        try (ZipFile z = new ZipFile(file)) {
            require(z.size() == ENTRIES.size(), "升级包包含额外文件或重复条目");
            for (String name : ENTRIES) require(z.getEntry(name) != null, "升级包缺少必要文件");
            byte[] pem = control(z, CERT, 4096), raw = control(z, META, 4096);
            require(CERT_SHA.equals(digest(pem)), "OTA 证书不匹配");
            Signature signature = Signature.getInstance("SHA256withRSA");
            signature.initVerify(CertificateFactory.getInstance("X.509").generateCertificate(new ByteArrayInputStream(pem)));
            signature.update(raw);
            require(signature.verify(control(z, META + ".sig", 256)), "升级元数据签名不匹配");
            String spec = new String(raw, StandardCharsets.US_ASCII);
            require(spec.startsWith(HEADER), "机型、系统通道或 Recovery 不匹配");
            String[] lines = spec.substring(HEADER.length()).split("\n", -1);
            require(lines.length == 6 && lines[5].isEmpty() && lines[0].startsWith("suite-build="), "升级信息异常");
            long build = decimal(lines[0].substring("suite-build=".length()), "目标版本");
            require(!FirmwareIdentity.southUsb(build), "目标版本仅支持 USB 线刷");
            require(build > current, "不能重复安装或降级");
            require(target == 0 || build == target, "升级包版本与清单不一致");
            String[] names = {"updater", "vintf", "system", "vendor"};
            String[] hashes = new String[names.length];
            for (int i = 0; i < names.length; i++) {
                String prefix = "suite-" + names[i] + "-sha256=";
                require(lines[i+1].startsWith(prefix), "分区摘要缺失");
                hashes[i] = lines[i+1].substring(prefix.length());
                require(hashes[i].matches("[a-f0-9]{64}"), "分区摘要错误");
            }
            require(hashes[0].equals(digest(control(z, BINARY, 8 << 20)))
                    && hashes[1].equals(digest(control(z, VINTF, 256 << 10))), "升级程序或兼容性清单损坏");
            payload(z, "system.img", 805306368L, hashes[2], expand);
            payload(z, "vendor.img", 239673344L, hashes[3], expand);
            return build;
        }
    }
}
