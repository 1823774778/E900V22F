package com.e900v22f.suite;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.HashMap;
import java.util.Map;

/** Read only immutable firmware files. An APK update in /data must never change the ROM build. */
final class FirmwareIdentity {
    static final String MARKER = "etc/e900v22f-ota.prop";
    static final String PRELOAD = "priv-app/E900V22FSuite/E900V22FSuite.apk";
    private static final String BUILD = "ro.e900v22f.build", CHANNEL = "ro.e900v22f.channel",
            RECOVERY = "ro.e900v22f.recovery";
    private FirmwareIdentity() {}

    static long read(File system) throws Exception {
        File marker = new File(system, MARKER);
        if (marker.exists()) return properties(marker, true);
        File props = new File(system, "build.prop");
        if (props.canRead()) return properties(props, false);
        // Published #16 and #17 inherited root-only 0600 build.prop. Pin the exact
        // preloads in their system.img, even if the running Suite is a newer overlay.
        File apk = new File(system, PRELOAD);
        require(apk.isFile() && apk.length() == 52951709L, "无法确认旧版系统标识");
        MessageDigest hash = MessageDigest.getInstance("SHA-256");
        try (FileInputStream in = new FileInputStream(apk)) {
            byte[] buffer = new byte[131072];
            int count;
            while ((count = in.read(buffer)) != -1) hash.update(buffer, 0, count);
        }
        StringBuilder hex = new StringBuilder(64);
        for (byte b : hash.digest()) hex.append(Character.forDigit((b >> 4) & 15, 16)).append(Character.forDigit(b & 15, 16));
        return legacy(hex.toString());
    }

    static long legacy(String digest) throws IOException {
        if ("5d037070c59c3033e7a4fad170dc507a2662ba22332779a842ae0407fe9d7ba2".equals(digest)) return 16;
        if ("9afec3a0d5609dbce627cd612f1635f0f80d9128158be765f285fd9a524a3e46".equals(digest)) return 17;
        throw new IOException("无法匹配本项目的旧版系统镜像");
    }

    private static long properties(File file, boolean marker) throws IOException {
        require(file.isFile() && file.length() > 0 && file.length() <= (marker ? 512 : 65536), "系统标识大小异常");
        Map<String,String> props = new HashMap<>();
        try (BufferedReader reader = new BufferedReader(new InputStreamReader(
                new FileInputStream(file), StandardCharsets.ISO_8859_1))) {
            String line;
            while ((line = reader.readLine()) != null) {
                int cut = line.indexOf('=');
                String k = cut > 0 ? line.substring(0, cut).trim() : "";
                if (!BUILD.equals(k) && !CHANNEL.equals(k) && !RECOVERY.equals(k)) {
                    require(!marker, "系统标识包含多余字段");
                    continue;
                }
                require(props.put(k, line.substring(cut + 1).trim()) == null, "系统标识字段重复");
            }
        }
        boolean south = "fh8188-south-usb".equals(props.get(CHANNEL));
        require(south || "fh8188-v1".equals(props.get(CHANNEL)), "固件通道不匹配");
        require(south ? "e94aca7059bb9b8db78cd37b555fa5583a124ad0127512d87b0b87928bceb847".equals(props.get(RECOVERY)) : "84deec9059f1d322107acbfa575516d3c865340f34310bd037dff3bbe7eb6c9e".equals(props.get(RECOVERY)),
                "Recovery 标识不匹配");
        String value = props.get(BUILD);
        require(value != null && value.matches("[1-9][0-9]{0,9}"), "构建号无效");
        long build = Long.parseLong(value);
        require(build >= (south ? 28 : 14) && build <= 2100000000L, "构建号超出范围");
        return build;
    }

    private static void require(boolean valid, String message) throws IOException {
        if (!valid) throw new IOException(message);
    }
}
