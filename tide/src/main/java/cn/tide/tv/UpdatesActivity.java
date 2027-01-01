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

/** USB-only South Recovery. Never use a cached OTA offer as the installed version. */
public final class UpdatesActivity extends SeaActivity {
    private SharedPreferences state;
    private Shortcuts shortcuts;
    private MirrorPicker picker;
    private FrameLayout choices, primary, route, changesCard, reader;
    private ScrollView scroll;
    private TextView edition;
    private final TextView[] headlines = new TextView[3];
    private ReleaseNotes shown;
    private String shownVersion;
    private TextView routeName, cache;

    @Override protected void onCreate(Bundle saved) {
        super.onCreate(saved);
        state = UpdateService.state(this);
        shortcuts = new Shortcuts(this);
        int installed = TidePackage.southBuild();
        shown = ReleaseNotes.installed(installed);
        shownVersion = shown.version.isEmpty() ? "本机版本" : "本机版本  ·  " + shown.version;
        fresh(0);
        masthead("设备与系统", R.drawable.ic_back);
        label(page, "系统更新", 54, TEXT, 90, 114, 850, 87, LEFT, true);
        label(page, installed > 0 ? "当前构建  " + installed : "未识别固件", 25, MUTED, 950, 138, 549, 54, RIGHT, false);
        put(page, new View(this), 90, 206, 1420, 228).setBackground(MATERIAL.group(34, 1.667f, false));
        badge(page, R.drawable.ic_upgrade, 136, 258, 124);
        label(page, shown.version.isEmpty() ? "潮汐系统" : "潮汐系统 " + shown.version,
                40, TEXT, 300, 226, 770, 64, LEFT, true);
        label(page, installed > 0 ? "华南 Recovery  ·  USB 线刷版" : "固件标识未匹配",
                24, MUTED, 301, 292, 770, 42, LEFT, false);
        label(page, "本版不支持在线升级，请勿安装旧版 OTA 包。", 25, TEXT, 301, 348, 770, 42, LEFT, false);
        primary = button(1100, 278, 355, 78, 39, "查看更新内容", this::showNotes);
        label(primary, "查看更新内容", 28, TEXT, 0, 0, 355, 78, CENTER, true).setTag(TEXT);

        changesCard = button(90, 460, 868, 328, 31, "更新内容", this::showNotes);
        label(changesCard, "更新内容", 33, TEXT, 36, 23, 260, 52, LEFT, true).setTag(TEXT);
        edition = label(changesCard, shownVersion, 22, MUTED, 320, 26, 510, 48, RIGHT, false);
        edition.setTag(MUTED);
        String[] preview = shown.preview();
        for (int i = 0; i < headlines.length; i++) {
            headlines[i] = label(changesCard, preview[i], 25, TEXT, 37, 91 + 50 * i, 794, 47, LEFT, false);
            headlines[i].setTag(TEXT);
        }
        label(changesCard, "查看全部", 24, ACCENT, 37, 258, 250, 46, LEFT, true).setTag(ACCENT);
        icon(changesCard, R.drawable.ic_chevron, ACCENT, 796, 266, 30).setTag(ACCENT);
        put(page, new View(this), 984, 460, 526, 328).setBackground(MATERIAL.group(31, 1.667f, false));
        route = line(476, R.drawable.ic_globe, "GitHub 加速", this::expand);
        routeName = value(route, "");
        FrameLayout details = line(584, R.drawable.ic_dot, "升级与数据", this::details);
        value(details, "USB 线刷与数据备份");
        FrameLayout clean = line(692, R.drawable.ic_remove, "清理升级缓存", this::clear);
        cache = value(clean, "");
        primary.setNextFocusDownId(changesCard.getId());
        changesCard.setNextFocusUpId(primary.getId());
        changesCard.setNextFocusRightId(route.getId());
        for (View item : new View[]{route, details, clean}) item.setNextFocusLeftId(changesCard.getId());
        hints("确定   操作       返回   上一级", "加速线路用于语音模型下载");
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
        label(row, name, 27, TEXT, 89, 0, 358, 44, LEFT, true).setTag(TEXT);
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
        String host = MirrorDirectory.label(state.getString("mirror", ""));
        routeName.setText(host);
        route.setContentDescription("GitHub 加速，" + host);
        cache.setText(size(legacyCache().length()));
    }

    private java.io.File legacyCache() {
        return new java.io.File(getNoBackupFilesDir(), "tide-update.zip");
    }

    private void showNotes() {
        if (reader != null) return;
        reader = put(page, new FrameLayout(this), 0, 0, 1600, 900);
        reader.setElevation(24);
        reader.setBackgroundColor(0xdf101120);
        reader.setFocusable(true);
        reader.setOnClickListener(view -> onBackPressed());
        put(reader, new View(this), 160, 95, 1280, 710).setBackground(MATERIAL.panel(39));
        label(reader, "更新内容", 42, TEXT, 218, 136, 470, 66, LEFT, true);
        label(reader, shownVersion, 26, ACCENT, 696, 142, 685, 58, RIGHT, false);
        put(reader, new View(this), 216, 226, 1168, 2).setBackgroundColor(HAIRLINE);
        scroll = put(reader, new ScrollView(this), 217, 250, 1170, 431);
        scroll.setScrollbarFadingEnabled(false);
        scroll.setFocusable(false);
        TextView all = new TextView(this);
        all.setTextSize(TypedValue.COMPLEX_UNIT_PX, 29);
        all.setTextColor(TEXT);
        all.setLineSpacing(12, 1);
        all.setGravity(Gravity.START);
        all.setPadding(0, 0, 32, 14);
        all.setText(shown.text);
        scroll.addView(all, new FrameLayout.LayoutParams(-1, -2));
        label(reader, "上下键   滚动       返回   关闭", 23, MUTED, 217, 706, 720, 56, LEFT, false);
        reader.requestFocus();
    }

    private void details() {
        confirm("升级与数据", "华南版仅支持 USB 线刷。旧 OTA 无法更换 Recovery。线刷可能清空数据，请先备份并确认主板型号。",
                "知道了", () -> {});
    }

    private void clear() {
        java.io.File file = legacyCache();
        if (!file.exists()) { tip("没有旧版升级缓存"); return; }
        confirm("清理升级缓存", "仅删除旧版 OTA 文件，不影响语音模型和下载线路。", "清理", () -> {
            if (!file.delete() && file.exists()) tip("清理失败");
            else tip("已清理旧版升级包");
            refresh();
        });
    }

    private void expand() {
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
        refresh();
    }

    @Override protected void onPause() {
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
