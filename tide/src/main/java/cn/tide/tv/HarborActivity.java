package cn.tide.tv;

import android.content.Intent;
import android.os.Bundle;
import android.view.KeyEvent;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.TextView;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Supplier;

public final class HarborActivity extends SeaActivity implements KeyRelay.Window {
    static final String ROUTE = "cn.tide.tv.page.";
    private static final int VISIBLE = 8;
    private static final int[] SYMBOLS = {R.drawable.ic_lan, R.drawable.ic_media, R.drawable.ic_apps,
            R.drawable.ic_pad, R.drawable.ic_voice, R.drawable.ic_signal, R.drawable.ic_tune, R.drawable.ic_system};
    private static final String[] TITLES = {"网络连接", "画面与声音", "应用管理", "遥控与按键", "语音与模型", "通知管理", "辅助功能", "设备与系统"};

    static final class Entry {
        final int symbol;
        final String title, note;
        final Runnable click;
        final Boolean checked;

        Entry(int symbol, String title, String note, Runnable click) {
            this(symbol, title, note, null, click);
        }

        Entry(int symbol, String title, String note, Boolean checked, Runnable click) {
            this.checked = checked;
            this.symbol = symbol;
            this.title = title;
            this.note = note;
            this.click = click;
        }
    }

    private static final class Sheet {
        final String section, caption;
        final Supplier<List<Entry>> build;
        int selected, first, tab;
        boolean onTabs;
        int splitAt;
        final List<String> labels = new ArrayList<>();
        Sheet(String section, String caption, Supplier<List<Entry>> build) {
            this.section = section;
            this.caption = caption;
            this.build = build;
        }
    }

    private final ArrayDeque<Sheet> path = new ArrayDeque<>();
    final PermissionRequest access = new PermissionRequest(this);
    private final List<View> focusables = new ArrayList<>();
    private final Runnable update = this::redraw;
    private int tile, itemCount;
    private boolean rail, changing;
    private Sheet confirmSheet;
    private int confirmKey, confirmRow;
    private String confirmTitle;
    private final List<Integer> categories = new ArrayList<>();
    private final List<View> tabs = new ArrayList<>();
    private final List<View> navigation = new ArrayList<>();
    private TextView hint;
    private List<Entry> items;
    private VolumeStrip volume;

    boolean updateVolume() {
        if (volume == null || !hasWindowFocus() || scanMode) return false;
        volume.invalidate();
        volume.postInvalidateDelayed(90);
        return true;
    }

    void changeVolume(int key) {
        if (!VolumeStrip.adjust(this, key)) tip("当前音量由外接设备控制");
        updateVolume();
    }
    private SettingsPages menus;
    private RadioPages radios;
    private Bindings bindings;
    private Shortcuts shortcuts;
    private boolean started;
    private boolean scanMode, detectOnly, pickAfterCapture, compareTv, sawDirection, noTvEvent;
    private Shortcuts.Stroke tvCandidate;
    private String calibration;
    private TextView keyTitle, keyDetail, keyHint;
    private final Runnable silence = () -> {
        if (!scanMode) return;
        keyTitle.setText(sawDirection ? "方向键已收到，未收到新按键" : "还没有收到按键");
        keyDetail.setText(sawDirection ? "如果刚才按过 TV，它可能只发出红外码。请查看 SK-RM9300 学习方法。"
                : "先按方向键，检查遥控器是否正常连接，再短按 TV 键。");
        noTvEvent = compareTv && sawDirection;
        keyHint.setText(noTvEvent ? "确定查看「双击语音键代替 TV」  ·  返回查看红外学习方法"
                : "可以继续检测，或按返回查看 TV 键与遥控器检测");
    };

    @Override protected void onCreate(Bundle saved) {
        super.onCreate(saved);
        shortcuts = new Shortcuts(this);
        shortcuts.provision();
        FirstBoot.initialize(this);
        bindings = new Bindings(this, shortcuts);
        radios = new RadioPages(this);
        menus = new SettingsPages(this, radios, bindings);
        route(getIntent());
    }

    private void route(Intent intent) {
        clearCapture();
        categories.clear();
        for (int i = 0; i < TITLES.length; i++) if (menus.supports(i)) categories.add(i);
        String action = intent.getAction();
        boolean models = (ROUTE + "models").equals(action);
        boolean audio = (ROUTE + Shortcuts.AUDIO).equals(action);
        int standard = SettingsRoutes.category(action);
        if (standard >= 0 && !categories.contains(standard)) standard = 2;
        select(standard >= 0 ? standard : models ? 4 : audio ? 1 : 0,
                standard < 0 && !models && !audio && !(ROUTE + Shortcuts.NETWORK).equals(action));
        if (models) { path.peek().tab = 1; menus.models(); }
        SettingsRoutes.open(this, intent, menus, radios);
    }

    private void select(int index, boolean sidebar) {
        if (showing("蓝牙与配件")) radios.stopScan();
        path.clear();
        tile = index;
        changing = true;
        try { menus.open(index); } finally { changing = false; }
        rail = sidebar;
        path.peek().onTabs = sidebar;
        redraw();
    }

    @Override protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        route(intent);
    }

    @Override protected void onResume() {
        super.onResume();
        access.invalidate();
        started = true;
        KeyRelay.attach(this);
        radios.resume();
        redraw();
    }

    @Override protected void onPause() {
        started = false;
        confirmSheet = null;
        KeyRelay.detach(this);
        clearCapture();
        page.removeCallbacks(update);
        radios.pause();
        super.onPause();
    }

    @Override public boolean dispatchKeyEvent(KeyEvent event) {
        if (KeyRelay.route(this, shortcuts, event)) return true;
        int code = event.getKeyCode();
        if (code == KeyEvent.KEYCODE_ESCAPE) {
            if (event.getAction() == KeyEvent.ACTION_UP && !event.isCanceled()) onBackPressed();
            return true;
        }
        if (scanMode && code != KeyEvent.KEYCODE_BACK
                && code != KeyEvent.KEYCODE_POWER) {
            if (event.getAction() == KeyEvent.ACTION_DOWN && event.getRepeatCount() == 0 && !event.isCanceled()) {
                inspect(new Shortcuts.Stroke(event));
            }
            return true;
        }
        if (!scanMode && !path.isEmpty() && code >= KeyEvent.KEYCODE_DPAD_UP
                && code <= KeyEvent.KEYCODE_DPAD_RIGHT) {
            if (event.getAction() == KeyEvent.ACTION_DOWN) navigate(code);
            return true;
        }
        // The network callback can rebuild rows between key down and up. A fresh
        // view has no Android pressed state. Route OK to the same logical row
        // as the directional navigator, never to a new page or a changed entry.
        if (!scanMode && !path.isEmpty() && (code == KeyEvent.KEYCODE_DPAD_CENTER
                || code == KeyEvent.KEYCODE_ENTER || code == KeyEvent.KEYCODE_NUMPAD_ENTER)) {
            Sheet sheet = path.peek();
            int row = rail ? -2 : sheet.onTabs ? -1 : sheet.selected;
            String title = row >= 0 && row < items.size() ? items.get(row).title : "";
            if (event.getAction() == KeyEvent.ACTION_DOWN && event.getRepeatCount() == 0) {
                confirmSheet = sheet;
                confirmKey = code;
                confirmRow = row;
                confirmTitle = title;
            } else if (event.getAction() == KeyEvent.ACTION_UP) {
                boolean same = confirmSheet == sheet && confirmKey == code && confirmRow == row
                        && title.equals(confirmTitle);
                confirmSheet = null;
                if (!event.isCanceled() && same) {
                    if (rail) navigation.get(categories.indexOf(tile)).performClick();
                    else if (sheet.onTabs) tabs.get(sheet.tab).performClick();
                    else if (row >= sheet.first && row - sheet.first < focusables.size())
                        focusables.get(row - sheet.first).performClick();
                }
            }
            return true;
        }
        boolean result = super.dispatchKeyEvent(event);
        if ((code == KeyEvent.KEYCODE_VOLUME_UP || code == KeyEvent.KEYCODE_VOLUME_DOWN
                || code == KeyEvent.KEYCODE_VOLUME_MUTE) && event.getAction() == KeyEvent.ACTION_UP) refreshSoon();
        return result;
    }

    @Override public void onBackPressed() {
        if (showing("蓝牙与配件")) radios.stopScan();
        confirmSheet = null;
        if (scanMode) clearCapture();
        else if (path.size() > 1) path.pop();
        else if (!rail) rail = true;
        else { finish(); return; }
        redraw();
    }

    void menu(String section, String name, Supplier<List<Entry>> choices) {
        rail = false;
        path.push(new Sheet(section, name, choices));
        redraw();
    }

    int depth() { return path.size(); }

    boolean showing(String caption) { return !path.isEmpty() && path.peek().caption.equals(caption); }

    void returnTo(int depth) {
        while (path.size() > depth) path.pop();
        redraw();
    }

    void refreshSoon() {
        page.removeCallbacks(update);
        if (started) page.postDelayed(update, 240);
    }

    void redraw() {
        if (changing || !started || scanMode || isFinishing()) return;
        if (path.isEmpty()) return;
        Sheet sheet = path.peek();
        items = sheet.build.get();
        sheet.splitAt = 0;
        sheet.labels.clear();
        if (path.size() == 1) {
            switch (tile) {
                case 1: split(sheet, "声音与休眠", "画面与输出", "显示输出"); break;
                case 2:
                    if (items.size() > menus.appHeaderCount) {
                        sheet.splitAt = menus.appHeaderCount;
                        sheet.labels.add("应用与权限");
                        sheet.labels.add("已安装应用");
                    }
                    break;
                case 4: split(sheet, "助手与联网", "收音与模型", "收音设备"); break;
                case 7: split(sheet, "系统与存储", "开发者选项", "网络调试（ADB）", "USB 调试（ADB）"); break;
            }
        }
        if (sheet.splitAt == 0) { sheet.onTabs = false; sheet.tab = 0; }
        else if (!sheet.labels.isEmpty()) {
            sheet.tab = Math.min(sheet.tab, sheet.labels.size() - 1);
            int end = sheet.tab == 0 ? sheet.splitAt : items.size();
            items = items.subList(sheet.tab == 0 ? 0 : sheet.splitAt, end);
        }
        itemCount = items.size();
        sheet.selected = Math.max(0, Math.min(sheet.selected, itemCount - 1));
        renderRows(sheet);
    }

    private void renderRows(Sheet sheet) {
        sheet.first = PanelWindow.start(sheet.first, sheet.selected, itemCount, visibleRows(sheet));
        if (itemCount == 0 && path.size() == 1) rail = true;
        volume = null;
        navigation.clear();
        tabs.clear();
        focusables.clear();
        fresh(0);
        page.setDescendantFocusability(android.view.ViewGroup.FOCUS_BLOCK_DESCENDANTS);
        sidebar();
        content(sheet);
        page.setDescendantFocusability(android.view.ViewGroup.FOCUS_AFTER_DESCENDANTS);
        if (rail || items.isEmpty()) navigation.get(categories.indexOf(tile)).requestFocus();
        else if (sheet.onTabs) tabs.get(sheet.tab).requestFocus();
        else focusables.get(sheet.selected - sheet.first).requestFocus();
        if ((showing("本地模型") && SpeechFiles.downloading()) || showing("网络调试")) {
            page.removeCallbacks(update);
            page.postDelayed(update, 1500);
        }
    }

    private void split(Sheet sheet, String first, String second, String... markers) {
        for (int i = 1; i < items.size(); i++) {
            if (java.util.Arrays.asList(markers).contains(items.get(i).title)) {
                sheet.labels.add(first);
                sheet.labels.add(second);
                sheet.splitAt = i;
                return;
            }
        }
    }

    private void switchTab(Sheet sheet, int tab) {
        if (tab < 0 || tab >= sheet.labels.size()) return;
        sheet.tab = tab;
        sheet.selected = sheet.first = 0;
        sheet.onTabs = true;
        rail = false;
        redraw();
    }

    // Port of HaloTV Lite 329 Panels.kt: preview the category on focus.
    // Up from the first option returns to its own category, never the last one.
    private void navigate(int key) {
        int delta = key == KeyEvent.KEYCODE_DPAD_UP ? -1 : key == KeyEvent.KEYCODE_DPAD_DOWN ? 1 : 0;
        if (rail) {
            int at = categories.indexOf(tile) + delta;
            if (delta != 0 && at >= 0 && at < categories.size()) select(categories.get(at), true);
            else if (key == KeyEvent.KEYCODE_DPAD_RIGHT && itemCount > 0) {
                rail = false;
                redraw();
            }
            return;
        }
        Sheet sheet = path.peek();
        if (sheet.onTabs) {
            if (delta < 0 || (key == KeyEvent.KEYCODE_DPAD_LEFT && sheet.tab == 0)) onBackPressed();
            else if (delta > 0) {
                sheet.onTabs = false;
                redraw();
            } else switchTab(sheet, sheet.tab + (key == KeyEvent.KEYCODE_DPAD_LEFT ? -1 : 1));
            return;
        }
        if (delta == 0 && sheet.selected == 0 && volume != null) {
            changeVolume(key);
            return;
        }
        int next = sheet.selected + delta;
        if (next < 0 && !sheet.labels.isEmpty()) {
            sheet.onTabs = true;
            redraw();
        } else if (key == KeyEvent.KEYCODE_DPAD_LEFT || next < 0) {
            onBackPressed();
        } else if (delta != 0 && next < itemCount) {
            sheet.selected = next;
            if (next < sheet.first || next >= sheet.first + focusables.size()) renderRows(sheet);
            else focusables.get(next - sheet.first).requestFocus();
        }
    }

    private void sidebar() {
        put(page, new View(this), 64, 54, 430, 792).setBackground(MATERIAL.group(50, 1.667f, true));
        put(page, new android.widget.ImageView(this), 98, 84, 58, 58).setImageResource(R.drawable.tide_mark);
        label(page, "潮汐设置", 37, TEXT, 175, 76, 290, 72, LEFT, true);
        for (int id : categories) {
            FrameLayout row = button(80, 172 + navigation.size() * 81, 398, 76, 26,
                    TITLES[id], () -> {
                        if (tile == id && path.size() == 1) { rail = false; redraw(); }
                        else select(id, false);
                    });
            navigation.add(row);
            badge(row, SYMBOLS[id], 18, 15, 46);
            label(row, TITLES[id], 27, TEXT, 85, 0, 254, 76, LEFT, true).setTag(TEXT);
            icon(row, R.drawable.ic_chevron, MUTED, 346, 24, 28).setTag(MUTED);
            row.setBackground(id == tile ? shape(HaloSettingsMaterial.railCurrent, 0, 26) : null);
            View.OnFocusChangeListener style = row.getOnFocusChangeListener();
            row.setOnFocusChangeListener((v, focused) -> {
                style.onFocusChange(v, focused);
                if (!focused) v.setBackground(id == tile ? shape(HaloSettingsMaterial.railCurrent, 0, 26) : null);
            });
        }
    }

    private int visibleRows(Sheet sheet) { return sheet.labels.isEmpty() ? VISIBLE : VISIBLE - 1; }

    private void content(Sheet sheet) {
        String heading = path.size() > 1 ? sheet.section + "   ›   " + sheet.caption : sheet.caption;
        label(page, heading, 40, TEXT, 548, 65, 802, 76, LEFT, true);
        if (itemCount > visibleRows(sheet)) label(page, (sheet.first + 1) + "–" + Math.min(sheet.first + visibleRows(sheet), itemCount)
                + " / " + itemCount, 22, MUTED, 1330, 70, 190, 68, RIGHT, false);
        put(page, new View(this), 534, 763, 1000, 78).setBackground(shape(HaloSettingsMaterial.hintColor, 0, 25));
        icon(page, R.drawable.ic_dot, ACCENT, 558, 785, 34);
        hint = label(page, rail ? "上下切换分类，向右或按确定进入，返回退出" : "返回上一级",
                23, MUTED, 606, 768, 905, 68, LEFT, false);
        hint.setMaxLines(2);
        if (!sheet.labels.isEmpty()) {
            put(page, new View(this), 534, 145, 1000, 64).setBackground(shape(HaloSettingsMaterial.tabTrack, 0, 32));
            for (int i = 0; i < sheet.labels.size(); i++) {
                final int tab = i;
                FrameLayout button = button(540 + i * 496, 151, 492, 52, 26, sheet.labels.get(i), () -> {
                    if (tab != sheet.tab) switchTab(sheet, tab);
                    else { rail = false; sheet.onTabs = false; redraw(); }
                });
                tabs.add(button);
                label(button, sheet.labels.get(i), 24, TEXT, 0, 0, 492, 52, CENTER, true).setTag(TEXT);
                button.setBackground(tab == sheet.tab ? shape(HaloSettingsMaterial.tabCurrent, 0, 26) : null);
            }
            if (sheet.onTabs && !rail) hint.setText("左右切换分组，按下或确定进入，上键返回分类");
        }
        if (items.isEmpty()) {
            label(page, "暂无可用项目", 27, MUTED, 560, 200, 800, 68, LEFT, false);
            return;
        }
        int visible = Math.min(visibleRows(sheet), itemCount - sheet.first);
        HaloSettingsMaterial.OptionColumn group = put(page,
                new HaloSettingsMaterial.OptionColumn(this, 1.667f), 534, sheet.labels.isEmpty() ? 163 : 221, 1000, 24 + visible * 70);
        for (int i = sheet.first; i < sheet.first + visible; i++) {
            final int index = i;
            Entry entry = items.get(i);
            FrameLayout row = new FrameLayout(this);
            group.addView(row, new android.widget.LinearLayout.LayoutParams(-1, 70));
            row.setFocusable(true);
            row.setDefaultFocusHighlightEnabled(false);
            row.setContentDescription(entry.title + "，" + entry.note);
            row.setOnClickListener(v -> {
                rail = false;
                sheet.selected = index;
                sheet.onTabs = false;
                row.requestFocus();
                entry.click.run();
            });
            focusables.add(row);
            boolean slider = i == 0 && tile == 1 && path.size() == 1 && sheet.tab == 0 && entry.symbol == R.drawable.ic_audio;
            boolean pair = tile == 0 && entry.note != null && entry.note.contains("\nIPv6");
            TextView title = label(row, entry.title, 25, TEXT, 26, 0, pair ? 210 : slider ? 292 : 440, 70, LEFT, true);
            TextView value = label(row, slider ? "" : entry.note, pair ? 22 : 23, MUTED, pair ? 240 : 475, 0,
                    pair ? 664 : entry.checked == null ? 435 : 386, 70, pair ? LEFT : RIGHT, false);
            if (pair) {
                value.setMaxLines(2);
                value.setAutoSizeTextTypeUniformWithConfiguration(16, 22, 1, android.util.TypedValue.COMPLEX_UNIT_PX);
            }
            if (slider) volume = put(row, new VolumeStrip(this, false), 350, 6, 593, 58);
            else if (entry.checked == null) icon(row, R.drawable.ic_chevron, MUTED, 922, 23, 24).setTag(MUTED);
            else {
                put(row, new View(this), 887, 16, 64, 38).setBackground(shape(entry.checked
                        ? HaloSettingsMaterial.toggleOn : HaloSettingsMaterial.toggleOff, 0, 19));
                put(row, new View(this), entry.checked ? 916 : 890, 19, 32, 32).setBackground(shape(0xffffffff, 0, 16));
            }
            row.setOnFocusChangeListener((v, focused) -> {
                row.setBackground(focused ? MATERIAL.selection(27) : null);
                title.setTextColor(focused ? 0xffffffff : TEXT);
                value.setTextColor(focused ? 0xffffffff : MUTED);
                if (row.getChildAt(2) instanceof android.widget.ImageView)
                    ((android.widget.ImageView) row.getChildAt(2)).setColorFilter(focused ? 0xffffffff : MUTED);
                group.invalidate();
                if (!focused) return;
                sheet.selected = index;
                if (pair) hint.setText(path.size() == 1 ? "确定查看有线网络详情" : "确定查看完整地址");
                else if (slider) hint.setText("左右调节媒体音量，确定切换静音，返回分类");
                else hint.setText(entry.title + (android.text.TextUtils.isEmpty(entry.note) ? "" : "  ·  " + entry.note));
            });
        }
    }

    void calibrate(String id) {
        capture(false);
        calibration = id;
        keyTitle.setText(Shortcuts.TV.equals(id) ? "按一下 TV 键" : "按一下主页键");
        keyDetail.setText("把遥控器上报的专用键对应到这个功能，返回取消");
    }

    void captureAppKey() {
        capture(false);
        pickAfterCapture = true;
    }

    void compareTv() {
        capture(true);
        compareTv = true;
        keyTitle.setText("第一步 · 按一次方向键");
        keyDetail.setText("检测遥控器与盒子的连接，再对比 TV 键");
    }

    void capture(boolean diagnostics) {
        confirmSheet = null;
        pickAfterCapture = false;
        compareTv = sawDirection = noTvEvent = false;
        tvCandidate = null;
        scanMode = true;
        detectOnly = diagnostics;
        fresh(0);
        masthead("自定义按键", R.drawable.ic_back);
        icon(page, R.drawable.ic_pad, ACCENT, 733, 194, 134);
        keyTitle = centered(diagnostics ? "按下要检测的按键" : "按一下要绑定的按键", 51, 372, 83, TEXT, true);
        keyDetail = centered("试试 TV 键、彩色键或遥控器上的其他专用键", 28, 465, 105, MUTED, false);
        keyDetail.setMaxLines(3);
        keyHint = centered("方向、确认、电源、音量和返回等系统按键已保留", 25, 608, 53, ACCENT, false);
        hints("返回   结束" + (diagnostics ? "检测" : "学习"), KeyRelay.connected ? "全局按键服务已连接" : "仅检测当前页面");
        page.postDelayed(silence, 6000);
    }

    private void clearCapture() {
        scanMode = false;
        tvCandidate = null;
        calibration = null;
        page.removeCallbacks(silence);
        keyTitle = keyDetail = keyHint = null;
    }

    @Override public boolean observing() { return scanMode && hasWindowFocus(); }
    @Override public boolean microphone() { return false; }
    @Override public void connectionChanged() { refreshSoon(); }

    @Override public void inspect(Shortcuts.Stroke stroke) {
        if (!scanMode) return;
        page.removeCallbacks(silence);
        if (compareTv && tvCandidate != null && stroke.confirm) {
            offerAlias(Shortcuts.TV, tvCandidate);
            return;
        }
        tvCandidate = null;
        if (noTvEvent && stroke.confirm) {
            clearCapture();
            redraw();
            RemoteHelp.backup(this, shortcuts).click.run();
            return;
        }
        noTvEvent = false;
        keyTitle.setText(stroke.title);
        keyDetail.setText(stroke.description);
        if (compareTv) {
            if (stroke.direction) {
                sawDirection = true;
                keyTitle.setText("第二步 · 对准盒子短按 TV 键");
                keyHint.setText("已收到方向键，等待下一次按键…");
                page.postDelayed(silence, 7000);
            } else if (Shortcuts.TV.equals(shortcuts.resolve(stroke.id))) {
                keyHint.setText("已识别为 TV 键 · " + shortcuts.describe(shortcuts.target(Shortcuts.TV)));
            } else if (stroke.bindable && !Shortcuts.MIC.equals(stroke.id)
                    && !Shortcuts.HOME.equals(shortcuts.resolve(stroke.id))) {
                tvCandidate = stroke;
                keyHint.setText("若按的是 TV，按确定校准此键 · 返回取消");
            } else {
                keyHint.setText("此键已保留，请尝试其他专用按键");
            }
            return;
        }
        if (calibration != null) {
            String action = calibration;
            String title = Shortcuts.TV.equals(action) ? "TV 键" : "主页键";
            if (action.equals(stroke.id)) {
                keyHint.setText("已识别为" + title + "，按返回结束");
                return;
            }
            if (!stroke.bindable || Shortcuts.MIC.equals(stroke.id) || Shortcuts.TV.equals(stroke.id)) {
                keyHint.setText("此键已保留，请尝试其他专用键");
                return;
            }
            offerAlias(action, stroke);
            return;
        }
        if (Shortcuts.HOME.equals(stroke.id)) {
            keyHint.setText("主页键已识别 · 退出检测后按此键返回默认桌面");
            return;
        }
        if (detectOnly || !stroke.bindable) {
            keyHint.setText(stroke.bindable ? "可绑定，按其他键继续检测" : "系统保留键，请尝试其他专用按键");
            return;
        }
        clearCapture();
        String logical = shortcuts.resolve(stroke.id);
        if (Shortcuts.HOME.equals(logical)) {
            redraw();
            tip("该键已校准为主页键，请先恢复默认键码");
            return;
        }
        String title = Shortcuts.TV.equals(logical) ? "TV 键" : stroke.title;
        if (pickAfterCapture) bindings.pickApp(logical, title, stroke.description);
        else bindings.options(logical, title, stroke.description);
    }

    private void offerAlias(String action, Shortcuts.Stroke stroke) {
        String title = Shortcuts.TV.equals(action) ? "TV 键" : "主页键";
        clearCapture();
        redraw();
        confirm("校准" + title, stroke.description + "\n此键将优先执行" + title + "的功能。", "保存", () -> {
            shortcuts.alias(action, stroke.id);
            tip("已保存" + title);
        });
    }
}
