package cn.tide.tv;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.PowerManager;
import android.os.RecoverySystem;
import android.os.SystemClock;

import org.json.JSONObject;

import java.io.File;
import java.io.IOException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** A foreground service owns the private partial file, independent of the settings screen. */
public final class UpdateService extends Service {
    static final String CHECK = "check", FETCH = "fetch", PAUSE = "pause", CLEAR = "clear", INSTALL = "install";
    static final String CHANNEL_ID = "firmware";
    private static final int NOTIFICATION = 880;
    private static final ExecutorService IO = Executors.newSingleThreadExecutor();
    private final Handler main = new Handler(Looper.getMainLooper());
    private SharedPreferences state;
    private NotificationManager notices;
    private volatile ReleaseLink transfer;
    private volatile boolean paused;
    private boolean running;
    private int newestId;
    private long lastUpdate;
    private long previousBytes;
    private static volatile String active = "";

    static synchronized SharedPreferences state(Context c) {
        SharedPreferences prefs = c.getSharedPreferences("tide-os", MODE_PRIVATE);
        if (!prefs.getBoolean("akams.initialized", false)) {
            SharedPreferences.Editor edit = prefs.edit().remove("directory").remove("syncTime");
            String prior = prefs.getString("mirror", "");
            if (!prior.isEmpty()) {
                try {
                    String snapshot = SpeechFiles.text(c, "akams-hosts.txt");
                    if (!MirrorDirectory.fromCache(snapshot).contains(prior)) edit.remove("mirror");
                } catch (java.io.IOException unavailable) {
                    edit.remove("mirror");
                }
            }
            edit.putBoolean("akams.initialized", true).apply();
        }
        if (!TidePackage.CHANNEL.equals(prefs.getString("channel", ""))) {
            prefs.edit().remove("ticket").remove("digest").remove("target").remove("verified")
                    .remove("version").remove("notes").remove("message").remove("size").remove("bytes")
                    .putString("channel", TidePackage.CHANNEL).apply();
        }
        if (!prefs.contains("mirror")) prefs.edit().putString("mirror", MirrorDirectory.DEFAULT).apply();
        return prefs;
    }
    static boolean busy() { return !active.isEmpty(); }
    static boolean canPause() { return FETCH.equals(active); }

    static void request(Context c, String action) {
        Intent command = new Intent(c, UpdateService.class).setAction(action);
        command.putExtra("expected", state(c).getString("digest", ""));
        try {
            c.startForegroundService(command);
        } catch (RuntimeException blocked) {
            SeaActivity.notice(c, "无法启动更新，请重新进入设置");
        }
    }

    @Override public IBinder onBind(Intent intent) { return null; }

    @Override public void onCreate() {
        super.onCreate();
        state = state(this);
        notices = getSystemService(NotificationManager.class);
        notices.createNotificationChannel(new NotificationChannel(CHANNEL_ID, "系统更新", NotificationManager.IMPORTANCE_LOW));
    }

    private Notification notification(String text, int percent, boolean ongoing) {
        Intent open = new Intent(this, UpdatesActivity.class).addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP);
        PendingIntent tap = PendingIntent.getActivity(this, 0, open, PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
        Notification.Builder note = new Notification.Builder(this, CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_upgrade).setContentTitle("潮汐系统更新").setContentText(text)
                .setOnlyAlertOnce(true).setOngoing(ongoing).setContentIntent(tap).setAutoCancel(!ongoing);
        if (ongoing) note.setProgress(100, Math.max(0, percent), percent < 0);
        if (ongoing && canPause()) {
            Intent pause = new Intent(this, UpdateService.class).setAction(PAUSE);
            PendingIntent button = PendingIntent.getService(this, 1, pause, PendingIntent.FLAG_IMMUTABLE);
            note.addAction(new Notification.Action.Builder(android.graphics.drawable.Icon.createWithResource(this,
                    R.drawable.ic_down), "暂停", button).build());
        }
        return note.build();
    }

    @Override public int onStartCommand(Intent command, int flags, int startId) {
        newestId = startId;
        String action = command == null ? "" : command.getAction();
        if (running) {
            if (PAUSE.equals(action) && canPause()) {
                paused = true;
                ReleaseLink call = transfer;
                if (call != null) call.cancel();
            }
            return START_NOT_STICKY;
        }
        if (!CHECK.equals(action) && !FETCH.equals(action) && !INSTALL.equals(action) && !CLEAR.equals(action)) {
            startForeground(NOTIFICATION, notification("没有正在进行的任务", -1, true));
            stopForeground(true);
            stopSelf(startId);
            return START_NOT_STICKY;
        }
        String expected = command.getStringExtra("expected");
        String route = state.getString("mirror", "");
        running = true;
        paused = false;
        active = action;
        startForeground(NOTIFICATION, notification("正在准备更新", -1, true));
        IO.execute(() -> execute(action, expected, route));
        return START_NOT_STICKY;
    }

    private void execute(String action, String expected, String route) {
        String result;
        PowerManager.WakeLock lock = getSystemService(PowerManager.class)
                .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "Tide:Firmware");
        try {
            lock.acquire(90 * 60 * 1000L);
            transfer = new ReleaseLink(route);
            state.edit().putLong("rate", 0).apply();
            if (CLEAR.equals(action)) {
                clear();
                result = "已清理升级缓存";
            } else {
                int installed = identity();
                if (CHECK.equals(action)) result = discover(installed);
                else result = process(installed, INSTALL.equals(action), expected);
            }
        } catch (Exception failure) {
            if (paused) result = "下载已暂停，可继续下载";
            else if (failure instanceof UpdateProblem) result = failure.getMessage();
            else if (CHECK.equals(action)) result = "检查失败，请检查网络、签名或切换下载线路";
            else if (INSTALL.equals(action)) result = "未能进入 Recovery，请检查安装权限及固件版本";
            else result = "下载中断，可切换线路后继续";
        } finally {
            transfer = null;
            if (lock.isHeld()) lock.release();
        }
        String message = result;
        state.edit().putString("message", message).putLong("rate", 0).commit();
        main.post(() -> {
            active = "";
            running = false;
            stopForeground(true);
            if (FETCH.equals(action)) notices.notify(NOTIFICATION, notification(message, -1, false));
            stopSelfResult(newestId);
        });
    }

    private int identity() throws UpdateProblem {
        int number = TidePackage.installed();
        if (number == 0 || Build.VERSION.SDK_INT != 28 || !TidePackage.DEVICE.equals(Build.DEVICE)
                || !TidePackage.FINGERPRINT.equals(Build.FINGERPRINT)) {
            throw new UpdateProblem("需要匹配的 8188 固件与 Recovery");
        }
        return number;
    }

    private File file() { return new File(getNoBackupFilesDir(), "tide-update.zip"); }

    private void clear() throws IOException {
        if (file().exists() && !file().delete()) throw new UpdateProblem("升级缓存清理失败");
        save(state.edit().remove("ticket").remove("target").remove("digest").remove("version")
                .remove("notes").remove("size").remove("bytes").remove("verified"));
    }

    private static void save(SharedPreferences.Editor editor) throws UpdateProblem {
        if (!editor.commit()) throw new UpdateProblem("无法保存更新状态，请检查剩余空间");
    }

    private void progress(String message, long bytes, long rate, int percent) {
        state.edit().putString("message", message).putLong("bytes", bytes).putLong("rate", rate).apply();
        notices.notify(NOTIFICATION, notification(message, percent, true));
    }

    private String discover(int installed) throws Exception {
        progress("正在检查可用版本", file().length(), 0, -1);
        JSONObject report = new JSONObject(transfer.report());
        int number = report.getInt("build");
        if (!TidePackage.CHANNEL.equals(report.getString("channel"))
                || !TidePackage.RECOVERY.equals(report.optString("recovery_sha256")) || number < 1 || number > 2100000000)
            throw new UpdateProblem("更新通道不匹配");
        int previous = state.getInt("target", 0);
        if (previous != 0 && previous <= installed) {
            clear();
            previous = 0;
        }
        if (number <= installed || number < previous || !report.optBoolean("tide_ota", false)) {
            if (previous > installed) return "保留已获取的升级包信息";
            return number <= installed ? "当前已是最新版本" : "该版本仅提供 USB 镜像";
        }
        String envelope = transfer.ticket(number);
        TidePackage update = TidePackage.parse(envelope, installed, number);
        if (!update.hash.equals(state.getString("digest", ""))) clear();
        boolean ready = state.getBoolean("verified", false) && file().length() == update.size;
        save(state.edit().putString("ticket", envelope).putString("version", update.version).putBoolean("verified", ready)
                .putInt("target", number).putString("digest", update.hash).putString("notes", update.notes)
                .putLong("size", update.size).putLong("bytes", file().length()));
        return ready ? "升级包已就绪" : "发现新版本，可后台下载";
    }

    private String process(int installed, boolean installing, String expected) throws Exception {
        TidePackage update = TidePackage.parse(state.getString("ticket", ""), installed, state.getInt("target", 0));
        if (!update.hash.equals(expected)) throw new UpdateProblem("版本已变化，请重新确认");
        if (installing && (!state.getBoolean("verified", false) || file().length() != update.size)) {
            save(state.edit().putBoolean("verified", false).putLong("bytes", file().length()));
            throw new UpdateProblem("请先下载完整的升级包");
        }
        if (!installing) download(update);
        active = "verify";
        if (paused) return "下载已暂停，可继续下载";
        progress(installing ? "正在执行安装前复核" : "正在验证签名及分区", update.size, 0, -1);
        try {
            update.inspect(file());
            RecoverySystem.verifyPackage(file(), null, TidePackage.TRUST);
        } catch (Exception badPackage) {
            if (file().exists() && !file().delete()) throw new UpdateProblem("校验失败，请清理升级缓存");
            save(state.edit().putBoolean("verified", false).putLong("bytes", 0));
            throw new UpdateProblem("校验失败，已移除损坏的升级包");
        }
        save(state.edit().putBoolean("verified", true).putLong("bytes", update.size));
        if (!installing) return "校验通过，等待确认安装";
        if (identity() != installed || !Device.unlocked(this)) throw new UpdateProblem("请解锁后重新确认安装");
        for (String permission : new String[]{"RECOVERY", "REBOOT", "ACCESS_CACHE_FILESYSTEM"}) {
            if (checkSelfPermission("android.permission." + permission) != PackageManager.PERMISSION_GRANTED)
                throw new UpdateProblem("缺少系统升级授权，请使用完整固件");
        }
        save(state.edit().putString("message", "已请求安装，请在重启后核对构建号"));
        notices.notify(NOTIFICATION, notification("准备重启安装，请保持供电", -1, true));
        RecoverySystem.installPackage(this, file());
        throw new UpdateProblem("安装请求未完成，请查看 Recovery 记录");
    }

    private void download(TidePackage update) throws IOException {
        save(state.edit().putBoolean("verified", false));
        if (file().getParentFile().getUsableSpace() < Math.max(0, update.size - file().length()) + 64L * 1024 * 1024)
            throw new UpdateProblem("可用空间不足，请先清理应用");
        lastUpdate = 0;
        progress("正在连接下载线路", file().length(), 0, -1);
        if (paused) return;
        try {
            transfer.download(update, file(), bytes -> {
                if (paused) throw new IOException("paused");
                long now = SystemClock.elapsedRealtime();
                long elapsed = now - lastUpdate;
                if (lastUpdate != 0 && elapsed < 750 && bytes < update.size) return;
                long speed = lastUpdate == 0 ? 0 : Math.max(0, bytes - previousBytes) * 1000 / Math.max(1, elapsed);
                int percent = (int) (bytes * 100 / update.size);
                progress("正在后台下载  " + percent + "%", bytes, speed, percent);
                previousBytes = bytes;
                lastUpdate = now;
            });
        } finally {
            state.edit().putLong("bytes", file().length()).apply();
        }
    }

    private static final class UpdateProblem extends IOException {
        UpdateProblem(String message) { super(message); }
    }
}
