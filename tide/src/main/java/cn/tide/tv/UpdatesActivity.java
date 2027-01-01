package cn.tide.tv;

import android.content.SharedPreferences;
import android.os.Bundle;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.util.Locale;

/** The service keeps the transfer alive when this page leaves the screen. */
public final class UpdatesActivity extends SeaActivity {
    private SharedPreferences state;
    private Shortcuts shortcuts;
    private MirrorPicker picker;
    private FrameLayout choices, primary, route, changesCard, reader;
    private ScrollView scroll;
    private TextView edition;
    private final TextView[] headlines = new TextView[3];
    private ReleaseNotes local, shown;
    private String shownVersion, shownHash;
    private TextView title, summary, status, speed, mainCaption, routeName, cache;
    private View bar;
    private FrameLayout track;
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
        local = ReleaseNotes.installed(installed);
        fresh(0x98101424);
        masthead("设备与系统", R.drawable.ic_back);
        label(page, "系统更新", 54, WHITE, 90, 114, 850, 87, LEFT, true);
        label(page, installed > 0 ? "当前构建  " + installed : "未识别固件", 25, MUTED, 950, 138, 549, 54, RIGHT, false);
        put(page, new View(this), 90, 206, 1420, 228).setBackground(shape(0xd22c3047, HAIRLINE, 34));
        badge(page, R.drawable.ic_upgrade, 136, 258, 124);
        title = label(page, "", 40, WHITE, 300, 226, 770, 64, LEFT, true);
        summary = label(page, "", 24, MUTED, 301, 292, 770, 42, LEFT, false);
        status = label(page, "", 25, WHITE, 301, 335, 770, 42, LEFT, false);
        track = put(page, new FrameLayout(this), 301, 392, 742, 12);
        track.setBackground(shape(0x40ffffff, 0, 6));
        bar = put(track, new View(this), 0, 0, 1, 12);
        bar.setBackground(shape(0xff42a5ff, 0, 6));
        primary = button(1100, 253, 355, 78, 39, "检查更新", this::perform);
        mainCaption = label(primary, "", 28, WHITE, 0, 0, 355, 78, CENTER, true);
        mainCaption.setTag(WHITE);
        speed = label(page, "", 22, MUTED, 1100, 343, 355, 47, CENTER, false);

        changesCard = button(90, 460, 868, 328, 31, "更新内容", this::showNotes);
        label(changesCard, "更新内容", 33, WHITE, 36, 23, 260, 52, LEFT, true).setTag(WHITE);
        edition = label(changesCard, "", 22, MUTED, 320, 26, 510, 48, RIGHT, false);
        edition.setTag(MUTED);
        for (int i = 0; i < headlines.length; i++) {
            headlines[i] = label(changesCard, "", 25, WHITE, 37, 91 + 50 * i, 794, 47, LEFT, false);
            headlines[i].setTag(WHITE);
        }
        label(changesCard, "查看全部", 24, ACCENT, 37, 258, 250, 46, LEFT, true).setTag(ACCENT);
        icon(changesCard, R.drawable.ic_chevron, ACCENT, 796, 266, 30).setTag(ACCENT);
        put(page, new View(this), 984, 460, 526, 328).setBackground(shape(0xbb323449, HAIRLINE, 31));
        route = line(476, R.drawable.ic_globe, "GitHub 加速", this::expand);
        routeName = value(route, "");
        FrameLayout details = line(584, R.drawable.ic_dot, "升级与数据", this::details);
        value(details, "数据保留说明与重新检查");
        FrameLayout clean = line(692, R.drawable.ic_remove, "清理升级缓存", this::clear);
        cache = value(clean, "");
        primary.setNextFocusDownId(changesCard.getId());
        changesCard.setNextFocusUpId(primary.getId());
        changesCard.setNextFocusRightId(route.getId());
        for (View item : new View[]{route, details, clean}) item.setNextFocusLeftId(changesCard.getId());
        hints("确定   操作       返回   上一级", "下载时可按主页键离开");
        choices = put(page, new FrameLayout(this), 0, 0, 1600, 900);
        choices.setVisibility(View.GONE);
        picker = new MirrorPicker(this, choices, this::collapse);
        refresh();
        primary.requestFocus();
    }

    private FrameLayout line(int y, int symbol, String name, Runnable click) {
        if (y > 476) put(page, new View(this), 1070, y - 14, 412, 1).setBackgroundColor(HAIRLINE);
        FrameLayout row = button(994, y, 506, 80, 22, name, click);
        badge(row, symbol, 18, 15, 50);
        label(row, name, 27, WHITE, 89, 0, 358, 44, LEFT, true).setTag(WHITE);
        icon(row, y == 476 ? R.drawable.ic_down : R.drawable.ic_chevron, MUTED, 457, 25, 30).setTag(MUTED);
        return row;
    }

    private TextView value(FrameLayout row, String note) {
        TextView text = label(row, note, 21, MUTED, 89, 43, 353, 34, LEFT, false);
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
        if (target != 0 && installed > 0 && !offered && !working && text.startsWith("已请求安装")) text = "本机已安装此版本或更高版本";
        else if (!working && text.startsWith("正在")) {
            text = offered && !ready ? "任务已中断，可以继续下载" : "任务已中断，请重试";
        }
        String version = offered ? state.getString("version", "") : local.version;
        String label = offered ? "待升级版本" : "本机版本";
        String versionLabel = version.isEmpty() ? label : label + "   ·   " + version;
        String digest = offered ? state.getString("digest", "") : "";
        if (!versionLabel.equals(shownVersion) || !digest.equals(shownHash)) {
            shown = offered ? new ReleaseNotes(version, state.getString("notes", "")) : local;
            shownVersion = versionLabel;
            shownHash = digest;
            edition.setText(versionLabel);
            String[] preview = shown.preview();
            for (int i = 0; i < headlines.length; i++) headlines[i].setText(preview[i]);
            changesCard.setContentDescription("更新内容，" + versionLabel + "，查看全部");
        }
        title.setText(version.isEmpty() ? "潮汐系统" : "潮汐系统 " + version);
        summary.setText(offered ? "构建 " + target + "   ·   " + size(total) + "   ·   完整升级包" : "E900V22F   ·   Android 9");
        status.setText(text);
        track.setVisibility(offered && done > 0 ? View.VISIBLE : View.INVISIBLE);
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

    private void showNotes() {
        if (reader != null) return;
        reader = put(page, new FrameLayout(this), 0, 0, 1600, 900);
        reader.setElevation(24);
        reader.setBackgroundColor(0xdf101120);
        reader.setFocusable(true);
        reader.setOnClickListener(view -> onBackPressed());
        put(reader, new View(this), 160, 95, 1280, 710).setBackground(shape(0xff292c41, HAIRLINE, 39));
        label(reader, "更新内容", 42, WHITE, 218, 136, 470, 66, LEFT, true);
        label(reader, shownVersion, 26, ACCENT, 696, 142, 685, 58, RIGHT, false);
        put(reader, new View(this), 216, 226, 1168, 2).setBackgroundColor(HAIRLINE);
        scroll = put(reader, new ScrollView(this), 217, 250, 1170, 431);
        scroll.setScrollbarFadingEnabled(false);
        scroll.setFocusable(false);
        TextView all = new TextView(this);
        all.setTextSize(TypedValue.COMPLEX_UNIT_PX, 29);
        all.setTextColor(WHITE);
        all.setLineSpacing(12, 1);
        all.setGravity(Gravity.START);
        all.setPadding(0, 0, 32, 14);
        all.setText(shown.text);
        scroll.addView(all, new FrameLayout.LayoutParams(-1, -2));
        label(reader, "上下键   滚动       返回   关闭", 23, MUTED, 217, 706, 720, 56, LEFT, false);
        reader.requestFocus();
    }

    private void details() {
        String hint = "OTA 仅写入 system 和 vendor，按保留用户数据设计。升级包会先存到本机，安装前重新验签。\n\n"
                + "旧版出现过升级后反复进入 Recovery 的反馈。单槽设备没有自动回滚，请先备份数据。USB 线刷可能清空数据。";
        if (UpdateService.busy()) confirm("升级与数据", hint, "知道了", () -> {});
        else confirm("升级与数据", hint, "重新检查", () -> UpdateService.request(this, UpdateService.CHECK));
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
        if (reader != null) {
            page.removeView(reader);
            reader = null;
            scroll = null;
            changesCard.requestFocus();
        } else if (choices.getVisibility() == View.VISIBLE) collapse();
        else finish();
    }

    @Override public boolean dispatchKeyEvent(KeyEvent event) {
        if (KeyRelay.route(this, shortcuts, event)) return true;
        if (event.getKeyCode() == KeyEvent.KEYCODE_ESCAPE) {
            if (event.getAction() == KeyEvent.ACTION_UP && !event.isCanceled()) onBackPressed();
            return true;
        }
        if (reader != null && event.getKeyCode() != KeyEvent.KEYCODE_BACK) {
            int key = event.getKeyCode();
            if (event.getAction() == KeyEvent.ACTION_DOWN) {
                if (key == KeyEvent.KEYCODE_DPAD_DOWN) scroll.scrollBy(0, 110);
                if (key == KeyEvent.KEYCODE_DPAD_UP) scroll.scrollBy(0, -110);
                if (key == KeyEvent.KEYCODE_PAGE_DOWN) scroll.scrollBy(0, 384);
                if (key == KeyEvent.KEYCODE_PAGE_UP) scroll.scrollBy(0, -384);
            }
            if ((key >= KeyEvent.KEYCODE_DPAD_UP && key <= KeyEvent.KEYCODE_DPAD_CENTER)
                    || key == KeyEvent.KEYCODE_PAGE_DOWN || key == KeyEvent.KEYCODE_PAGE_UP) return true;
            return super.dispatchKeyEvent(event);
        }
        if (choices.getVisibility() == View.VISIBLE && picker.navigate(event)) return true;
        return super.dispatchKeyEvent(event);
    }
}
