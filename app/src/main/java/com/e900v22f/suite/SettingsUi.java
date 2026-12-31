package com.e900v22f.suite;

import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Typeface;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.StateListDrawable;
import android.text.TextUtils;
import android.util.DisplayMetrics;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.accessibility.AccessibilityNodeInfo;
import android.widget.AbsListView;
import android.widget.BaseAdapter;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.ScrollView;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.List;

import static com.e900v22f.suite.SettingsActivity.*;

/** TV layout in a 960 x 540 safe frame, with one shared back stack and in-window dialogs. */
final class SettingsUi {
    enum Page {
        NETWORK("网络连接", R.drawable.symbol_network, "连接 Wi-Fi 或以太网，检查网络状态和地址。", "网络与诊断", "热点与共享"),
        MEDIA("显示与声音", R.drawable.symbol_media, "调整音量、音频输出和显示模式。", "声音与画面", "音效与动效"),
        HOME("桌面外观", R.drawable.symbol_home, "选择桌面文字颜色，调整设置图标的位置、显示方式和旁边的快捷入口。", "文字与快捷图标", "壁纸与屏保", "默认桌面"),
        APPS("应用与底栏", R.drawable.symbol_apps, "管理已安装应用、桌面排列和底栏图标。", "应用管理", "桌面布局", "底栏样式"),
        CLOCK("时钟与天气", R.drawable.symbol_clock, "调整桌面时钟、日期、天气和系统时间。", "时钟与日期", "天气与状态", "系统时间"),
        REMOTE("遥控与蓝牙", R.drawable.symbol_remote, "配对蓝牙设备，测试遥控器或为按键指定应用。", "遥控与配对", "按键绑定应用"),
        VOICE("语音助手", R.drawable.symbol_voice, "使用语音问答、听写和设备控制，管理联网与本地模型。", "问答与听写", "联网与播报"),
        FAMILY("个人与家庭", R.drawable.symbol_people, "设置桌面问候语和头像，查看家庭模式与手机连接。", "个人信息", "儿童与长辈", "手机连接"),
        SYSTEM("系统与权限", R.drawable.symbol_system, "查看存储、管理权限、输入法和电源。", "存储与权限", "语言与输入", "电源与重置"),
        ABOUT("关于设备", R.drawable.symbol_about, "查看系统版本、在线更新、运行记录和许可信息。", "设备与更新", "诊断与支持");

        final String title, description;
        final int symbol;
        final String[] tabs;

        Page(String title, int symbol, String description, String... tabs) {
            this.title = title;
            this.symbol = symbol;
            this.description = description;
            this.tabs = tabs;
        }
    }

    enum Zone { SIDEBAR, TABS, LIST }

    static final class Shortcuts {
        final String[] labels;
        final List<Integer> selection;
        final java.util.function.IntConsumer change;
        final boolean connected;

        Shortcuts(String[] labels, List<Integer> selection, boolean connected, java.util.function.IntConsumer change) {
            this.labels = labels;
            this.selection = selection;
            this.change = change;
            this.connected = connected;
        }
    }

    static final class Row {
        final String title, detail;
        final Runnable action;
        final boolean warning;
        final String pkg;
        final float fraction;
        final Boolean checked;
        Shortcuts shortcuts;
        Row(String title, String detail, boolean warning, String pkg, Boolean checked, float fraction, Runnable action) {
            this.title = title;
            this.detail = detail;
            this.warning = warning;
            this.pkg = pkg;
            this.fraction = fraction;
            this.checked = checked;
            this.action = action;
        }
    }

    private static final int INK = 0xff22232a, SLATE = 0xff464954, BLUE = 0xff16698c;
    private static final int LINE = 0x45bac5d4, FOCUS = 0xfffff7ef;
    private static final int HEIGHT = 42, GAP = 5, SHORTCUT_HEIGHT = 126;
    private final SettingsActivity host;
    private final float scale;
    private final FrameLayout root, stage;
    private final SettingsOverview home;
    private final LinearLayout tabs;
    private final TextView header, note;
    private final ListView list;
    private final List<Row> items = new ArrayList<>();
    private final Rows adapter = new Rows();
    private Modal modal;
    private Page current = Page.NETWORK;
    private Zone zone = Zone.SIDEBAR;
    private int selected, tab, chip;
    private boolean nested;
    private String title;
    private int pressedKey = -1;
    private long pressedTime;
    private Row pressedRow;

    SettingsUi(SettingsActivity host) {
        this.host = host;
        DisplayMetrics dm = new DisplayMetrics();
        host.getWindowManager().getDefaultDisplay().getRealMetrics(dm);
        scale = Math.min(dm.widthPixels / 960f, dm.heightPixels / 540f);
        immersive();
        stage = new FrameLayout(host);
        stage.addView(new Twilight(host), -1, -1);
        root = new FrameLayout(host);
        root.setLayoutDirection(View.LAYOUT_DIRECTION_LTR);
        stage.addView(root, new FrameLayout.LayoutParams(px(960), px(540), Gravity.CENTER));

        home = new SettingsOverview(host, this);
        root.addView(home, at(40, 31, 237, 488));
        header = text("", 25, WHITE, true);
        header.setOnClickListener(v -> { if (nested) host.backOneLevel(); });
        header.setFocusable(false);
        root.addView(header, at(311, 31, 609, 44));
        tabs = box(false);
        tabs.setGravity(Gravity.CENTER_VERTICAL);
        root.addView(tabs, at(311, 77, 609, 50));
        divider(127);
        list = new ListView(host);
        list.setChoiceMode(ListView.CHOICE_MODE_NONE);
        list.setFocusableInTouchMode(true);
        list.setDefaultFocusHighlightEnabled(false);
        list.setVerticalScrollBarEnabled(false);
        list.setDivider(new ColorDrawable(0));
        list.setDividerHeight(px(GAP));
        list.setSelector(new ColorDrawable(0));
        list.setOverScrollMode(View.OVER_SCROLL_NEVER);
        list.setAdapter(adapter);
        list.setOnItemClickListener((parent, view, index, id) -> activate(index));
        list.setOnFocusChangeListener((v, focused) -> highlight());
        list.setOnScrollListener(new AbsListView.OnScrollListener() {
            @Override public void onScrollStateChanged(AbsListView view, int state) { }
            @Override public void onScroll(AbsListView view, int first, int count, int total) { highlight(); }
        });
        root.addView(list, at(311, 140, 609, 332));
        divider(479);
        root.addView(image(R.drawable.symbol_about, CYAN), at(315, 492, 16, 16));
        note = text("", 13, 0xffd5deeb, false);
        note.setMaxLines(2);
        root.addView(note, at(340, 479, 576, 42));
        host.setContentView(stage);
        home.loadVersion();
    }

    void immersive() {
        Window window = host.getWindow();
        window.setStatusBarColor(BG);
        window.setNavigationBarColor(BG);
        window.getDecorView().setSystemUiVisibility(View.SYSTEM_UI_FLAG_FULLSCREEN | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                | View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION);
    }

    private void divider(int y) {
        View line = new View(host);
        line.setBackgroundColor(LINE);
        root.addView(line, at(311, y, 609, 1));
    }

    void close() { home.close(); }
    long firmware() { return home.firmware(); }
    int px(int n) { return n == 0 ? 0 : Math.round(n * scale); }
    private FrameLayout.LayoutParams at(int x, int y, int w, int h) {
        FrameLayout.LayoutParams p = new FrameLayout.LayoutParams(px(w), px(h), Gravity.LEFT | Gravity.TOP);
        p.setMargins(px(x), px(y), 0, 0);
        return p;
    }

    ImageView image(int res, int tint) {
        ImageView icon = new ImageView(host);
        icon.setImageResource(res);
        icon.setColorFilter(tint);
        icon.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        return icon;
    }

    LinearLayout box(boolean column) {
        LinearLayout view = new LinearLayout(host);
        view.setOrientation(column ? LinearLayout.VERTICAL : LinearLayout.HORIZONTAL);
        return view;
    }

    TextView text(String value, int size, int color, boolean medium) {
        TextView t = new TextView(host);
        t.setText(value);
        t.setTextColor(color);
        t.setTextSize(TypedValue.COMPLEX_UNIT_PX, px(size));
        t.setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
        t.setTypeface(medium ? Typeface.DEFAULT_BOLD : Typeface.DEFAULT);
        t.setMaxLines(1);
        t.setEllipsize(TextUtils.TruncateAt.END);
        t.setIncludeFontPadding(false);
        return t;
    }

    GradientDrawable color(int fill, int outline, int width, int radius) {
        GradientDrawable shape = new GradientDrawable();
        shape.setColor(fill);
        shape.setCornerRadius(px(radius));
        if (width > 0) shape.setStroke(px(width), outline);
        return shape;
    }

    int index() { return selected; }
    Zone zone() { return zone; }

    void show(Page page, int section, String heading, boolean child, List<Row> rows, int index, Zone focus) {
        boolean same = page == current && section == tab && heading.equals(title) && child == nested;
        View old = same ? list.getChildAt(index - list.getFirstVisiblePosition()) : null;
        int offset = old == null ? -1 : old.getTop();
        current = page;
        title = heading;
        nested = child;
        tab = section;
        if (!same) {
            pressedKey = -1;
            chip = 0;
            header.setText(child ? "‹  " + heading : page.title);
            buildTabs();
        }
        items.clear();
        items.addAll(rows);
        selected = Math.max(0, Math.min(items.size() - 1, index));
        if (items.get(selected).shortcuts == null) chip = 0;
        adapter.notifyDataSetChanged();
        focus(focus);
        position(offset < 0 ? Math.min(3, selected) * px(HEIGHT + GAP) : offset);
    }

    private void buildTabs() {
        tabs.removeAllViews();
        String[] labels = nested ? new String[]{current.title + "  /  " + current.tabs[tab]} : current.tabs;
        for (int i = 0; i < labels.length; i++) {
            int n = i;
            TextView button = text(labels[i], 14, WHITE, true);
            button.setGravity(Gravity.CENTER);
            button.setPadding(px(14), 0, px(14), 0);
            button.setOnClickListener(v -> {
                if (nested) host.backOneLevel();
                else if (n == tab) focus(Zone.LIST);
                else host.section(n);
            });
            button.setFocusableInTouchMode(true);
            button.setDefaultFocusHighlightEnabled(false);
            LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(-2, px(34));
            params.rightMargin = px(6);
            tabs.addView(button, params);
        }
    }

    void focus(Zone next) {
        zone = next;
        pressedKey = -1;
        home.select(current, next == Zone.SIDEBAR);
        for (int i = 0; i < tabs.getChildCount(); i++) {
            TextView button = (TextView) tabs.getChildAt(i);
            boolean chosen = nested || i == tab;
            boolean active = chosen && next == Zone.TABS;
            button.setBackground(active ? color(FOCUS, 0, 0, 18) : chosen
                    ? color(0xff19445e, 0xff7bc5eb, 1, 18) : null);
            button.setTextColor(active ? INK : chosen ? WHITE : MIST);
            if (active) button.requestFocus();
        }
        if (next == Zone.LIST) list.requestFocus();
        updateNote();
    }

    private void updateNote() {
        if (items.isEmpty()) return;
        Row row = items.get(selected);
        String hint = zone == Zone.LIST ? row.detail : current.description;
        if (zone == Zone.LIST && TextUtils.isEmpty(hint)) hint = host.halo.hint();
        if (zone == Zone.LIST && row.fraction >= 0 && row.action != null)
            hint = current == Page.MEDIA ? "按确定打开音量调节，左右键调整音量。" : "按确定刷新存储与内存用量。";
        if (nested && items.size() > 7) hint = (selected + 1) + "  /  " + items.size() + "     " + hint;
        note.setText(TextUtils.isEmpty(hint) ? current.description : hint);
        highlight();
    }

    private int rowHeight(int index) {
        return px(items.get(index).shortcuts == null ? HEIGHT : SHORTCUT_HEIGHT);
    }

    private void position(int offset) {
        int height = list.getHeight() > 0 ? list.getHeight() : px(332);
        list.setSelectionFromTop(selected, Math.max(0, Math.min(offset, height - rowHeight(selected))));
    }

    // Use our own cursor so a fast DOWN + OK works before ListView finishes laying out.
    private void moveTo(int index) {
        int target = Math.max(0, Math.min(items.size() - 1, index));
        int first = Math.max(0, list.getFirstVisiblePosition());
        int offset = list.getChildCount() == 0 ? 0 : list.getChildAt(0).getTop();
        for (int i = first; i < target; i++) offset += rowHeight(i) + px(GAP);
        if (target != selected) chip = 0;
        selected = target;
        position(target < first ? 0 : offset);
        updateNote();
    }

    private void highlight() {
        for (int i = 0; i < list.getChildCount(); i++) {
            View row = list.getChildAt(i);
            row.setActivated(zone == Zone.LIST && list.getFirstVisiblePosition() + i == selected);
            if (row instanceof ShortcutCell) ((ShortcutCell) row).paintChoices();
        }
    }

    private void activate(int index) {
        if (index < 0 || index >= items.size()) return;
        Row row = items.get(index);
        selected = index;
        focus(Zone.LIST);
        if (row.shortcuts != null) host.perform(() -> row.shortcuts.change.accept(chip));
        else if (row.action == null) host.info(row.title, row.detail);
        else host.perform(row.action);
    }

    boolean dispatch(KeyEvent event) {
        if (modal != null) return modal.key(event);
        if (items.isEmpty()) return false;
        int k = event.getKeyCode();
        boolean down = event.getAction() == KeyEvent.ACTION_DOWN;
        if (k == KeyEvent.KEYCODE_ENTER || k == KeyEvent.KEYCODE_DPAD_CENTER || k == KeyEvent.KEYCODE_NUMPAD_ENTER) {
            if (down && event.getRepeatCount() == 0) {
                pressedKey = k;
                pressedTime = event.getDownTime();
                pressedRow = items.get(selected);
            } else if (event.getAction() == KeyEvent.ACTION_UP) {
                boolean paired = pressedKey == k && pressedTime == event.getDownTime() && !event.isCanceled();
                pressedKey = -1;
                if (paired && zone != Zone.LIST) focus(Zone.LIST);
                else if (paired && items.get(selected) == pressedRow) activate(selected);
                pressedRow = null;
            }
            return true;
        }
        if (k != KeyEvent.KEYCODE_DPAD_UP && k != KeyEvent.KEYCODE_DPAD_DOWN
                && k != KeyEvent.KEYCODE_DPAD_LEFT && k != KeyEvent.KEYCODE_DPAD_RIGHT) return false;
        if (!down) return true;
        pressedKey = -1;
        int step = k == KeyEvent.KEYCODE_DPAD_UP || k == KeyEvent.KEYCODE_DPAD_LEFT ? -1 : 1;
        boolean vertical = k == KeyEvent.KEYCODE_DPAD_UP || k == KeyEvent.KEYCODE_DPAD_DOWN;
        if (zone == Zone.SIDEBAR) {
            if (vertical) home.move(step);
            else if (step > 0 && event.getRepeatCount() == 0) focus(Zone.TABS);
        } else if (zone == Zone.TABS) {
            if (k == KeyEvent.KEYCODE_DPAD_DOWN) focus(Zone.LIST);
            else if (k == KeyEvent.KEYCODE_DPAD_LEFT && tab == 0) focus(Zone.SIDEBAR);
            else if (!vertical && tab + step < current.tabs.length) host.section(tab + step);
        } else if (items.get(selected).shortcuts != null && moveShortcut(k)) {
            highlight();
        } else if (k == KeyEvent.KEYCODE_DPAD_LEFT && event.getRepeatCount() == 0) {
            host.backOneLevel();
        } else if (vertical) {
            if (selected == 0 && step < 0 && !nested) focus(Zone.TABS);
            else moveTo(selected + step);
        }
        return true;
    }

    private boolean moveShortcut(int key) {
        if (key == KeyEvent.KEYCODE_DPAD_RIGHT && chip < 5) chip++;
        else if (key == KeyEvent.KEYCODE_DPAD_LEFT && chip > 0) chip--;
        else if (key == KeyEvent.KEYCODE_DPAD_DOWN && chip < 4) chip = Math.min(5, chip + 4);
        else if (key == KeyEvent.KEYCODE_DPAD_UP && chip >= 4) chip -= 4;
        else return false;
        return true;
    }

    private final class ShortcutCell extends LinearLayout {
        final TextView[] buttons = new TextView[6];
        final TextView count;
        Shortcuts options;

        ShortcutCell(Context context) {
            super(context);
            setLayoutParams(new AbsListView.LayoutParams(-1, px(SHORTCUT_HEIGHT)));
            setGravity(Gravity.CENTER_VERTICAL);
            setPadding(px(16), 0, px(10), 0);
            setBackground(color(0x994e515c, LINE, 1, 11));
            addView(text("桌面快捷栏", 15, WHITE, true), px(175), -1);
            LinearLayout body = box(true);
            LinearLayout line = null;
            for (int i = 0; i < buttons.length; i++) {
                int n = i;
                if (i == 0 || i == 4) {
                    line = box(false);
                    body.addView(line, -1, px(37));
                }
                TextView button = text("", 13, WHITE, true);
                buttons[i] = button;
                button.setGravity(Gravity.CENTER);
                button.setOnClickListener(v -> {
                    chip = n;
                    activate(items.indexOf(getTag()));
                });
                button.setFocusable(false);
                LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(px(i == 1 || i == 3 ? 66 : 94), px(32));
                params.rightMargin = px(6);
                line.addView(button, params);
            }
            count = text("", 12, MIST, false);
            body.addView(count, -1, px(24));
            addView(body, new LinearLayout.LayoutParams(0, -2, 1));
        }

        void paintChoices() {
            if (options == null) return;
            for (int i = 0; i < buttons.length; i++) {
                boolean chosen = options.selection.contains(i);
                boolean active = isActivated() && chip == i;
                TextView button = buttons[i];
                button.setText((chosen ? "✓ " : "") + options.labels[i]);
                button.setSelected(chosen);
                button.setTextColor(active ? INK : WHITE);
                button.setBackground(color(active ? FOCUS : chosen ? 0xff27698c : 0xff686d7b,
                        chosen ? 0xff97d8ff : LINE, 1, 17));
            }
            count.setText(!options.connected ? "连接 HaloTV 后，按选中顺序添加最多三项。" : "已选 " + options.selection.size() + "/3 项，按选中顺序排列，再按一次移除。");
        }
    }

    private final class Rows extends BaseAdapter {
        @Override public int getCount() { return items.size(); }
        @Override public Row getItem(int index) { return items.get(index); }
        @Override public long getItemId(int index) { return index; }
        @Override public int getViewTypeCount() { return 2; }
        @Override public int getItemViewType(int index) { return getItem(index).shortcuts == null ? 0 : 1; }
        @Override public View getView(int index, View recycled, ViewGroup parent) {
            if (getItemViewType(index) == 1) {
                ShortcutCell choices = recycled == null ? new ShortcutCell(host) : (ShortcutCell) recycled;
                choices.setTag(getItem(index));
                choices.options = getItem(index).shortcuts;
                choices.setActivated(zone == Zone.LIST && selected == index);
                choices.paintChoices();
                return choices;
            }
            Cell cell = recycled == null ? new Cell(host) : (Cell) recycled;
            Row row = getItem(index);
            cell.label.setText(row.title);
            cell.value.setText(row.detail);
            cell.value.setVisibility(row.checked != null ? View.GONE : View.VISIBLE);
            cell.setContentDescription(row.checked == null ? null : row.title + "，" + row.detail);
            cell.warning = row.warning;
            host.bindIcon(cell.icon, row.pkg);
            cell.icon.setVisibility(row.pkg == null ? View.GONE : View.VISIBLE);
            cell.meter.setVisibility(row.fraction < 0 ? View.GONE : View.VISIBLE);
            cell.meter.fraction = row.fraction;
            cell.next.setVisibility(row.action == null || row.checked != null ? View.GONE : View.VISIBLE);
            cell.toggle.setVisibility(row.checked == null ? View.GONE : View.VISIBLE);
            cell.spacer.setVisibility(row.checked == null ? View.GONE : View.VISIBLE);
            cell.toggle.on = Boolean.TRUE.equals(row.checked);
            cell.setActivated(zone == Zone.LIST && selected == index);
            cell.paintState();
            return cell;
        }
    }

    private final class Cell extends LinearLayout {
        final TextView label, value;
        final View spacer;
        final ImageView icon, next;
        final ToggleMark toggle;
        final Meter meter;
        boolean warning;
        Cell(Context context) {
            super(context);
            setLayoutParams(new AbsListView.LayoutParams(-1, px(HEIGHT)));
            setGravity(Gravity.CENTER_VERTICAL);
            StateListDrawable surface = new StateListDrawable();
            surface.addState(new int[]{android.R.attr.state_activated}, color(FOCUS, 0, 0, 10));
            surface.addState(new int[]{}, color(0x9950525f, 0x16ffffff, 1, 10));
            setBackground(surface);
            setPadding(px(15), 0, px(12), 0);
            icon = new ImageView(context);
            LinearLayout.LayoutParams ip = new LinearLayout.LayoutParams(px(28), px(28));
            ip.rightMargin = px(10);
            addView(icon, ip);
            label = text("", 15, WHITE, true);
            label.setMaxWidth(px(284));
            addView(label, -2, -1);
            value = text("", 14, 0xffe4e6ed, false);
            value.setGravity(Gravity.END | Gravity.CENTER_VERTICAL);
            value.setPadding(px(12), 0, px(8), 0);
            addView(value, new LinearLayout.LayoutParams(0, -1, 1));
            spacer = new View(context);
            addView(spacer, new LinearLayout.LayoutParams(0, 1, 1));
            meter = new Meter(context);
            LinearLayout.LayoutParams mp = new LinearLayout.LayoutParams(px(96), px(7));
            mp.rightMargin = px(12);
            addView(meter, mp);
            next = image(R.drawable.symbol_chevron, MIST);
            addView(next, px(18), px(18));
            toggle = new ToggleMark(context);
            addView(toggle, px(36), px(20));
        }

        @Override public void onInitializeAccessibilityNodeInfo(AccessibilityNodeInfo info) {
            super.onInitializeAccessibilityNodeInfo(info);
            info.setSelected(isActivated());
            if (toggle.getVisibility() == VISIBLE) {
                info.setCheckable(true);
                info.setChecked(toggle.on);
            }
        }

        @Override public void setActivated(boolean active) {
            if (isActivated() == active) return;
            super.setActivated(active);
            paintState();
        }

        void paintState() {
            boolean active = isActivated();
            label.setTextColor(warning ? (active ? 0xff9c4018 : AMBER) : active ? INK : WHITE);
            value.setTextColor(active ? SLATE : MIST);
            next.setColorFilter(active ? BLUE : MIST);
            toggle.invalidate();
            meter.setActivated(active);
            meter.invalidate();
        }
    }

    private static final class Meter extends View {
        private final Paint pen = new Paint(Paint.ANTI_ALIAS_FLAG);
        float fraction;
        Meter(Context context) { super(context); }
        @Override protected void onDraw(Canvas canvas) {
            float r = getHeight() / 2f;
            pen.setColor(isActivated() ? 0xffcfddf1 : 0xff465977);
            canvas.drawRoundRect(0, 0, getWidth(), getHeight(), r, r, pen);
            pen.setColor(isActivated() ? BLUE : CYAN);
            canvas.drawRoundRect(0, 0, getWidth() * fraction, getHeight(), r, r, pen);
        }
    }

    private static final class ToggleMark extends View {
        private final Paint pen = new Paint(Paint.ANTI_ALIAS_FLAG);
        boolean on;
        ToggleMark(Context context) { super(context); }
        @Override protected void onDraw(Canvas canvas) {
            float r = getHeight() / 2f;
            pen.setColor(on ? 0xff1682a9 : 0xff7787a1);
            canvas.drawRoundRect(0, 0, getWidth(), getHeight(), r, r, pen);
            pen.setColor(0xffffffff);
            canvas.drawCircle(on ? getWidth() - r : r, r, r * .72f, pen);
        }
    }

    // Keep modal controls in the same window. On several P TV images a second window
    // may look focused while ViewRootImpl drops its physical remote events.
    final class Modal {
        private final FrameLayout shade = new FrameLayout(host);
        private final Zone restoreZone = zone;
        private final int restoreIndex = index();
        private View.OnKeyListener keyListener;
        private View pressedAction;
        private int confirmKey = -1;
        private long confirmTime;
        private Runnable dismissed;
        Modal(LinearLayout panel) {
            shade.setBackgroundColor(0xad05050a);
            shade.setClickable(true);
            shade.addView(panel, new FrameLayout.LayoutParams(px(524), -2, Gravity.CENTER));
        }
        void setOnKeyListener(View.OnKeyListener listener) { keyListener = listener; }
        void setOnDismissListener(Runnable listener) { dismissed = listener; }
        boolean confirm(KeyEvent event, View action) {
            int key = event.getKeyCode();
            if (key != KeyEvent.KEYCODE_DPAD_CENTER && key != KeyEvent.KEYCODE_ENTER
                    && key != KeyEvent.KEYCODE_NUMPAD_ENTER) return false;
            if (event.getAction() == KeyEvent.ACTION_DOWN && event.getRepeatCount() == 0) {
                confirmKey = key;
                confirmTime = event.getDownTime();
                pressedAction = action;
            } else if (event.getAction() == KeyEvent.ACTION_UP) {
                boolean paired = confirmKey == key && confirmTime == event.getDownTime() && action == pressedAction;
                confirmKey = -1;
                pressedAction = null;
                if (paired && action != null && !event.isCanceled()) action.performClick();
            }
            return true;
        }
        boolean key(KeyEvent e) {
            int code = e.getKeyCode();
            if (keyListener != null && keyListener.onKey(shade, code, e)) return true;
            if (code == KeyEvent.KEYCODE_BACK || code == KeyEvent.KEYCODE_ESCAPE) {
                if (e.getAction() == KeyEvent.ACTION_UP && !e.isCanceled()) dismiss();
                return true;
            }
            return false;
        }
        void dismiss() {
            if (modal != this) return;
            modal = null;
            stage.removeView(shade);
            root.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_AUTO);
            root.setDescendantFocusability(ViewGroup.FOCUS_AFTER_DESCENDANTS);
            focus(restoreZone);
            if (restoreZone == Zone.LIST) moveTo(restoreIndex);
            if (dismissed != null) dismissed.run();
            host.applyDeferredRefresh();
        }
    }

    boolean hasModal() { return modal != null; }
    void closeModal() { if (modal != null) modal.dismiss(); }

    Modal dialog(String title, LinearLayout panel) {
        closeModal();
        panel.setPadding(px(24), px(21), px(24), px(21));
        panel.setBackground(color(0xff272932, LINE, 1, 19));
        panel.addView(text(title, 23, WHITE, true), -1, px(38));
        return new Modal(panel);
    }

    TextView description(String value) {
        TextView msg = text(value, 16, MIST, false);
        msg.setMaxLines(Integer.MAX_VALUE);
        msg.setEllipsize(null);
        msg.setLineSpacing(px(4), 1);
        msg.setPadding(0, px(10), 0, px(16));
        return msg;
    }

    TextView action(String value, Runnable action) {
        TextView view = text(value, 17, WHITE, true);
        view.setPadding(px(14), 0, px(14), 0);
        view.setGravity(Gravity.CENTER);
        view.setFocusable(true);
        view.setFocusableInTouchMode(false);
        view.setDefaultFocusHighlightEnabled(false);
        int[][] states = {{android.R.attr.state_pressed}, {android.R.attr.state_focused}, {}};
        StateListDrawable surface = new StateListDrawable();
        surface.addState(states[0], color(0xffc6e8fa, 0, 0, 11));
        surface.addState(states[1], color(FOCUS, 0, 0, 11));
        surface.addState(states[2], color(0xff4c505d, LINE, 1, 11));
        view.setTextColor(new ColorStateList(states, new int[]{INK, INK, WHITE}));
        view.setBackground(surface);
        view.setOnClickListener(v -> host.perform(action));
        return view;
    }

    void open(Modal d) {
        modal = d;
        root.setDescendantFocusability(ViewGroup.FOCUS_BLOCK_DESCENDANTS);
        root.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS);
        stage.addView(d.shade, -1, -1);
    }

    void choose(String title, String[] labels, int current, java.util.function.IntConsumer choose) {
        LinearLayout panel = box(true);
        Modal dialog = dialog(title, panel);
        TextView[] buttons = new TextView[labels.length];
        for (int i = 0; i < labels.length; i++) {
            int choice = i;
            buttons[i] = action((i == current ? "✓  " : "") + labels[i], () -> {
                dialog.dismiss();
                choose.accept(choice);
            });
            LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(-1, px(42));
            params.topMargin = px(5);
            panel.addView(buttons[i], params);
        }
        dialog.setOnKeyListener(new View.OnKeyListener() {
            int cursor = Math.max(0, current);

            @Override public boolean onKey(View view, int key, KeyEvent event) {
                if (key == KeyEvent.KEYCODE_DPAD_LEFT) {
                    if (event.getAction() == KeyEvent.ACTION_UP && !event.isCanceled()) dialog.dismiss();
                    return true;
                }
                if (key == KeyEvent.KEYCODE_DPAD_UP || key == KeyEvent.KEYCODE_DPAD_DOWN) {
                    if (event.getAction() == KeyEvent.ACTION_DOWN) {
                        int step = key == KeyEvent.KEYCODE_DPAD_UP ? -1 : 1;
                        cursor = Math.max(0, Math.min(buttons.length - 1, cursor + step));
                        buttons[cursor].requestFocus();
                    }
                    return true;
                }
                return dialog.confirm(event, buttons[cursor]);
            }
        });
        open(dialog);
        buttons[Math.max(0, current)].requestFocus();
    }

    void message(String title, String body, String accept, Runnable action) {
        LinearLayout panel = box(true);
        Modal d = dialog(title, panel);
        ScrollView scroll = new ScrollView(host);
        TextView message = description(body);
        message.setMaxHeight(Integer.MAX_VALUE);
        scroll.addView(message, -1, -2);
        panel.addView(scroll, new LinearLayout.LayoutParams(-1, -2));
        LinearLayout buttons = box(false);
        TextView cancel = action(action == null ? "知道了" : "取消", d::dismiss);
        buttons.addView(cancel, new LinearLayout.LayoutParams(0, px(45), 1));
        if (action != null) {
            buttons.addView(new View(host), px(12), 1);
            TextView confirm = action(accept, () -> { d.dismiss(); action.run(); });
            buttons.addView(confirm, new LinearLayout.LayoutParams(0, px(45), 1));
            d.setOnKeyListener((view, key, event) -> {
                if (key != KeyEvent.KEYCODE_DPAD_RIGHT && key != KeyEvent.KEYCODE_DPAD_LEFT)
                    return d.confirm(event, confirm.hasFocus() ? confirm : cancel.hasFocus() ? cancel : null);
                if (event.getAction() == KeyEvent.ACTION_DOWN)
                    (key == KeyEvent.KEYCODE_DPAD_RIGHT ? confirm : cancel).requestFocus();
                return true;
            });
        }
        panel.addView(buttons, -1, -2);
        open(d);
        message.measure(View.MeasureSpec.makeMeasureSpec(px(476), View.MeasureSpec.EXACTLY), View.MeasureSpec.UNSPECIFIED);
        if (message.getMeasuredHeight() > px(284)) {
            scroll.getLayoutParams().height = px(284);
            scroll.requestLayout();
            scroll.requestFocus();
        } else cancel.requestFocus();
    }

}
