package com.e900v22f.suite;

import org.json.JSONObject;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.KeyFactory;
import java.security.Signature;
import java.security.spec.X509EncodedKeySpec;

/** A signed release selects a build number, never a download host or an arbitrary file name. */
final class UpdateManifest {
    static final String REPOSITORY = "1823774778/E900V22F";
    static final String RELEASES = "https://github.com/" + REPOSITORY + "/releases/";
    static final int MAX_MANIFEST = 32768;
    static final int SIGNATURE_SIZE = 384;

    final long build, size;
    final String version, notes, sha256, url;

    static boolean matches(String channel, String fingerprint, String device, int sdk, long build) {
        if (sdk != 28 || !OtaPreflight.DEVICE.equals(device) || build > OtaPreflight.MAX_BUILD) return false;
        return OtaPreflight.CHANNEL.equals(channel) && OtaPreflight.FINGERPRINT.equals(fingerprint)
                && build >= OtaPreflight.MIN_BUILD && !FirmwareIdentity.southUsb(build);
    }

    static UpdateManifest verify(byte[] document, byte[] signature, byte[] key, String channel) throws Exception {
        require(document.length > 0 && document.length <= MAX_MANIFEST && signature.length == SIGNATURE_SIZE,
                "更新清单或签名长度异常");
        Signature verifier = Signature.getInstance("SHA256withRSA");
        verifier.initVerify(KeyFactory.getInstance("RSA").generatePublic(new X509EncodedKeySpec(key)));
        verifier.update(document);
        require(verifier.verify(signature), "发布签名不匹配，请稍后检查更新");
        return new UpdateManifest(new JSONObject(new String(document, StandardCharsets.UTF_8)), channel);
    }

    private UpdateManifest(JSONObject root, String channel) throws Exception {
        require(root.getInt("schema") == 1 && REPOSITORY.equals(root.getString("repo")), "清单来源或版本不匹配");
        build = root.getLong("build");
        String tag = (build >= 25 ? "ota-build-" : "suite-build-") + build;
        require(build >= OtaPreflight.MIN_BUILD && build <= OtaPreflight.MAX_BUILD && tag.equals(root.getString("tag"))
                && root.getString("commit").matches("[a-f0-9]{40}"), "发布版本无效");
        version = root.getString("suiteVersion");
        require(version.matches("[0-9]{1,5}\\.[0-9]{1,5}\\.[0-9]{1,5}"), "套件版本无效");
        require(OtaPreflight.CHANNEL.equals(channel), "未知固件通道");
        JSONObject target = root.getJSONObject("channels").getJSONObject(channel);
        require(channel.equals(target.getString("channel")) && OtaPreflight.RECOVERY.equals(target.getString("recoverySha256"))
                && OtaPreflight.BOOT.equals(target.getString("bootSha256")) && matches(channel, target.getString("fingerprint"),
                target.getString("device"), target.getInt("sdk"), build), "更新与底包不匹配");
        String file = "E900V22F-Suite-OTA.zip";
        require(file.equals(target.getString("file")) && "full-keep-data"
                .equals(target.getString("mode")), "不支持此更新类型");
        size = target.getLong("size");
        sha256 = target.getString("sha256");
        notes = target.getString("notes");
        require(size > 0 && size <= OtaPreflight.MAX_PACKAGE && sha256.matches("[a-f0-9]{64}"),
                "发布文件的长度或校验值无效");
        require(!notes.trim().isEmpty() && notes.length() <= 1200, "更新日志无效");
        url = RELEASES + "download/" + tag + "/" + file;
    }

    static void require(boolean value, String message) throws IOException {
        if (!value) throw new IOException(message);
    }
}
