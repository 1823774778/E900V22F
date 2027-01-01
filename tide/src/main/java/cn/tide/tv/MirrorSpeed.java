package cn.tide.tv;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.Service;
import android.content.Intent;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;

import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** Owned by the foreground service, independent of the settings window. Main thread owns state. */
public final class MirrorSpeed extends Service {
    static final Map<String, MirrorDirectory.Measurement> results = new HashMap<>();
    static final Map<String, ReleaseLink> running = new HashMap<>();
    static Runnable listener;
    static boolean starting;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final ExecutorService pool = Executors.newFixedThreadPool(3);
    private static final String CHANNEL = "mirror-speed";
    private static final int ID = 8231;

    @Override public IBinder onBind(Intent intent) { return null; }

    @Override public int onStartCommand(Intent intent, int flags, int startId) {
        starting = false;
        NotificationManager notices = getSystemService(NotificationManager.class);
        notices.createNotificationChannel(new NotificationChannel(CHANNEL, "线路测速", NotificationManager.IMPORTANCE_LOW));
        startForeground(ID, new Notification.Builder(this, CHANNEL).setSmallIcon(R.drawable.ic_network)
                .setContentTitle("潮汐设置 · 后台测速").setContentText("测速结果会实时排序").setOngoing(true).build());
        String[] names = intent == null ? null : intent.getStringArrayExtra("names");
        if (names != null && running.isEmpty()) {
            if (names.length > 1) results.clear();
            for (String name : names) {
                if (name == null || running.containsKey(name) || !name.equals(MirrorDirectory.normalize(name))) continue;
                results.remove(name);
                ReleaseLink request = new ReleaseLink(name);
                running.put(name, request);
                pool.execute(() -> {
                    MirrorDirectory.Measurement result;
                    try { result = request.probe(); }
                    catch (Exception failed) { result = null; }
                    MirrorDirectory.Measurement measured = result;
                    main.post(() -> {
                        if (running.get(name) != request) return;
                        running.remove(name);
                        results.put(name, measured);
                        notifyPicker();
                        if (running.isEmpty()) stopSelf();
                    });
                });
            }
        }
        notifyPicker();
        if (running.isEmpty()) stopSelf();
        return START_NOT_STICKY;
    }

    static void notifyPicker() { if (listener != null) listener.run(); }

    @Override public void onDestroy() {
        for (ReleaseLink link : running.values()) link.cancel();
        running.clear();
        pool.shutdownNow();
        starting = false;
        notifyPicker();
        super.onDestroy();
    }
}
