package cn.tide.tv;

import android.os.SystemClock;
import android.provider.Settings;
import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.UUID;
import org.json.JSONException;
import org.json.JSONObject;

/** Each activity can have one pending operation. A response belongs only to its original target. */
final class PermissionRequest {
    private final HarborActivity host;
    private String lastPackage;
    private int lastUid;
    private long received;
    private JSONObject snapshot;
    private boolean busy;

    PermissionRequest(HarborActivity host) { this.host = host; }

    void invalidate() { lastPackage = null; snapshot = null; }

    JSONObject read(String pkg, int uid) {
        if (pkg.equals(lastPackage) && uid == lastUid && SystemClock.elapsedRealtime() - received < 30000)
            return snapshot;
        if (!busy) request(pkg, uid, "INSPECT", true);
        return null;
    }

    boolean pending() { return busy; }

    void request(String pkg, int uid, String op, boolean grant) {
        boolean inspect = "INSPECT".equals(op);
        if (busy) {
            if (!inspect) host.tip("请等待上次操作完成");
            return;
        }
        if (android.os.Process.myUid() >= 100000 || !Device.unlocked(host)) {
            if (!inspect) host.tip("仅支持已解锁的主用户");
            return;
        }
        File key = new File(host.getFilesDir(), "permission.request");
        String token = UUID.randomUUID().toString();
        String value = token + ":" + uid + ":" + pkg + ":" + op + ":" + (grant ? "allow" : "ignore");
        byte[] data = (value + "\n").getBytes(StandardCharsets.UTF_8);
        try {
            long age = System.currentTimeMillis() - key.lastModified();
            if (key.exists() && age >= 0 && age < 12000) {
                if (!inspect) host.tip("请等待上次操作完成");
                else host.page.postDelayed(host::redraw, 800);
                return;
            }
            if (data.length > 512 || op.contains(":") || op.contains("\n")) throw new IOException();
            File temp = new File(host.getFilesDir(), "permission.tmp");
            Files.write(temp.toPath(), data);
            if (!temp.renameTo(key)) throw new IOException();
        } catch (SecurityException | IOException denied) {
            host.tip("当前固件不支持授权");
            return;
        }
        busy = true;
        if (!inspect) host.tip("正在核对授权…");
        host.page.postDelayed(new Runnable() {
            int tries;
            @Override public void run() {
                String result = Settings.Global.getString(host.getContentResolver(), "tide_write_result");
                boolean success = token.equals(result);
                if (!success && !("failed-" + token).equals(result) && ++tries < 30) {
                    host.page.postDelayed(this, 400);
                    return;
                }
                busy = false;
                try {
                    if (key.exists() && java.util.Arrays.equals(data, Files.readAllBytes(key.toPath()))) key.delete();
                } catch (IOException ignored) { }
                invalidate();
                if (success || inspect) {
                    lastPackage = pkg;
                    lastUid = uid;
                    received = SystemClock.elapsedRealtime();
                    if (success) snapshot = consume(token);
                }
                if (host.isDestroyed() || host.isFinishing()) return;
                if (!inspect) host.tip(success ? "已回读并确认权限变更" : "未能确认变更，请核对实际状态");
                host.redraw();
            }
        }, 400);
    }

    private JSONObject consume(String token) {
        try {
            String raw = Settings.Global.getString(host.getContentResolver(), SystemAccess.SNAPSHOT);
            if (raw == null) return null;
            JSONObject result = new JSONObject(raw);
            if (!token.equals(result.optString("token"))) return null;
            try { Settings.Global.putString(host.getContentResolver(), SystemAccess.SNAPSHOT, null); }
            catch (SecurityException ignored) { }
            return result;
        } catch (JSONException | SecurityException unavailable) { return null; }
    }
}
