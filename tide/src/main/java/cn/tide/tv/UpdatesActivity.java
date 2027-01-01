package cn.tide.tv;

import android.content.SharedPreferences;
import android.os.Bundle;
import android.view.KeyEvent;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.TextView;

import java.util.Locale;

/** The service keeps the transfer alive when this page leaves the screen. */
public final class UpdatesActivity extends SeaActivity {
    private SharedPreferences state;
    private Shortcuts shortcuts;
    private MirrorPicker picker;
    private FrameLayout choices, primary, route;
    private TextView title, summary, status, speed, mainCaption, routeName, cache;
    private View bar;
    private int installed;
    private String action;
    private final Runnable update = new Runnable() {
        @Override public void run() {
            refresh();
            page.postDelayed(this, 500);
        }
    };

    @Override protected void onCreate(Bundle saved) {
        super.onCreate(saved);
        state = UpdateService.state(this);
        shortcuts = new Shortcuts(this);
        installed = TidePackage.installed();
        fresh(0x98101424);
        masthead("设备与系统", R.drawable.ic_back);
        label(page, "软件更新", 54, WHITE, 90, 114, 850, 87, LEFT, true);
        label(page, installed > 0 ? "当前构建  " + installed : "未识别固件", 25, MUTED, 950, 138, 549, 54, RIGHT, false);
        put(page, new View(this), 90, 220, 1420, 280).setBackground(shape(0xd22c3047, HAIRLINE, 34));
        badge(page, R.drawable.ic_upgrade, 136, 278, 124);
        title = label(page, "", 40, WHITE, 300, 254, 770, 64, LEFT, true);
        summary = label(page, "", 24, MUTED, 301, 323, 770, 42, LEFT, false);
        status = label(page, "", 25, WHITE, 301, 369, 770, 42, LEFT, false);
        put(page, new View(this), 301, 434, 742, 12).setBackground(shape(0x40ffffff, 0, 6));
        bar = put(page, new View(this), 301, 434, 1, 12);
        bar.setBackground(shape(0xff42a5ff, 0, 6));
        primary = button(1100, 283, 355, 78, 39, "检查更新", this::perform);
        mainCaption = label(primary, "", 28, WHITE, 0, 0, 355, 78, CENTER, true);
        mainCaption.setTag(WHITE);
        speed = label(page, "", 22, MUTED, 1100, 372, 355, 47, CENTER, false);

        put(page, new View(this), 90, 530, 1420, 258).setBackground(shape(0xbb323449, HAIRLINE, 31));
        route = line(533, R.drawable.ic_globe, "GitHub 加速", this::expand);
        routeName = value(route, "");
        icon(route, R.drawable.ic_down, MUTED, 1349, 25, 30).setTag(MUTED);
        FrameLayout notes = line(619, R.drawable.ic_dot, "版本说明", this::details);
        value(notes, "更新内容与安装须知");
        FrameLayout clean = line(705, R.drawable.ic_remove, "清理升级缓存", this::clear);
        cache = value(clean, "");
        hints("确定   操作       返回   上一级", "下载时可按主页键离开");
        choices = put(page, new FrameLayout(this), 0, 0, 1600, 900);
        choices.setVisibility(View.GONE);
        picker = new MirrorPicker(this, choices, this::collapse);
        refresh();
        primary.requestFocus();
    }

    private FrameLayout line(int y, int symbol, String name, Runnable click) {
        if (y > 533) put(page, new View(this), 186, y - 3, 1298, 1).setBackgroundColor(HAIRLINE);
        FrameLayout row = button(98, y, 1404, 80, 23, name, click);
        badge(row, symbol, 20, 15, 50);
        label(row, name, 29, WHITE, 89, 0, 550, 80, LEFT, true).setTag(WHITE);
        if (y != 533) icon(row, R.drawable.ic_chevron, MUTED, 1349, 25, 30).setTag(MUTED);
        return row;
    }

    private TextView value(FrameLayout row, String note) {
        TextView text = label(row, note, 24, MUTED, 680, 0, 654, 80, RIGHT, false);
        text.setTag(MUTED);
        return text;
    }

    private static String size(long n) {
        return String.format(Locale.ROOT, "%.1f MiB", n / 1048576.0);
    }

    private void refresh() {
        int target = state.getInt("target", 0);
        boolean offered = target > installed && installed > 0;
        long total = state.getLong("size", 0);
        long done = state.getLong("bytes", 0);
        boolean ready = offered && state.getBoolean("verified", false);
        boolean working = UpdateService.busy();
        String text = state.getString("message", "检查是否有可用的系统版本");
        if (target != 0 && !offered) text = "本机已安装此版本或更高版本";
        else if (!working && text.startsWith("正在")) {
            text = offered && !ready ? "任务已中断，可以继续下载" : "任务已中断，请重试";
        }
        title.setText(offered ? "潮汐系统 " + state.getString("version", "") : "潮汐系统");
        summary.setText(offered ? "构建 " + target + "   ·   " + size(total) + "   ·   完整升级包" : "E900V22F   ·   Android 9");
        status.setText(text);
        bar.setVisibility(offered && done > 0 ? View.VISIBLE : View.INVISIBLE);
        int width = (int) Math.min(742, 742 * done / Math.max(1, total));
        if (bar.getLayoutParams().width != width) {
            bar.getLayoutParams().width = width;
            bar.requestLayout();
        }
        long rate = state.getLong("rate", 0);
        speed.setText(working && rate > 0 ? size(rate) + "/s" : offered && done > 0 ? size(done) + " / " + size(total) : "");
        String host = MirrorDirectory.label(state.getString("mirror", ""));
        routeName.setText(host);
        route.setContentDescription("GitHub 加速，" + host);
        cache.setText(size(done));

        String caption;
        if (UpdateService.canPause()) { action = UpdateService.PAUSE; caption = "暂停下载"; }
        else if (working) { action = ""; caption = "正在处理…"; }
        else if (ready) { action = UpdateService.INSTALL; caption = "重启并安装"; }
        else if (offered) {
            action = UpdateService.FETCH;
            caption = done >= total ? "继续校验" : done > 0 ? "继续下载" : "后台下载";
        } else { action = UpdateService.CHECK; caption = "检查更新"; }
        mainCaption.setText(caption);
        primary.setContentDescription(caption);
    }

    private void perform() {
        if (action.isEmpty()) return;
        if (UpdateService.busy() && !UpdateService.PAUSE.equals(action)) return;
        if (UpdateService.INSTALL.equals(action)) {
            int target = state.getInt("target", 0);
            confirm("安装构建 " + target + "？",
                    "系统将复核签名，随后重启到 Recovery。此为单槽升级，曾有安装后反复进入重置菜单的反馈。请先备份重要数据并保持供电。",
                    "重启安装", () -> {
                        if (target == state.getInt("target", 0) && !UpdateService.busy())
                            UpdateService.request(this, UpdateService.INSTALL);
                    });
        } else UpdateService.request(this, action);
    }

    private void details() {
        String notes = state.getString("notes", "检查更新后，这里会显示新版本的更新内容。");
        String hint = "下载后会检查文件摘要、签名和分区。安装时需要重启，请先备份数据。";
        if (UpdateService.busy()) confirm("版本说明", notes + "\n\n" + hint, "知道了", () -> {});
        else confirm("版本说明", notes + "\n\n" + hint, "重新检查", () -> UpdateService.request(this, UpdateService.CHECK));
    }

    private void clear() {
        if (UpdateService.busy()) { tip("请先暂停下载或等待校验结束"); return; }
        confirm("清理升级缓存", "删除已下载的升级文件和下载进度？", "清理", () ->
                UpdateService.request(this, UpdateService.CLEAR));
    }

    private void expand() {
        if (UpdateService.busy()) { tip("切换线路前请先暂停下载或等待当前操作完成"); return; }
        choices.setVisibility(View.VISIBLE);
        choices.setElevation(16);
        picker.show();
    }

    private void collapse() {
        picker.hide();
        choices.setVisibility(View.GONE);
        route.requestFocus();
        refresh();
    }

    @Override protected void onResume() {
        super.onResume();
        update.run();
    }

    @Override protected void onPause() {
        page.removeCallbacks(update);
        if (choices.getVisibility() == View.VISIBLE) collapse();
        super.onPause();
    }

    @Override public void onBackPressed() {
        if (choices.getVisibility() == View.VISIBLE) collapse();
        else finish();
    }

    @Override public boolean dispatchKeyEvent(KeyEvent event) {
        if (KeyRelay.route(this, shortcuts, event)) return true;
        if (event.getKeyCode() == KeyEvent.KEYCODE_ESCAPE) {
            if (event.getAction() == KeyEvent.ACTION_UP && !event.isCanceled()) onBackPressed();
            return true;
        }
        if (choices.getVisibility() == View.VISIBLE && picker.navigate(event)) return true;
        return super.dispatchKeyEvent(event);
    }
}
