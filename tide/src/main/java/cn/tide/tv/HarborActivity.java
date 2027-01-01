package cn.tide.tv;

import android.content.Intent;
import android.os.Build;
import android.os.Bundle;
import android.view.KeyEvent;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.TextView;

import java.text.SimpleDateFormat;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.function.Supplier;

public final class HarborActivity extends SeaActivity implements KeyRelay.Window {
    static final String ROUTE = "cn.tide.tv.page.";
    private static final int PAGE_SIZE = 6;
    private static final int[] SYMBOLS = {R.drawable.ic_lan, R.drawable.ic_media, R.drawable.ic_apps,
            R.drawable.ic_pad, R.drawable.ic_voice, R.drawable.ic_system};
    private static final String[] TITLES = {"网络连接", "画面与声音", "应用管理", "遥控与按键", "语音与模型", "设备与系统"};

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
        int selected;
        Sheet(String section, String caption, Supplier<List<Entry>> build) {
            this.section = section;
            this.caption = caption;
            this.build = build;
        }
    }

    private final ArrayDeque<Sheet> path = new ArrayDeque<>();
    private final List<View> focusables = new ArrayList<>();
    private final Runnable update = this::redraw;
    private int tile, itemCount;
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
    private boolean scanMode, detectOnly, pickAfterCapture;
    private String calibration;
    private TextView keyTitle, keyDetail, keyHint;
    private final Runnable silence = () -> {
        if (!scanMode) return;
        keyTitle.setText("还没有收到按键");
        keyDetail.setText("请按方向键对照。如果只有 TV 键无响应，请检查连接方式或换一个专用键。");
        keyHint.setText("若遥控器只向电视发送红外信号，盒子无法学习这个键。");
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
        path.clear();
        tile = 0;
        clearCapture();
        if ((ROUTE + Shortcuts.NETWORK).equals(intent.getAction())) menus.open(0);
        if ((ROUTE + "models").equals(intent.getAction())) {
            menus.open(4);
            menus.models();
        }
        if ((ROUTE + Shortcuts.AUDIO).equals(intent.getAction())) menus.open(1);
    }

    @Override protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        route(intent);
        redraw();
    }

    @Override protected void onResume() {
        super.onResume();
        started = true;
        KeyRelay.attach(this);
        radios.resume();
        redraw();
    }

    @Override protected void onPause() {
        started = false;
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
        if (event.getAction() == KeyEvent.ACTION_DOWN && !path.isEmpty()) {
            Sheet sheet = path.peek();
            int index = sheet.selected;
            if (index == 0 && volume != null && (code == KeyEvent.KEYCODE_DPAD_LEFT
                    || code == KeyEvent.KEYCODE_DPAD_RIGHT)) {
                changeVolume(code);
                return true;
            }
            if (code == KeyEvent.KEYCODE_DPAD_DOWN) index++;
            else if (code == KeyEvent.KEYCODE_DPAD_UP) index--;
            else if (code == KeyEvent.KEYCODE_DPAD_RIGHT && itemCount > PAGE_SIZE) index += PAGE_SIZE;
            else if (code == KeyEvent.KEYCODE_DPAD_LEFT && itemCount > PAGE_SIZE) index -= PAGE_SIZE;
            else return super.dispatchKeyEvent(event);
            index = Math.max(0, Math.min(itemCount - 1, index));
            if (sheet.selected / PAGE_SIZE != index / PAGE_SIZE) {
                sheet.selected = index;
                redraw();
            } else if (!focusables.isEmpty()) focusables.get(index % PAGE_SIZE).requestFocus();
            return true;
        }
        boolean result = super.dispatchKeyEvent(event);
        if ((code == KeyEvent.KEYCODE_VOLUME_UP || code == KeyEvent.KEYCODE_VOLUME_DOWN
                || code == KeyEvent.KEYCODE_VOLUME_MUTE) && event.getAction() == KeyEvent.ACTION_UP) refreshSoon();
        return result;
    }

    @Override public void onBackPressed() {
        if (showing("蓝牙与配件")) radios.stopScan();
        if (scanMode) clearCapture();
        else if (!path.isEmpty()) path.pop();
        else { finish(); return; }
        redraw();
    }

    void menu(String section, String name, Supplier<List<Entry>> choices) {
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
        if (!started || scanMode || isFinishing()) return;
        int selected = path.isEmpty() ? tile : path.peek().selected;
        volume = null;
        focusables.clear();
        fresh(path.isEmpty() ? 0 : 0x94101424);
        if (path.isEmpty()) dashboard();
        else sheet(path.peek(), selected);
        if (showing("本地模型") && SpeechFiles.downloading()) {
            page.removeCallbacks(update);
            page.postDelayed(update, 1200);
        }
        if (focusables.isEmpty()) return;
        int desired = path.isEmpty() ? selected : Math.min(selected, itemCount - 1) % PAGE_SIZE;
        View focus = focusables.get(Math.max(0, desired));
        focus.requestFocus();
        if (focus.isFocused()) focus.getOnFocusChangeListener().onFocusChange(focus, true);
    }

    private void track(FrameLayout item, int position) {
        View.OnFocusChangeListener style = item.getOnFocusChangeListener();
        item.setOnFocusChangeListener((v, active) -> {
            style.onFocusChange(v, active);
            if (!active) return;
            if (path.isEmpty()) tile = position;
            else path.peek().selected = position;
        });
        focusables.add(item);
    }

    private void dashboard() {
        masthead("潮汐设置", R.drawable.ic_wave);
        int hour = Calendar.getInstance().get(Calendar.HOUR_OF_DAY);
        String greeting = hour < 6 ? "夜深了" : hour < 12 ? "早上好" : hour < 18 ? "下午好" : "晚上好";
        String date = new SimpleDateFormat("M 月 d 日    EEEE", Locale.CHINA).format(new Date());
        label(page, date, 26, MUTED, 94, 154, 600, 43, LEFT, false);
        label(page, greeting, 78, WHITE, 89, 203, 770, 112, LEFT, true);
        label(page, "试试说「打开小白文件管理器」", 25, WHITE, 320, 336, 685, 74, LEFT, false);
        String[] notes = {Device.connection(this), Device.display(this) + "   ·   音量 " + Device.percent(this) + "%",
                Device.apps(this).size() + " 个可打开的应用", radios.buttonSummary(),
                AssistantPrefs.online(this) ? "本地识别   ·   联网问答" : "本地识别   ·   离线模式",
                "Android " + Build.VERSION.RELEASE + "   ·   可用 " + Device.free(this)};
        for (int i = 0; i < TITLES.length; i++) {
            final int index = i;
            FrameLayout card = button(90 + 480 * (i % 3), 466 + 160 * (i / 3), 460, 140, 32,
                    TITLES[i] + "，" + notes[i], () -> menus.open(index));
            int symbol = i == 0 && Device.wifi(this) != null ? R.drawable.ic_network : SYMBOLS[i];
            badge(card, symbol, 27, 35, 70);
            label(card, TITLES[i], 32, WHITE, 116, 24, 327, 49, LEFT, true).setTag(WHITE);
            label(card, notes[i], 22, MUTED, 116, 75, 330, 41, LEFT, false).setTag(MUTED);
            track(card, i);
        }
        FrameLayout assistant = pill(90, 336, 208, R.drawable.ic_voice, "小潮助手", () -> TalkActivity.open(this, true));
        track(assistant, 6);
        for (int i = 0; i < 3; i++) focusables.get(i).setNextFocusUpId(assistant.getId());
        assistant.setNextFocusDownId(focusables.get(0).getId());
        hints("方向键   选择       确定   进入       返回   退出", Build.MODEL);
    }

    private void sheet(Sheet sheet, int selected) {
        List<Entry> items = sheet.build.get();
        itemCount = items.size();
        int current = Math.max(0, Math.min(itemCount - 1, selected));
        sheet.selected = current;
        int first = current / PAGE_SIZE * PAGE_SIZE;
        masthead(sheet.section, R.drawable.ic_back);
        label(page, sheet.caption, 54, WHITE, 90, 127, 1280, 86, LEFT, true);
        if (itemCount > PAGE_SIZE) {
            String position = (first / PAGE_SIZE + 1) + " / " + ((itemCount + PAGE_SIZE - 1) / PAGE_SIZE);
            label(page, position, 26, MUTED, 1360, 145, 145, 60, RIGHT, false);
        }
        if (items.isEmpty()) centered("暂无可选项目，按返回键退出", 30, 410, 80, WHITE, false);
        int visible = Math.min(PAGE_SIZE, items.size() - first);
        if (visible > 0) {
            put(page, new View(this), 90, 233, 1420, visible * 90)
                    .setBackground(shape(0xbb323449, HAIRLINE, 31));
        }
        for (int i = first; i < first + visible; i++) {
            Entry entry = items.get(i);
            int y = 238 + (i - first) * 90;
            if (i > first) put(page, new View(this), 186, y - 5, 1298, 1).setBackgroundColor(HAIRLINE);
            FrameLayout line = button(98, y, 1404, 80, 23,
                    entry.title + "，" + entry.note, entry.click);
            badge(line, entry.symbol, 20, 15, 50);
            label(line, entry.title, 29, WHITE, 89, 0, 670, 80, LEFT, true).setTag(WHITE);
            if (i == 0 && sheet.caption.equals("画面与声音")) {
                volume = put(line, new VolumeStrip(this, false), 679, 8, 686, 64);
                track(line, i);
                continue;
            }
            label(line, entry.note, 24, MUTED, 718, 0, entry.checked == null ? 616 : 568, 80, RIGHT, false).setTag(MUTED);
            if (entry.checked == null) icon(line, R.drawable.ic_chevron, MUTED, 1349, 25, 30).setTag(MUTED);
            else indicator(line, entry.checked);
            track(line, i);
        }
        hints(volume == null ? "上下键   选择       确定   操作       返回   上一级" : "选中媒体音量后，左右调节音量，确定切换静音", itemCount > PAGE_SIZE ? "左右键   翻页" : "");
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

    void capture(boolean diagnostics) {
        pickAfterCapture = false;
        scanMode = true;
        detectOnly = diagnostics;
        fresh(0xbd131326);
        masthead("自定义按键", R.drawable.ic_back);
        icon(page, R.drawable.ic_pad, ACCENT, 733, 194, 134);
        keyTitle = centered(diagnostics ? "按下要检测的按键" : "按一下要绑定的按键", 51, 372, 83, WHITE, true);
        keyDetail = centered("试试 TV 键、彩色键或遥控器上的其他专用键", 29, 472, 64, MUTED, false);
        keyHint = centered("方向、确认、电源、音量和返回等系统按键已保留", 25, 608, 53, ACCENT, false);
        hints("返回   结束" + (diagnostics ? "检测" : "学习"), KeyRelay.connected ? "全局按键服务已连接" : "仅检测当前页面");
        page.postDelayed(silence, 6000);
    }

    private void clearCapture() {
        scanMode = false;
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
        keyTitle.setText(stroke.title);
        keyDetail.setText(stroke.description);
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
            clearCapture();
            redraw();
            confirm("校准" + title, stroke.description + "\n此键将优先执行" + title + "的功能。", "保存", () -> {
                shortcuts.alias(action, stroke.id);
                tip("已保存" + title);
            });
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
}
