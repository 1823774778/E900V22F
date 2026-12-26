package com.e900v22f.suite;

import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.widget.TextView;

import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.Reader;

import static com.e900v22f.suite.OtaPreflight.*;
import static com.e900v22f.suite.SettingsActivity.AMBER;
import static com.e900v22f.suite.SettingsActivity.AQUA;
import static com.e900v22f.suite.SettingsActivity.MIST;
import static com.e900v22f.suite.SettingsActivity.WHITE;

/**
 * Read-only recovery update information and a local OTA preflight.
 *
 * The firmware OTA is a recovery package, not an in-app download. The picker
 * only reads a user-selected local ZIP; this activity never copies, installs,
 * reboots, or writes a partition. Recovery still has to perform the signed
 * package verification and the actual update.
 */
public final class UpdateActivity extends TvPage {
    private static final int PICK_OTA = 9301;
    private TextView status;
    private Thread auditThread;

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        line("系统更新", 40, WHITE);
        line("E900V22F Suite · Recovery OTA", 20, AQUA);
        status = line("当前套件  " + appVersion(), 18, MIST);
        line("仅检查你手动选择的本地 ZIP；不会联网、缓存、安装、重启或写入分区。", 17, MIST);
        line("Recovery 仍须核验整包签名；当前使用公开测试密钥，不具备生产信任。", 17, AMBER);
        action("选择本地 recovery OTA", this::pickOta).requestFocus();
        action("查看设备与升级检查项", this::showChecks);
        action("返回", this::finish);
    }

    private void pickOta() {
        if (auditThread != null && auditThread.isAlive()) return;
        Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        intent.addCategory(Intent.CATEGORY_OPENABLE);
        intent.setType("application/zip");
        intent.putExtra(Intent.EXTRA_MIME_TYPES,
                new String[]{"application/zip", "application/octet-stream"});
        // Do not offer cloud/network providers: this flow is deliberately local-only.
        intent.putExtra(Intent.EXTRA_LOCAL_ONLY, true);
        try {
            startActivityForResult(intent, PICK_OTA);
        } catch (ActivityNotFoundException | SecurityException ignored) {
            status.setText("无法打开本地文件选择器，未检查。请在电脑上核对同版本文件摘要。");
        }
    }

    @Override protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode != PICK_OTA || resultCode != RESULT_OK || data == null) return;
        Uri uri = data.getData();
        if (uri == null || !"content".equals(uri.getScheme())) {
            status.setText("未选择本地文档，未进行检查。");
            return;
        }
        if (auditThread != null && auditThread.isAlive()) {
            status.setText("正在检查本地 OTA…");
            return;
        }
        status.setText("正在检查本地 OTA…");
        auditThread = new Thread(() -> {
            String result;
            try {
                result = inspect(uri);
            } catch (Exception e) {
                result = "拒绝 OTA\n" + safeMessage(e)
                        + "\n未缓存、未安装、未重启；请换用经过发布流程核验的 ZIP。";
            }
            final String message = result;
            runOnUiThread(() -> {
                if (!isFinishing() && !isDestroyed()) status.setText(message);
            });
        }, "e900-ota-preflight");
        auditThread.start();
    }

    @Override protected void onDestroy() {
        if (auditThread != null) auditThread.interrupt();
        super.onDestroy();
    }

    private void showChecks() {
        status.setText("设备  " + propertyOr("ro.product.device", Build.DEVICE)
                + "  ·  板号 " + Build.BOARD
                + "\nAndroid  " + Build.VERSION.RELEASE + "  ·  API " + Build.VERSION.SDK_INT
                + "\nSuite build  " + propertyOr("ro.e900v22f.build", "未提供")
                + "\n通道  " + propertyOr("ro.e900v22f.channel", "未提供")
                + "\n流程  选本地 ZIP → 看 SHA-256 与检查结果 → Recovery 再核验签名并手动确认\n"
                + "本页不会下载、缓存、安装、重启或写入分区。");
    }

    private String inspect(Uri uri) throws Exception {
        checkCurrentDevice();
        long currentBuild = decimal(propertyOr("ro.e900v22f.build", ""), "本机构建号");
        if (currentBuild < MIN_BUILD || currentBuild > MAX_BUILD) throw new IOException("本机构建号不匹配");
        String template = assetText("ota/updater-script.in").replace("\r\n", "\n");
        try (InputStream input = getContentResolver().openInputStream(uri)) {
            if (input == null) throw new IOException("无法读取所选文件");
            return inspectPackage(input, currentBuild, template);
        }
    }

    private void checkCurrentDevice() throws IOException {
        String device = propertyOr("ro.product.device", Build.DEVICE);
        if (!DEVICE.equals(device)) throw new IOException("设备不匹配: " + device);
        if (Build.VERSION.SDK_INT != 28) throw new IOException("仅接受 Android 9 / API 28 基线");
        String fingerprint = propertyOr("ro.build.fingerprint", Build.FINGERPRINT);
        if (!FINGERPRINT.equals(fingerprint)) throw new IOException("系统指纹不匹配");
        String channel = propertyOr("ro.e900v22f.channel", "");
        if (!CHANNEL.equals(channel)) throw new IOException("Suite 通道缺失或不匹配");
    }

    private String assetText(String name) throws IOException {
        StringBuilder text = new StringBuilder();
        try (Reader reader = new InputStreamReader(getAssets().open(name), ASCII)) {
            char[] buffer = new char[4096];
            int count;
            while ((count = reader.read(buffer)) != -1) text.append(buffer, 0, count);
        }
        return text.toString();
    }

    private static String safeMessage(Throwable error) {
        String message = error.getMessage();
        return message == null || message.length() == 0 ? error.getClass().getSimpleName() : message;
    }

    private static String propertyOr(String key, String fallback) {
        try {
            Class<?> type = Class.forName("android.os.SystemProperties");
            java.lang.reflect.Method get = type.getMethod("get", String.class, String.class);
            String value = (String) get.invoke(null, key, "");
            return value == null || value.length() == 0 ? fallback : value;
        } catch (Exception ignored) {
            return fallback;
        }
    }

    private String appVersion() {
        try {
            PackageInfo info = getPackageManager().getPackageInfo(getPackageName(), 0);
            return info.versionName + " (" + info.versionCode + ")";
        } catch (PackageManager.NameNotFoundException ignored) {
            return "未知";
        }
    }
}
