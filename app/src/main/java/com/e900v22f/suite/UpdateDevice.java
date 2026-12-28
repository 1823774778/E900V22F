package com.e900v22f.suite;

import android.content.Context;
import android.content.Intent;
import android.os.Build;
import android.os.UserManager;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileInputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.HashMap;
import java.util.Map;
import java.util.zip.ZipFile;

/** Read firmware identity from the read-only system image, never from APK versionCode, intent extras or network. */
final class UpdateDevice {
    static final String ACTION = "android.settings.SYSTEM_UPDATE_SETTINGS";
    private static final String BUILD = "ro.e900v22f.build", CHANNEL = "ro.e900v22f.channel",
            RECOVERY = "ro.e900v22f.recovery";
    private static volatile long cached;
    private UpdateDevice() {}

    static long current(Context c) {
        if (!SystemRoutes.system(c.getApplicationInfo()) || Build.VERSION.SDK_INT != 28
                || !OtaPreflight.DEVICE.equals(Build.DEVICE) || !OtaPreflight.FINGERPRINT.equals(Build.FINGERPRINT)) return 0;
        try {
            UserManager users = c.getSystemService(UserManager.class);
            if (users == null || !users.isSystemUser() || !users.isUserUnlocked()) return 0;
            if (cached != 0) return cached;
            Map<String,String> props = new HashMap<>();
            try (BufferedReader reader = new BufferedReader(new InputStreamReader(
                    new FileInputStream("/system/build.prop"), StandardCharsets.ISO_8859_1))) {
                String line;
                while ((line = reader.readLine()) != null) {
                    int cut = line.indexOf('=');
                    if (cut <= 0) continue;
                    String k = line.substring(0, cut).trim();
                    if (!BUILD.equals(k) && !CHANNEL.equals(k) && !RECOVERY.equals(k)) continue;
                    if (props.put(k, line.substring(cut+1).trim()) != null) return 0;
                }
            }
            long build = OtaPreflight.decimal(props.get(BUILD), "当前版本");
            if (!UpdateManifest.matches(props.get(CHANNEL), Build.FINGERPRINT, Build.DEVICE, Build.VERSION.SDK_INT, build)
                    || !OtaPreflight.RECOVERY.equals(props.get(RECOVERY))) return 0;
            try (ZipFile trust = new ZipFile("/system/etc/security/otacerts.zip")) {
                if (trust.size() != 1 || trust.getEntry("ota.x509.pem") == null) return 0;
                byte[] key = UpdateTransfer.read(trust.getInputStream(trust.getEntry("ota.x509.pem")), 4096);
                if (!OtaPreflight.CERT_SHA.equals(OtaPreflight.hex(MessageDigest.getInstance("SHA-256").digest(key)))) return 0;
            }
            cached = build;
            return build;
        } catch (Exception unsupported) { return 0; }
    }

    static boolean supported(Context c) {
        try {
            return current(c) != 0 && SystemRoutes.has(c, "android.permission.RECOVERY")
                    && SystemRoutes.has(c, "android.permission.REBOOT")
                    && SystemRoutes.has(c, "android.permission.ACCESS_CACHE_FILESYSTEM")
                    && SystemRoutes.has(c, "android.permission.INTERNET") && c.getSystemService("recovery") != null
                    && new File("/cache/recovery").canWrite();
        } catch (RuntimeException ignored) { return false; }
    }

    static Intent picker(Context c) {
        return SystemRoutes.external(c, new Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE)
                .setType("application/zip").putExtra(Intent.EXTRA_LOCAL_ONLY, true)
                .putExtra(Intent.EXTRA_MIME_TYPES, new String[]{"application/zip", "application/octet-stream"}));
    }
}
