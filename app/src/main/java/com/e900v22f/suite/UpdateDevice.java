package com.e900v22f.suite;

import android.content.Context;
import android.content.Intent;
import android.os.Build;
import android.os.UserManager;
import android.util.Log;

import java.io.File;
import java.io.IOException;

/** Only the OTA worker may inspect firmware files. Recheck mutable install conditions at handoff. */
final class UpdateDevice {
    static final String ACTION = "android.settings.SYSTEM_UPDATE_SETTINGS";
    private static final String TAG = "E900Update";
    private static final File SYSTEM = new File("/system");
    private static final File CACHE = new File("/cache/recovery");
    private static volatile long cached;
    private UpdateDevice() {}

    static final class Status {
        final long build;
        final String issue;
        Status(long build, String issue) { this.build = build; this.issue = issue; }
        boolean canInstall() { return build > 0 && issue == null; }
    }

    static Status inspect(Context c) {
        try {
            if (Build.VERSION.SDK_INT != 28 || !OtaPreflight.DEVICE.equals(Build.DEVICE)
                    || !OtaPreflight.FINGERPRINT.equals(Build.FINGERPRINT))
                return new Status(0, "系统版本、机型或指纹不匹配。仅支持本项目的 Android 9 / 8188 固件。");
            if (!SystemRoutes.system(c.getApplicationInfo()))
                return new Status(0, "设置未预装在此固件中。单装 APK 不能更换 Recovery 或切换通道。");
            UserManager users = c.getSystemService(UserManager.class);
            if (users == null || !users.isSystemUser() || !users.isUserUnlocked())
                return new Status(0, "请在主用户解锁后重新检查。");
            long build = cached;
            if (build == 0) {
                build = FirmwareIdentity.read(SYSTEM);
                FirmwareIdentity.verifyTrust(new File(SYSTEM, "etc/security/otacerts.zip"));
                cached = build;
            }
            return new Status(build, installIssue(c));
        } catch (Exception unavailable) {
            Log.w(TAG, "Cannot verify firmware identity", unavailable);
            String detail = unavailable.getClass() == IOException.class ? unavailable.getMessage() : null;
            return new Status(0, detail == null ? "无法读取系统版本标识或更新证书，请核对固件来源。" : detail);
        }
    }

    private static String installIssue(Context c) {
        try {
            for (String name : new String[]{"RECOVERY", "REBOOT", "ACCESS_CACHE_FILESYSTEM", "INTERNET"}) {
                if (!SystemRoutes.has(c, "android.permission." + name)) return "设置缺少系统权限 " + name + "。";
            }
            if (c.getSystemService("recovery") == null) return "系统 Recovery 服务不可用。";
            if (!CACHE.isDirectory() || !CACHE.canWrite() || !CACHE.canExecute())
                return "系统更新缓存目录 /cache/recovery 不可写或未挂载，请重启后重试。";
            return null;
        } catch (RuntimeException unavailable) {
            Log.w(TAG, "Recovery unavailable", unavailable);
            return "无法检查 Recovery 服务或缓存分区。";
        }
    }

    static boolean ready(Context c, long expected) {
        Status status = inspect(c);
        return status.canInstall() && status.build == expected;
    }

    static Intent picker(Context c) {
        return SystemRoutes.external(c, new Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE)
                .setType("application/zip").putExtra(Intent.EXTRA_LOCAL_ONLY, true)
                .putExtra(Intent.EXTRA_MIME_TYPES, new String[]{"application/zip", "application/octet-stream"}));
    }
}
