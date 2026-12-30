package com.e900v22f.suite;

import android.animation.ValueAnimator;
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
import android.view.animation.DecelerateInterpolator;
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
        NETWORK("网络连接", "有线网络与 Wi-Fi", "连接 Wi-Fi 或有线网络，\n查看 IP 地址和联网状态。", R.drawable.symbol_network, 0xff73d7ff),
        MEDIA("显示与声音", "画面与音量", "调整音量和画面，\n查看当前音频输出。", R.drawable.symbol_media, 0xff90beff),
        REMOTE("遥控与蓝牙", "配件与按键", "配对蓝牙设备，\n绑定按键或测试遥控器。", R.drawable.symbol_remote, 0xffc0acff),
        APPS("应用管理", "应用与权限", "管理已安装的应用，\n查看权限和空间占用。", R.drawable.symbol_apps, 0xff77e2c2),
        HOME("桌面与屏保", "默认桌面与外观", "选择开机桌面，\n设置壁纸和屏幕保护。", R.drawable.symbol_home, 0xffffbe92),
        VOICE("语音助手", "天气、新闻和听写", "查询天气、收听新闻，\n也可离线控制和听写。", R.drawable.symbol_voice, 0xffffa8ce),
        SYSTEM("系统与权限", "存储、时间与位置", "查看存储与时间，\n管理位置和无障碍服务。", R.drawable.symbol_system, 0xff83e1ea),
        ABOUT("关于设备", "型号与版本", "查看设备型号、固件版本\n和本机运行记录。", R.drawable.symbol_about, 0xffa8b9ff);
        final String title, caption, description;
        final int symbol, accent;
        Page(String title, String caption, String description, int symbol, int accent) {
            this.title = title;
            this.caption = caption;
            this.description = description;
            this.symbol = symbol;
            this.accent = accent;
        }
    }

    static final class Row {
        final String title, detail;
        final Runnable action;
        final boolean warning;
        final String pkg;
        final float fraction;
        final Boolean checked;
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

    static final int INK = 0xff101632, SLATE = 0xff334562, BLUE = 0xff28429b;
    private static final int LINE = 0x26ffffff, FOCUS = 0xffd5efff;
    private static final int HEIGHT = 66, GAP = 8;
    private final SettingsActivity host;
    private final float scale;
    private final FrameLayout root, stage, details;
    private final SettingsOverview home;
    private final View scrim;
    private final Twilight sky;
    private Modal modal;
    private final ListView list;
    private final TextView header, crumb, subtitle, position;
    private final ImageView icon;
    private final List<Row> items = new ArrayList<>();
    private final Rows adapter = new Rows();
    private Page current;
    private int selected;
    private int pressedKey = -1;
    private long pressedTime;
    private Row pressedRow;
    private Page pressedTile;

    SettingsUi(SettingsActivity host) {
        this.host = host;
        DisplayMetrics dm = new DisplayMetrics();
        host.getWindowManager().getDefaultDisplay().getRealMetrics(dm);
        scale = Math.min(dm.widthPixels / 960f, dm.heightPixels / 540f);
        Window window = host.getWindow();
        window.setStatusBarColor(BG);
        window.setNavigationBarColor(BG);
        window.getDecorView().setSystemUiVisibility(View.SYSTEM_UI_FLAG_FULLSCREEN | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                | View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION);
        stage = new FrameLayout(host);
        sky = new Twilight(host);
        stage.addView(sky, -1, -1);
        scrim = new View(host);
        scrim.setBackground(new GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT,
                new int[]{0x18121931, 0x9610162c, 0xd0091021}));
        stage.addView(scrim, -1, -1);
        root = new FrameLayout(host);
        root.setLayoutDirection(View.LAYOUT_DIRECTION_LTR);
        stage.addView(root, new FrameLayout.LayoutParams(px(960), px(540), Gravity.CENTER));
        home = new SettingsOverview(host, this);
        root.addView(home, -1, -1);
        details = new FrameLayout(host);
        root.addView(details, -1, -1);
        details.setVisibility(View.GONE);
        LinearLayout path = box(false);
        path.setGravity(Gravity.CENTER_VERTICAL);
        path.addView(image(R.drawable.symbol_back, WHITE), px(19), px(19));
        crumb = text("", 16, WHITE, true);
        crumb.setPadding(px(11), 0, 0, 0);
        path.addView(crumb, new LinearLayout.LayoutParams(0, -1, 1));
        path.setOnClickListener(v -> host.backOneLevel());
        path.setFocusable(false);
        View spine = new View(host);
        spine.setBackground(color(0x68222b49,0x26ffffff,1,23));
        details.addView(spine,at(31,39,262,462));
        details.addView(path, at(51, 54, 227, 44));
        LinearLayout identity = box(true);
        icon = image(R.drawable.symbol_network, CYAN);
        identity.addView(icon, px(42), px(42));
        header = text("", 30, WHITE, true);
        header.setMaxLines(2);
        header.setTypeface(Typeface.DEFAULT_BOLD);
        header.setPadding(0, px(12), 0, px(11));
        identity.addView(header, -1, -2);
        subtitle = text("", 15, MIST, false);
        subtitle.setMaxLines(3);
        subtitle.setLineSpacing(px(5), 1f);
        identity.addView(subtitle, -1, -2);
        details.addView(identity, at(52, 143, 223, 260));
        position = text("", 14, MIST, false);
        details.addView(position, at(52, 414, 218, 28));
        details.addView(text("上下选择     确定打开     左键返回", 13, MIST, false), at(52, 451, 232, 27));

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
        list.setOnItemClickListener((parent, view, index, id) -> run(index));
        list.setOnFocusChangeListener((v, focused) -> highlight());
        list.setOnScrollListener(new AbsListView.OnScrollListener() {
            @Override public void onScrollStateChanged(AbsListView view, int state) { }
            @Override public void onScroll(AbsListView view, int first, int count, int total) { highlight(); }
        });
        FrameLayout.LayoutParams viewport = at(313, 52, 611, 436);
        viewport.height = 6 * px(HEIGHT) + 5 * px(GAP);
        details.addView(list, viewport);
        host.setContentView(stage);
        home.loadVersion();
    }

    void close() { home.close(); }
    long firmware() { return home.firmware(); }
    int px(int n) { return n == 0 ? 0 : Math.max(1, Math.round(n * scale)); }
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
        t.setTypeface(Typeface.create(medium ? "sans-serif-medium" : "sans-serif", Typeface.NORMAL));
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

    Page tile() { return current == null ? home.selected() : current; }
    int index() { return selected; }
    void refreshOverview() { home.refresh(); }

    void overview(Page tile) {
        boolean returning = current != null;
        current = null;
        pressedKey = -1;
        pressedRow = null;
        selected = 0;
        details.setVisibility(View.GONE);
        sky.setDetail(false);
        scrim.setVisibility(View.GONE);
        items.clear();
        adapter.notifyDataSetChanged();
        home.setVisibility(View.VISIBLE);
        home.select(tile);
        home.refresh();
        if (returning) reveal(home);
    }

    private void reveal(View view) {
        view.animate().cancel();
        view.setTranslationY(0);
        if (!view.isLaidOut() || !ValueAnimator.areAnimatorsEnabled()) return;
        view.setTranslationY(px(6));
        view.animate().translationY(0).setDuration(145).setInterpolator(new DecelerateInterpolator()).start();
    }

    void show(Page page, String title, List<Row> rows, int index) {
        boolean sameScreen = page == current && title.contentEquals(header.getText());
        View old = sameScreen ? list.getChildAt(index - list.getFirstVisiblePosition()) : null;
        int offset = old != null ? Math.max(0, old.getTop()) : Math.min(3, index) * (px(HEIGHT) + px(GAP));
        current = page;
        home.setVisibility(View.GONE);
        sky.setDetail(true);
        scrim.setVisibility(View.VISIBLE);
        details.setVisibility(View.VISIBLE);
        if (!sameScreen) {
            pressedKey = -1;
            pressedRow = null;
            header.setText(title);
            boolean nested = !page.title.equals(title);
            crumb.setText(nested ? "系统设置    /    " + page.title : "系统设置");
            subtitle.setText(page.description);
            icon.setImageResource(page.symbol);
            icon.setColorFilter(page.accent);
            reveal(details);
        }
        items.clear();
        items.addAll(rows);
        selected = Math.min(Math.max(0, index), Math.max(0, rows.size() - 1));
        adapter.notifyDataSetChanged();
        list.requestFocus();
        list.setSelectionFromTop(selected, offset);
        updatePosition();
    }

    // Keep selection synchronous. ListView's selection callbacks may arrive after a fast DOWN + OK.
    private void moveTo(int index) {
        if (items.isEmpty()) return;
        selected = Math.max(0, Math.min(items.size() - 1, index));
        int first = list.getFirstVisiblePosition();
        int height = px(HEIGHT), stride = height + px(GAP);
        int top = list.getChildCount() == 0 ? 0 : list.getChildAt(0).getTop();
        int desired = top + (selected - first) * stride;
        int limit = Math.max(0, list.getHeight() - height);
        list.setSelectionFromTop(selected, Math.max(0, Math.min(desired, limit)));
        updatePosition();
    }

    private void updatePosition() {
        position.setText((selected + 1) + "  /  " + items.size());
        highlight();
    }

    private void highlight() {
        for (int i = 0; i < list.getChildCount(); i++) {
            View row = list.getChildAt(i);
            row.setActivated(list.hasFocus() && list.getFirstVisiblePosition() + i == selected);
        }
    }

    private void run(int index) {
        if (index < 0 || index >= items.size()) return;
        Row row = items.get(index);
        selected = index;
        updatePosition();
        if (row.action == null) host.info(row.title, row.detail);
        else host.perform(row.action);
    }

    boolean dispatch(KeyEvent event) {
        if (modal != null) return modal.key(event);
        int k = event.getKeyCode();
        boolean ok = k == KeyEvent.KEYCODE_ENTER || k == KeyEvent.KEYCODE_DPAD_CENTER || k == KeyEvent.KEYCODE_NUMPAD_ENTER;
        boolean down = event.getAction() == KeyEvent.ACTION_DOWN;
        // Never carry a key-up into a newly opened slider or a destructive confirmation.
        if (ok) {
            if (down && event.getRepeatCount() == 0) {
                pressedKey = k;
                pressedTime = event.getDownTime();
                pressedTile = current == null ? home.selected() : null;
                pressedRow = current != null && selected < items.size() ? items.get(selected) : null;
            } else if (event.getAction() == KeyEvent.ACTION_UP) {
                boolean paired = pressedKey == k && pressedTime == event.getDownTime() && !event.isCanceled();
                pressedKey = -1;
                if (paired && current == null && pressedTile == home.selected()) host.select(pressedTile);
                else if (paired && current != null && selected < items.size() && items.get(selected) == pressedRow) run(selected);
                pressedRow = null;
                pressedTile = null;
            }
            return true;
        }
        if (k != KeyEvent.KEYCODE_DPAD_UP && k != KeyEvent.KEYCODE_DPAD_DOWN
                && k != KeyEvent.KEYCODE_DPAD_LEFT && k != KeyEvent.KEYCODE_DPAD_RIGHT) return false;
        if (down) {
            pressedKey = -1;
            if (current == null) home.move(k);
            else if (k == KeyEvent.KEYCODE_DPAD_LEFT && event.getRepeatCount() == 0) host.backOneLevel();
            else if (k == KeyEvent.KEYCODE_DPAD_UP || k == KeyEvent.KEYCODE_DPAD_DOWN)
                moveTo(selected + (k == KeyEvent.KEYCODE_DPAD_UP ? -1 : 1));
        }
        return true;
    }

    private final class Rows extends BaseAdapter {
        @Override public int getCount() { return items.size(); }
        @Override public Row getItem(int index) { return items.get(index); }
        @Override public long getItemId(int index) { return index; }
        @Override public View getView(int index, View recycled, ViewGroup parent) {
            Cell cell = recycled == null ? new Cell(host) : (Cell) recycled;
            Row row = getItem(index);
            cell.label.setText(row.title);
            cell.value.setText(row.detail);
            cell.warning = row.warning;
            host.bindIcon(cell.icon, row.pkg);
            cell.icon.setVisibility(row.pkg == null ? View.GONE : View.VISIBLE);
            cell.meter.setVisibility(row.fraction < 0 ? View.GONE : View.VISIBLE);
            cell.meter.fraction = row.fraction;
            cell.next.setVisibility(row.action == null || row.checked != null ? View.GONE : View.VISIBLE);
            cell.toggle.setVisibility(row.checked == null ? View.GONE : View.VISIBLE);
            cell.toggle.on = Boolean.TRUE.equals(row.checked);
            cell.setActivated(list.hasFocus() && selected == index);
            cell.paintState();
            return cell;
        }
    }

    private final class Cell extends LinearLayout {
        final TextView label, value;
        final ImageView icon, next;
        final ToggleMark toggle;
        final Meter meter;
        boolean warning;
        Cell(Context context) {
            super(context);
            setLayoutParams(new AbsListView.LayoutParams(-1, px(HEIGHT)));
            setGravity(Gravity.CENTER_VERTICAL);
            StateListDrawable surface = new StateListDrawable();
            surface.addState(new int[]{android.R.attr.state_activated}, color(FOCUS, 0, 0, 13));
            surface.addState(new int[]{}, color(0x9824304e, 0x27ffffff, 1, 13));
            setBackground(surface);
            setPadding(px(19), 0, px(18), 0);
            icon = new ImageView(context);
            LinearLayout.LayoutParams ip = new LinearLayout.LayoutParams(px(36), px(36));
            ip.rightMargin = px(15);
            addView(icon, ip);
            LinearLayout titles = box(true);
            label = text("", 18, WHITE, true);
            value = text("", 14, MIST, false);
            titles.addView(label, -1, px(26));
            titles.addView(value, -1, px(22));
            titles.setPadding(0, 0, px(10), 0);
            addView(titles, new LinearLayout.LayoutParams(0, -2, 1));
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
            pen.setColor(on ? 0xff3363c7 : 0xff7787a1);
            canvas.drawRoundRect(0, 0, getWidth(), getHeight(), r, r, pen);
            pen.setColor(0xffffffff);
            canvas.drawCircle(on ? getWidth() - r : r, r, r * .72f, pen);
        }
    }

    // Keep modal controls in the same window. On several P TV images a second window
    // may look focused while ViewRootImpl drops its physical remote events.
    final class Modal {
        private final FrameLayout shade = new FrameLayout(host);
        private final boolean restoreList = current != null;
        private final int restoreIndex = index();
        private View.OnKeyListener keyListener;
        private View pressedAction;
        private int confirmKey = -1;
        private long confirmTime;
        private Runnable dismissed;
        Modal(LinearLayout panel) {
            shade.setBackgroundColor(0xb3050b1a);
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
            if (restoreList) { list.requestFocus(); moveTo(restoreIndex); }
            else home.select(home.selected());
            if (dismissed != null) dismissed.run();
        }
    }

    boolean hasModal() { return modal != null; }
    void closeModal() { if (modal != null) modal.dismiss(); }

    Modal dialog(String title, LinearLayout panel) {
        closeModal();
        panel.setPadding(px(24), px(21), px(24), px(21));
        panel.setBackground(color(0xf2202b45, LINE, 1, 19));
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
        surface.addState(states[0], color(0xffcfdeff, 0, 0, 11));
        surface.addState(states[1], color(FOCUS, 0, 0, 11));
        surface.addState(states[2], color(0xff35436b, LINE, 1, 11));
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
