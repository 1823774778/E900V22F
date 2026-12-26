package com.e900v22f.suite;

import java.io.ByteArrayOutputStream;
import java.io.BufferedInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.Charset;
import java.security.MessageDigest;
import java.security.DigestInputStream;
import java.security.NoSuchAlgorithmException;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

/** Streaming structural checks shared between the TV and the host build. Not a signature verifier. */
final class OtaPreflight {
    private OtaPreflight() {}

    static final long MIN_BUILD = 10L;
    static final long MAX_BUILD = 2100000000L;
    private static final long MAX_SMALL_ENTRY = 2L * 1024L * 1024L;
    static final Charset ASCII = Charset.forName("US-ASCII");
    static final String DEVICE = "p291_iptv";
    static final String CHANNEL = "gxlx3-20240426";
    static final String FINGERPRINT =
            "E900V22F/E900V22F/E900V22F:9/PPR1.180610.011/20240426:userdebug/test-keys";
    private static final String MANUFACTURER = "SKYWORTH";
    private static final Set<String> EXPECTED_ENTRIES = new HashSet<>(Arrays.asList(
            "META-INF/com/google/android/update-binary",
            "META-INF/com/google/android/updater-script",
            "META-INF/com/android/otacert",
            "META-INF/com/android/metadata",
            "compatibility.zip",
            "system.transfer.list", "system.new.dat.br", "system.patch.dat",
            "vendor.transfer.list", "vendor.new.dat.br", "vendor.patch.dat",
            "META-INF/MANIFEST.MF", "META-INF/CERT.SF", "META-INF/CERT.RSA"));
    private static final Map<String, String> FIXED_SHA256 = new HashMap<>();

    static {
        FIXED_SHA256.put("META-INF/com/google/android/update-binary",
                "180d588c85baa0da690abb8ba206abd43778a03be6b27ad8b515185a67b1cc74");
        FIXED_SHA256.put("META-INF/com/android/otacert",
                "a4384ba815b9499a5ce349b4e33c1755278873fe2eac150a068823f526e6dbde");
        FIXED_SHA256.put("compatibility.zip",
                "18d6149c53ffd7272c9329cbb6fb06d697d1112b7f43465f4af511ef7504ceb6");
    }

    // Hash exactly the stream being checked (including the central directory
    // and signature comment). Do not re-open a potentially changing document.
    static String inspectPackage(InputStream input, long currentBuild, String template) throws Exception {
        MessageDigest digest = MessageDigest.getInstance("SHA-256");
        Map<String, byte[]> small = new LinkedHashMap<>();
        Set<String> names = new HashSet<>();
        try (DigestInputStream source = new DigestInputStream(new BufferedInputStream(input, 65536), digest);
             ZipInputStream zip = new ZipInputStream(source)) {
            ZipEntry entry;
            while ((entry = zip.getNextEntry()) != null) {
                String name = entry.getName();
                if (!EXPECTED_ENTRIES.contains(name)) throw new IOException("含非保数据包条目");
                if (!names.add(name)) throw new IOException("ZIP 含重复条目: " + name);
                if (name.endsWith(".new.dat.br")) {
                    if (entry.getMethod() != ZipEntry.STORED) {
                        throw new IOException(name + " 必须使用 STORED");
                    }
                    long size = drain(zip, ((name.startsWith("system.") ? 1280L : 320L) + 1) << 20);
                    if (size <= 0) throw new IOException(name + " 为空");
                } else {
                    byte[] data = readEntry(zip, FIXED_SHA256.containsKey(name) ? MAX_SMALL_ENTRY : 65536);
                    if (data.length == 0 && !name.endsWith(".patch.dat")) throw new IOException(name + " 为空");
                    small.put(name, data);
                }
                zip.closeEntry();
            }
            drain(source, 1L << 20);
        }
        if (!names.equals(EXPECTED_ENTRIES)) {
            Set<String> missing = new HashSet<>(EXPECTED_ENTRIES);
            missing.removeAll(names);
            throw new IOException("缺少条目: " + missing);
        }

        for (Map.Entry<String, String> fixed : FIXED_SHA256.entrySet()) {
            byte[] data = small.get(fixed.getKey());
            if (data == null || !fixed.getValue().equals(sha256(data))) {
                throw new IOException("固定依赖 SHA-256 不匹配: " + fixed.getKey());
            }
        }
        String metadata = ascii(small.get("META-INF/com/android/metadata"));
        Map<String, String> values = parseMetadata(metadata);
        long build = decimal(values.get("suite-build"), "suite-build");
        if (build < MIN_BUILD || build > MAX_BUILD) throw new IOException("suite-build 超出允许范围");
        if (build <= currentBuild) throw new IOException("不是升级包: suite-build <= 本机 build");
        checkMetadata(values, metadata, build);

        String systemList = ascii(small.get("system.transfer.list"));
        String vendorList = ascii(small.get("vendor.transfer.list"));
        if (!"4\n327680\n0\n0\nnew 2,0,327680\n".equals(systemList)) {
            throw new IOException("system.transfer.list 不符合全量 keep-data 策略");
        }
        if (!"4\n81920\n0\n0\nnew 2,0,81920\n".equals(vendorList)) {
            throw new IOException("vendor.transfer.list 不符合全量 keep-data 策略");
        }
        if (small.get("system.patch.dat").length != 0 || small.get("vendor.patch.dat").length != 0) {
            throw new IOException("patch.dat 必须为空");
        }
        String script = ascii(small.get("META-INF/com/google/android/updater-script"));
        String expectedScript = template.replace("@BUILD@", Long.toString(build))
                .replace("@SYSTEM@", values.get("suite-system-sha1"))
                .replace("@VENDOR@", values.get("suite-vendor-sha1"));
        if (!expectedScript.equals(script)) throw new IOException("updater-script 与本地 keep-data 模板不一致");

        String hash = hex(digest.digest());
        return "脚本与条目符合保数据格式，未验证签名和分区内容。构建 " + currentBuild + " → " + build
                + "\nSHA-256    " + hash.substring(0, 32) + "\n                    " + hash.substring(32)
                + "\n请与可信发布清单逐位比对并备份。不一致请停止；仅由匹配的 Recovery 手动验签升级。";
    }

    private static void checkMetadata(Map<String, String> values, String raw, long build) throws IOException {
        String expected = "ota-type=BLOCK\n"
                + "ota-required-cache=0\n"
                + "pre-device=" + DEVICE + "\n"
                + "post-build=" + FINGERPRINT + "\n"
                + "post-build-incremental=1.0.0\n"
                + "post-sdk-level=28\n"
                + "post-security-patch-level=2018-08-05\n"
                + "post-timestamp=1714103048\n"
                + "product_chipId=L3\n"
                + "product_device=" + DEVICE + "\n"
                + "product_manufacturer=" + MANUFACTURER + "\n"
                + "suite-channel=" + CHANNEL + "\n"
                + "suite-mode=full-keep-data\n"
                + "suite-build=" + build + "\n"
                + "suite-system-sha1=" + values.get("suite-system-sha1") + "\n"
                + "suite-vendor-sha1=" + values.get("suite-vendor-sha1") + "\n";
        if (!expected.equals(raw)) throw new IOException("metadata 顺序或值不符合策略");
        if (!hex40(values.get("suite-system-sha1")) || !hex40(values.get("suite-vendor-sha1"))) {
            throw new IOException("metadata 的 system/vendor SHA-1 无效");
        }
    }

    private static Map<String, String> parseMetadata(String raw) throws IOException {
        if (!raw.endsWith("\n")) throw new IOException("metadata 缺少结尾换行");
        Map<String, String> result = new LinkedHashMap<>();
        for (String line : raw.split("\n", -1)) {
            if (line.length() == 0) continue;
            int split = line.indexOf('=');
            if (split <= 0 || split == line.length() - 1 || result.put(line.substring(0, split),
                    line.substring(split + 1)) != null) {
                throw new IOException("metadata 含重复或无效字段");
            }
        }
        return result;
    }

    private static byte[] readEntry(InputStream input, long max) throws IOException {
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        byte[] buffer = new byte[8192];
        long total = 0;
        int count;
        while ((count = input.read(buffer)) != -1) {
            total += count;
            if (total > max) throw new IOException("ZIP 条目过大");
            output.write(buffer, 0, count);
        }
        return output.toByteArray();
    }

    private static long drain(InputStream input, long max) throws IOException {
        byte[] buffer = new byte[65536];
        long total = 0;
        int count;
        while ((count = input.read(buffer)) != -1) {
            if (Thread.currentThread().isInterrupted()) throw new IOException("检查已取消");
            total += count;
            if (total > max) throw new IOException("payload 过大");
        }
        return total;
    }

    private static String sha256(byte[] bytes) throws NoSuchAlgorithmException {
        MessageDigest digest = MessageDigest.getInstance("SHA-256");
        return hex(digest.digest(bytes));
    }

    private static String ascii(byte[] bytes) throws IOException {
        if (bytes == null) throw new IOException("缺少控制文件");
        String text = new String(bytes, ASCII);
        for (int i = 0; i < text.length(); i++) {
            if (text.charAt(i) > 0x7f) throw new IOException("控制文件不是 ASCII");
        }
        return text;
    }

    static long decimal(String value, String label) throws IOException {
        if (value == null || !value.matches("[0-9]+")) throw new IOException(label + " 不是十进制");
        try {
            return Long.parseLong(value);
        } catch (NumberFormatException e) {
            throw new IOException(label + " 超出范围", e);
        }
    }

    private static boolean hex40(String value) {
        return value != null && value.matches("[0-9a-f]{40}");
    }

    private static String hex(byte[] bytes) {
        StringBuilder result = new StringBuilder(bytes.length * 2);
        for (byte value : bytes) result.append(String.format("%02x", value & 0xff));
        return result.toString();
    }
}
