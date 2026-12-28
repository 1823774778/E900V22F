package com.e900v22f.suite;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.StateListDrawable;
import android.net.Uri;
import android.os.Bundle;
import android.os.RecoverySystem;
import android.util.DisplayMetrics;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.WindowManager;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.TextView;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InterruptedIOException;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import static com.e900v22f.suite.SettingsActivity.*;
import static com.e900v22f.suite.UpdateManifest.require;

/** All operations start with an explicit foreground action. Only RecoverySystem can install. */
public final class UpdateActivity extends Activity {
    private static final int PICK = 9301;
    // Serialize across activity recreation so two requests cannot modify the same private file.
    private static final ExecutorService IO = Executors.newSingleThreadExecutor(r -> new Thread(r, "e900-ota"));
    private float scale;
    private long current;
    private TextView title, detail, caption, buildLabel;
    private UpdateDevice.Status device;
    private LinearLayout actions;
    private ScrollView scroll;
    private ProgressBar progress;
    private UpdateTransfer job;
    private Future<?> pending;
    private boolean confirm, committing, resumed;
    private UpdateManifest release;
    private boolean accelerated = true;

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        createPage();
        inspectDevice();
    }

    private void inspectDevice() {
        page("正在读取系统版本", "正在检查本机更新条件…", "此步骤在本机完成。");
        IO.execute(() -> {
            UpdateDevice.Status status = UpdateDevice.inspect(this);
            runOnUiThread(() -> {
                if (isFinishing() || isDestroyed()) return;
                setDevice(status);
                idle(status.canInstall() ? "检查系统更新" : "当前仅可查看版本",
                        status.canInstall() ? "加速线路不可用时会自动直连 GitHub。完整 OTA 仅更新系统和厂商分区，保留用户数据。\n\n下载完成后由你确认重启安装。请提前备份重要数据，安装期间不要断电。"
                                : "仍可查看项目发布的版本与更新日志。条件满足前不会下载或安装固件。");
            });
        });
    }

    private void setDevice(UpdateDevice.Status status) {
        device = status;
        current = status.build;
        buildLabel.setText(current > 0 ? "#" + current : "未识别");
    }

    private int px(int n) { return Math.round(scale * n); }
    private LinearLayout column() {
        LinearLayout view = new LinearLayout(this);
        view.setOrientation(LinearLayout.VERTICAL);
        return view;
    }
    private GradientDrawable shape(int fill, int stroke) {
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(fill);
        bg.setCornerRadius(px(12));
        bg.setStroke(px(stroke == WHITE ? 2 : 1), stroke);
        return bg;
    }
    private TextView label(String text, int size, int color) {
        TextView v = new TextView(this);
        v.setText(text);
        v.setTextSize(TypedValue.COMPLEX_UNIT_PX, px(size));
        v.setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
        v.setTextColor(color);
        v.setIncludeFontPadding(false);
        return v;
    }
    private void createPage() {
        DisplayMetrics dm = getResources().getDisplayMetrics();
        scale = Math.min(dm.widthPixels / 960f, dm.heightPixels / 540f);
        getWindow().getDecorView().setSystemUiVisibility(View.SYSTEM_UI_FLAG_FULLSCREEN | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                | View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION);
        LinearLayout root = new LinearLayout(this);
        root.setBackground(new GradientDrawable(GradientDrawable.Orientation.TL_BR,
                new int[]{0xFF192D43, 0xFF122131, BG}));
        root.setPadding(px(49), px(55), px(49), px(55));
        LinearLayout info = column();
        root.addView(info, px(264), -1);
        info.addView(label("E900V22F    /    8188", 16, CYAN), -1, px(30));
        TextView name = label("系统更新", 33, WHITE);
        name.setTypeface(Typeface.create("sans-serif-light", Typeface.NORMAL));
        info.addView(name, -1, px(60));
        info.addView(new View(this), -1, px(51));
        info.addView(label("当前构建", 16, MIST), -1, px(28));
        buildLabel = label("…", 42, WHITE);
        info.addView(buildLabel, -1, px(63));
        info.addView(label("更新通道  ·  " + OtaPreflight.CHANNEL, 15, MIST), -1, px(35));
        info.addView(new View(this), new LinearLayout.LayoutParams(-1, 0, 1));
        info.addView(label("上 / 下  滚动更新日志", 14, MIST), -1, px(25));
        info.addView(label("左 / 右  选择操作", 14, MIST), -1, px(25));
        LinearLayout card = column();
        card.setBackground(shape(0xFF1C2C3E, 0xFF344A61));
        card.setPadding(px(28), px(25), px(28), px(26));
        root.addView(card, new LinearLayout.LayoutParams(0, -1, 1));
        title = label("", 25, WHITE);
        card.addView(title, -1, px(46));
        caption = label("", 15, AQUA);
        card.addView(caption, -1, px(33));
        progress = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        card.addView(progress, -1, px(17));
        scroll = new ScrollView(this);
        scroll.setScrollbarFadingEnabled(false);
        detail = label("", 17, MIST);
        detail.setLineSpacing(px(5), 1);
        detail.setPadding(0, px(13), px(10), px(10));
        scroll.addView(detail, -1, -2);
        card.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1));
        card.addView(new View(this), -1, px(14));
        actions = new LinearLayout(this);
        card.addView(actions, -1, px(51));
        setContentView(root);
    }
    private void page(String heading, String sub, String body) {
        confirm = false;
        title.setText(heading);
        caption.setText(sub);
        detail.setText(body);
        detail.setTextColor(MIST);
        scroll.scrollTo(0, 0);
        actions.removeAllViews();
        progress.setVisibility(View.INVISIBLE);
    }
    private void button(String text, Runnable action) {
        TextView view = label(text, 17, WHITE);
        view.setFocusable(true);
        view.setGravity(Gravity.CENTER);
        StateListDrawable bg = new StateListDrawable();
        bg.addState(new int[]{android.R.attr.state_pressed}, shape(0xFF416587, WHITE));
        bg.addState(new int[]{android.R.attr.state_focused}, shape(0xFF304F6D, WHITE));
        bg.addState(new int[]{}, shape(0xFF24384E, 0xFF415973));
        view.setBackground(bg);
        view.setOnClickListener(v -> {
            if (resumed && !committing && v.getParent() == actions) action.run();
        });
        if (actions.getChildCount() > 0) actions.addView(new View(this), px(14), 1);
        actions.addView(view, new LinearLayout.LayoutParams(0, -1, 1));
        if (actions.getChildCount() == 1) view.requestFocus();
    }
    private void idle(String heading, String body) {
        release = null;
        boolean writable = device.canInstall();
        page(heading, writable ? "默认使用 gh-proxy.com 加速" : "仅查看发布信息  ·  默认使用 gh-proxy.com 加速",
                writable ? body : device.issue + "\n\n" + body);
        button("检查更新", () -> checkOnline(true));
        button("GitHub 直连", () -> checkOnline(false));
        if (!writable) {
            button("重新检测本机", this::inspectDevice);
            return;
        }
        Intent picker = UpdateDevice.picker(this);
        if (picker != null) button("检查本地包", () -> {
            try { startActivityForResult(picker, PICK); }
            catch (RuntimeException e) { idle("无法打开文件选择器", "请检查系统文件管理应用是否可用。"); }
        });
    }

    private interface Work { Runnable run(UpdateTransfer transfer) throws Exception; }
    private void work(String heading, String body, Work action) {
        if (job != null || committing) return;
        page(heading, "正在处理…", body);
        progress.setVisibility(View.VISIBLE);
        progress.setIndeterminate(true);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        button("取消", this::cancel);
        UpdateTransfer transfer = new UpdateTransfer(accelerated);
        job = transfer;
        transfer.onRoute(proxy -> runOnUiThread(() -> {
            if (job == transfer) detail.setText((proxy ? "gh-proxy.com 加速" : "GitHub 直连") + "\n\n" + body);
        }));
        pending = IO.submit(() -> {
            try {
                Runnable result = action.run(transfer);
                transfer.check();
                runOnUiThread(() -> { if (done(transfer)) result.run(); });
            } catch (Exception failure) {
                runOnUiThread(() -> {
                    if (done(transfer)) idle("更新未完成", error(failure) + "\n\n未启动安装。" +
                            (failure instanceof java.security.GeneralSecurityException
                                    ? "请核对固件通道和版本。" : "请检查网络、系统时间和可用空间后重试。"));
                });
            }
        });
    }
    private static String error(Exception failure) {
        if (failure instanceof InterruptedIOException) return "连接超时或操作已中断。";
        String msg = failure.getMessage();
        if (failure instanceof IOException && msg != null && msg.length() < 90 && msg.matches(".*[\\u4e00-\\u9fa5].*")
                && !msg.contains("/") && !msg.contains("?")) return msg;
        if (failure instanceof java.security.GeneralSecurityException) return "签名或系统兼容性检查未通过。";
        return "无法获取或校验此版本，请稍后重试。";
    }
    private boolean done(UpdateTransfer transfer) {
        if (job != transfer) return false;
        job = null;
        pending = null;
        getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        return !isDestroyed() && !isFinishing();
    }
    private void cancel() {
        if (job == null || committing) return;
        job.cancel();
        pending.cancel(true);
        if (done(job)) idle("操作已取消", "再次检查更新后，可以继续下载同一版本的系统包。");
    }
    private void meter(UpdateTransfer transfer, String text, int percent) {
        runOnUiThread(() -> {
            if (job != transfer) return;
            caption.setText(text + "    " + percent + "%");
            progress.setIndeterminate(false);
            progress.setProgress(percent);
        });
    }
    private static String size(long bytes) { return String.format(Locale.ROOT, "%.1f MiB", bytes / 1048576.0); }
    private File archive() { return new File(getNoBackupFilesDir(), "ota-" + release.sha256 + ".zip"); }
    private void checkOnline(boolean useProxy) {
        accelerated = useProxy;
        work("正在检查更新", "正在验证发布签名、机型和系统通道。", transfer -> {
            byte[] key = UpdateTransfer.read(getAssets().open("ota/release-public.der"), 1024);
            UpdateManifest found = transfer.latest(key, OtaPreflight.CHANNEL);
            UpdateDevice.Status status = UpdateDevice.inspect(this);
            return () -> {
                setDevice(status);
                if (!status.canInstall()) {
                    idle("项目发布版本  #" + found.build, found.notes);
                } else if (found.build <= current) {
                    idle(found.build == current ? "当前已是最新版本" : "当前构建高于发布版本",
                            "GitHub 发布版本  #" + found.build + "\n\n" + found.notes);
                } else {
                    release = found;
                    offer();
                }
            };
        });
    }
    private void offer() {
        long saved = archive().length();
        page("发现新版本  #" + release.build, "套件 " + release.version + "    ·    完整包 " + size(release.size) + "    ·    保留用户数据", release.notes);
        button(saved == release.size ? "校验已下载的更新" : (saved > 0 && saved < release.size ? "继续下载" : "下载更新"), this::download);
        button("暂不更新", this::finish);
    }
    private void download() {
        UpdateManifest target = release;
        File file = archive();
        work((file.length() == target.size ? "校验系统包  #" : "下载系统包  #") + target.build,
                "下载中断后可续传。校验完成前不会安装。", transfer -> {
            require(UpdateDevice.ready(this, current), "设备环境已变化，请重新检查更新");
            cleanup(this, file);
            if (file.length() == target.size) {
                verifyPackage(transfer, target, file, true);
                return this::ready;
            }
            int[] last = {-1};
            transfer.download(target, file, (bytes, total) -> {
                int percent = (int)(bytes * 100 / total);
                if (last[0] != percent) {
                    last[0] = percent;
                    meter(transfer, size(bytes) + " / " + size(total), percent);
                }
            }, (bytes, total) -> meter(transfer, "校验文件摘要", (int)(bytes * 100 / total)));
            verifyPackage(transfer, target, file, false);
            return this::ready;
        });
    }
    private void verifyPackage(UpdateTransfer transfer, UpdateManifest target, File file, boolean recheckDigest) throws Exception {
        require(UpdateDevice.ready(this, current), "设备环境已变化，请重新检查更新");
        try {
            transfer.check();
            // New downloads are hashed as part of route selection. Recheck cached files and every install.
            if (recheckDigest) transfer.verify(file, target,
                    (bytes, total) -> meter(transfer, "校验文件摘要", (int)(bytes * 100 / total)));
            transfer.check();
            OtaPreflight.inspect(file, current, target.build, false);
            transfer.check();
            RecoverySystem.verifyPackage(file, percent -> meter(transfer, "校验系统签名和兼容性", percent), null);
            transfer.check();
        } catch (Exception error) {
            transfer.check(); // Preserve a cancelled download, discard only an invalid complete file.
            file.delete();
            throw error;
        }
    }
    private void ready() {
        page("已通过校验  #" + release.build, "签名、机型和完整性检查通过", release.notes);
        button("准备安装", this::confirmInstall);
        button("稍后安装", this::finish);
    }
    private void confirmInstall() {
        page("重启并安装更新？", "#" + current + "   →   #" + release.build + "    ·    单系统分区",
                "请先备份重要数据。更新会重写系统和厂商分区，保留用户数据分区。\n\n安装期间请保持供电。中途断电可能导致无法开机，需要使用匹配的线刷包恢复。");
        detail.setTextColor(AMBER);
        confirm = true;
        button("取消", this::ready);
        button("已备份，重启安装", () -> {
            File file = archive();
            UpdateManifest target = release;
            work("安装前复核", "复核通过后将自动重启。此时仍可取消。", transfer -> {
                verifyPackage(transfer, target, file, true);
                return () -> handoff(file);
            });
        });
    }
    private void handoff(File file) {
        if (!resumed || !hasWindowFocus() || !UpdateDevice.ready(this, current)) {
            idle("已停止安装", "请回到更新页重新检查并确认安装。");
            return;
        }
        committing = true;
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        page("正在重启安装", "即将进入 Recovery", "请保持供电，等待安装和重启完成。");
        IO.execute(() -> {
            try { RecoverySystem.installPackage(this, file); }
            catch (Exception failure) {
                runOnUiThread(() -> {
                    if (isDestroyed()) return;
                    committing = false;
                    getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
                    idle("无法进入系统更新", "系统未能完成重启请求。请检查 Recovery 和缓存分区，勿强制断电。");
                });
            }
        });
    }

    @Override protected void onActivityResult(int code, int result, Intent intent) {
        super.onActivityResult(code, result, intent);
        if (code != PICK || result != RESULT_OK || intent == null) return;
        Uri uri = intent.getData();
        if (uri == null || !"content".equals(uri.getScheme())) { idle("文件不可用", "请选择本地 ZIP 文件。"); return; }
        work("检查本地系统包", "只检查所选文件，完成后删除临时副本。", transfer -> {
            File tmp = File.createTempFile("audit-", ".zip", getCacheDir());
            try {
                try (InputStream in = getContentResolver().openInputStream(uri); FileOutputStream out = new FileOutputStream(tmp)) {
                    require(in != null, "无法读取所选文件");
                    byte[] buf = new byte[131072];
                    long total = 0, free = getCacheDir().getUsableSpace() - (128L << 20);
                    int n;
                    while ((n = in.read(buf)) != -1) {
                        transfer.check();
                        total += n;
                        require(total <= OtaPreflight.MAX_PACKAGE && total <= free, "文件过大或内部空间不足");
                        out.write(buf, 0, n);
                    }
                }
                transfer.check();
                RecoverySystem.verifyPackage(tmp, percent -> meter(transfer, "校验系统签名和兼容性", percent), null);
                transfer.check();
                long build = OtaPreflight.inspect(tmp, current, 0, true);
                return () -> idle("本地包检查通过", "目标构建  #" + build + "\n\n未安装本地包。可通过检查更新获取已发布的版本。");
            } finally { tmp.delete(); }
        });
    }

    private static void cleanup(Context context, File keep) {
        File[] files = context.getNoBackupFilesDir().listFiles();
        if (files != null) for (File file : files) {
            if (!file.equals(keep) && file.getName().matches("ota-[a-f0-9]{64}\\.zip")) file.delete();
        }
    }
    static void afterBoot(Context context) {
        Context app = context.getApplicationContext();
        IO.execute(() -> {
            File[] files = app.getNoBackupFilesDir().listFiles();
            if (files == null) return;
            for (File file : files) {
                if (!file.getName().matches("ota-[a-f0-9]{64}\\.zip")) continue;
                try {
                    long target = OtaPreflight.inspect(file, OtaPreflight.MIN_BUILD, 0, false);
                    if (target <= UpdateDevice.inspect(app).build) file.delete();
                } catch (Exception ignored) { /* A partial download can still be resumed. */ }
            }
        });
    }
    @Override public boolean dispatchKeyEvent(KeyEvent event) {
        int key = event.getKeyCode();
        if (scroll != null && (key == KeyEvent.KEYCODE_DPAD_DOWN || key == KeyEvent.KEYCODE_DPAD_UP)) {
            if (event.getAction() == KeyEvent.ACTION_DOWN)
                scroll.smoothScrollBy(0, key == KeyEvent.KEYCODE_DPAD_DOWN ? px(80) : -px(80));
            return true;
        }
        return super.dispatchKeyEvent(event);
    }
    @Override protected void onResume() { super.onResume(); resumed = true; }
    @Override protected void onPause() {
        resumed = false;
        if (!committing) {
            cancel();
            if (confirm) ready();
        }
        super.onPause();
    }
    @Override public void onBackPressed() {
        if (committing) return;
        if (job != null) cancel();
        else if (confirm) ready();
        else super.onBackPressed();
    }
}
