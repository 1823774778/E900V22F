package com.e900v22f.suite;

import android.widget.FrameLayout;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.Drawable;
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
import android.widget.AbsListView;
import android.widget.BaseAdapter;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.ScrollView;
import android.widget.TextClock;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.List;

import static com.e900v22f.suite.SettingsActivity.*;

/** Resolution-independent, two-pane TV layout. The detail pane recycles even long system app lists. */
final class SettingsUi {
    enum Page {
        HOME("桌面与主页"), NETWORK("网络连接"), REMOTE("遥控与语音"), MEDIA("显示与声音"),
        APPS("应用管理"), SYSTEM("系统与权限"), ABOUT("关于设备");
        final String title;
        Page(String title) { this.title = title; }
    }

    static final class Row {
        final String title, detail;
        final Runnable action;
        final boolean warning;
        final Drawable icon;
        Row(String title, String detail, boolean warning, Drawable icon, Runnable action) {
            this.title = title;
            this.detail = detail;
            this.warning = warning;
            this.icon = icon;
            this.action = action;
        }
    }

    private final SettingsActivity host;
    private final float scale;
    private final LinearLayout rail, root;
    private final FrameLayout stage;
    private Modal modal;
    private final ListView list;
    private final TextView header, hint;
    private final List<Row> items = new ArrayList<>();
    private final Rows adapter = new Rows();
    private Page current;
    private boolean building;
    private int selected;
    private int pressedKey = -1;
    private long pressedTime;
    private Row pressedRow;
    private static final int LINE = 0xFF304255, FOCUS = 0xFFE4F3FF;

    SettingsUi(SettingsActivity host) {
        this.host = host;
        DisplayMetrics dm = host.getResources().getDisplayMetrics();
        scale = Math.min(dm.widthPixels / 960f, dm.heightPixels / 540f);
        Window window = host.getWindow();
        window.setStatusBarColor(BG);
        window.setNavigationBarColor(BG);
        window.getDecorView().setSystemUiVisibility(View.SYSTEM_UI_FLAG_FULLSCREEN | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                | View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION);
        root = box(false);
        stage = new FrameLayout(host);
        root.setBackground(new GradientDrawable(GradientDrawable.Orientation.TL_BR,
                new int[]{0xFF192D43, 0xFF122131, 0xFF10161F}));
        root.setPadding(px(38), px(27), px(38), px(24));
        rail = box(true);
        root.addView(rail, px(240), -1);
        View divider = new View(host);
        divider.setBackgroundColor(0x463F5A76);
        LinearLayout.LayoutParams sep = new LinearLayout.LayoutParams(px(1), -1);
        sep.setMargins(px(25), px(6), px(32), px(6));
        root.addView(divider, sep);
        LinearLayout right = box(true);
        root.addView(right, new LinearLayout.LayoutParams(0, -1, 1));
        boolean gen = SystemRoutes.available(host, BootReceiver.GENTV);
        TextView brand = text(gen ? "GenTV" : "Android TV", 17, CYAN, true);
        brand.setPadding(px(6), 0, 0, 0);
        rail.addView(brand, -1, px(24));
        TextView title = text("系统设置", 31, WHITE, false);
        title.setTypeface(Typeface.create("sans-serif-light", Typeface.NORMAL));
        title.setPadding(px(4), 0, 0, 0);
        rail.addView(title, -1, px(57));
        rail.addView(new View(host), -1, px(12));
        LinearLayout top = box(false);
        top.setGravity(Gravity.CENTER_VERTICAL);
        header = text("", 25, WHITE, true);
        top.addView(header, new LinearLayout.LayoutParams(0, -1, 1));
        TextClock clock = new TextClock(host);
        clock.setFormat12Hour("h:mm a");
        clock.setFormat24Hour("HH:mm");
        clock.setTextSize(TypedValue.COMPLEX_UNIT_PX, px(17));
        clock.setTextColor(MIST);
        clock.setPadding(px(12), 0, px(4), 0);
        top.addView(clock);
        right.addView(top, -1, px(60));
        right.addView(new View(host), -1, px(12));
        hint = text("上下切换分类     右键进入     返回退出", 14, MIST, false);
        list = new ListView(host);
        list.setChoiceMode(ListView.CHOICE_MODE_NONE);
        list.setVerticalScrollBarEnabled(true);
        list.setScrollbarFadingEnabled(false);
        list.setScrollBarSize(px(3));
        list.setScrollBarStyle(View.SCROLLBARS_OUTSIDE_INSET);
        list.setPadding(0, 0, px(6), 0);
        list.setDivider(new ColorDrawable(0));
        list.setDividerHeight(px(8));
        list.setSelector(new ColorDrawable(0));
        list.setOverScrollMode(View.OVER_SCROLL_NEVER);
        list.setAdapter(adapter);
        list.setOnItemClickListener((parent, view, index, id) -> run(index));
        list.setOnFocusChangeListener((v, focused) -> {
            hint.setText(focused ? "上下选择     确定打开     左键返回分类" : "上下切换分类     右键进入     返回退出");
            highlight();
        });
        list.setOnScrollListener(new AbsListView.OnScrollListener() {
            @Override public void onScrollStateChanged(AbsListView view, int state) { }
            @Override public void onScroll(AbsListView view, int first, int count, int total) { highlight(); }
        });
        right.addView(list, new LinearLayout.LayoutParams(-1, 0, 1));
        hint.setGravity(Gravity.START | Gravity.BOTTOM);
        right.addView(hint, -1, px(36));
        for (Page page : Page.values()) addTab(page);
        stage.addView(root, -1, -1);
        host.setContentView(stage);
    }

    private void addTab(Page page) {
        LinearLayout tab = box(false);
        tab.setGravity(Gravity.CENTER_VERTICAL);
        tab.setFocusable(true);
        tab.setFocusableInTouchMode(true);
        tab.setBackground(button(true));
        tab.setPadding(px(16), 0, px(14), 0);
        tab.addView(new Glyph(host, page), px(22), px(22));
        TextView label = text(page.title, 18, WHITE, false);
        label.setPadding(px(16), 0, 0, 0);
        tab.addView(label, new LinearLayout.LayoutParams(0, -1, 1));
        tab.setOnFocusChangeListener((view, focused) -> {
            if (focused && current != null && !building && page != current) host.select(page);
        });
        tab.setOnClickListener(v -> {
            if (current != page) host.select(page);
            enter();
        });
        LinearLayout.LayoutParams slot = new LinearLayout.LayoutParams(-1, 0, 1);
        if (page.ordinal() != 0) slot.topMargin = px(5);
        rail.addView(tab, slot);
    }

    int px(int n) { return n == 0 ? 0 : Math.max(1, Math.round(n * scale)); }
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

    private GradientDrawable color(int fill, int outline, int width, int radius) {
        GradientDrawable shape = new GradientDrawable();
        shape.setColor(fill);
        shape.setCornerRadius(px(radius));
        if (width > 0) shape.setStroke(px(width), outline);
        return shape;
    }

    private StateListDrawable button(boolean tab) {
        StateListDrawable bg = new StateListDrawable();
        bg.addState(new int[]{android.R.attr.state_pressed}, color(0xFF416587, FOCUS, 2, 10));
        bg.addState(new int[]{android.R.attr.state_focused}, color(0xFF30475F, FOCUS, 2, 10));
        bg.addState(new int[]{android.R.attr.state_activated}, color(0xFF30475F, FOCUS, 2, 10));
        bg.addState(new int[]{android.R.attr.state_selected}, tab ? color(0xFF264762, CYAN, 1, 10) : color(0xFF202D3C, LINE, 1, 10));
        bg.addState(new int[]{}, tab ? color(0, 0, 0, 10) : color(0xFF202D3C, LINE, 1, 10));
        return bg;
    }

    private View tab(Page page) { return rail.getChildAt(3 + page.ordinal()); }
    boolean inList() { return list.hasFocus(); }
    int index() { return Math.max(0, selected); }
    void leave() { tab(current).requestFocus(); }
    void enter() {
        if (items.isEmpty()) return;
        list.requestFocus();
        moveTo(selected);
    }

    void show(Page page, String title, List<Row> rows, int index, boolean focus) {
        building = true;
        int first = list.getFirstVisiblePosition();
        View old = list.getChildAt(index - first);
        int offset = old == null ? 0 : old.getTop();
        boolean keepScroll = page == current && title.contentEquals(header.getText()) && index == selected;
        current = page;
        header.setText(title);
        for (Page p : Page.values()) tab(p).setSelected(p == page);
        items.clear();
        items.addAll(rows);
        selected = Math.min(Math.max(0, index), Math.max(0, rows.size() - 1));
        adapter.notifyDataSetChanged();
        if (focus && !items.isEmpty()) {
            if (keepScroll && old != null) {
                list.requestFocus();
                list.setSelectionFromTop(selected, offset);
            } else {
                list.requestFocus();
                list.setSelectionFromTop(selected, 0);
            }
        } else {
            leave();
            list.setSelection(0);
        }
        building = false;
        highlight();
    }

    // The framework posts onItemSelected asynchronously. Keep the index synchronous so a
    // fast DOWN + OK cannot activate the previous row, including immediately after refresh.
    private void moveTo(int index) {
        if (items.isEmpty()) return;
        selected = Math.max(0, Math.min(items.size() - 1, index));
        int first = list.getFirstVisiblePosition();
        int height = px(69), stride = height + px(8);
        int top = list.getChildCount() == 0 ? 0 : list.getChildAt(0).getTop();
        int desired = top + (selected - first) * stride;
        int limit = Math.max(0, list.getHeight() - height);
        list.setSelectionFromTop(selected, Math.max(0, Math.min(desired, limit)));
        highlight();
    }

    private void highlight() {
        for (int i = 0; i < list.getChildCount(); i++) {
            list.getChildAt(i).setActivated(list.hasFocus() && list.getFirstVisiblePosition() + i == selected);
        }
    }

    private void run(int index) {
        if (index < 0 || index >= items.size()) return;
        Row row = items.get(index);
        selected = index;
        if (row.action == null) host.info(row.title, row.detail);
        else host.perform(row.action);
    }

    boolean dispatch(KeyEvent event) {
        if (modal != null) return modal.key(event);
        if (current == null) return false;
        int k = event.getKeyCode();
        boolean ok = k == KeyEvent.KEYCODE_ENTER || k == KeyEvent.KEYCODE_DPAD_CENTER || k == KeyEvent.KEYCODE_NUMPAD_ENTER;
        boolean down = event.getAction() == KeyEvent.ACTION_DOWN;
        // Complete the press before attaching a dialog. Otherwise the same key-up
        // can save a newly focused slider or reach a confirmation button.
        if (ok) {
            if (down && event.getRepeatCount() == 0) {
                pressedKey = k;
                pressedTime = event.getDownTime();
                pressedRow = inList() && index() < items.size() ? items.get(index()) : null;
            } else if (event.getAction() == KeyEvent.ACTION_UP) {
                boolean paired = pressedKey == k && pressedTime == event.getDownTime() && !event.isCanceled();
                pressedKey = -1;
                if (paired && !inList() && pressedRow == null) enter();
                else if (paired && inList() && index() < items.size() && items.get(index()) == pressedRow) run(index());
                pressedRow = null;
            }
            return true;
        }
        if (k == KeyEvent.KEYCODE_DPAD_LEFT || k == KeyEvent.KEYCODE_DPAD_RIGHT) {
            if (down && event.getRepeatCount() == 0) {
                if (k == KeyEvent.KEYCODE_DPAD_LEFT) host.backToRail();
                else if (!inList()) enter();
            }
            return true;
        }
        if (k != KeyEvent.KEYCODE_DPAD_UP && k != KeyEvent.KEYCODE_DPAD_DOWN) return false;
        int delta = k == KeyEvent.KEYCODE_DPAD_DOWN ? 1 : -1;
        if (!inList()) {
            int n = current.ordinal() + delta;
            if (down && n >= 0 && n < Page.values().length) tab(Page.values()[n]).requestFocus();
            return true;
        }
        if (down) moveTo(index() + delta);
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
            cell.value.setTextColor(row.warning ? AMBER : MIST);
            cell.icon.setImageDrawable(row.icon);
            cell.icon.setVisibility(row.icon == null ? View.GONE : View.VISIBLE);
            cell.next.setVisibility(row.action == null ? View.INVISIBLE : View.VISIBLE);
            cell.setActivated(list.hasFocus() && selected == index);
            return cell;
        }
    }

    private final class Cell extends LinearLayout {
        final TextView label, value;
        final ImageView icon;
        final View next;
        Cell(Context context) {
            super(context);
            setLayoutParams(new AbsListView.LayoutParams(-1, px(69)));
            setGravity(Gravity.CENTER_VERTICAL);
            setBackground(button(false));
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
            addView(titles, new LinearLayout.LayoutParams(0, -2, 1));
            next = new Glyph(context, null);
            addView(next, px(18), px(18));
        }
    }

    // Keep modal controls in the same window. On several P TV images a second window
    // may look focused while ViewRootImpl drops its physical remote events.
    final class Modal {
        private final FrameLayout shade = new FrameLayout(host);
        private final boolean restoreList = inList();
        private final int restoreIndex = index();
        private View.OnKeyListener keyListener;
        private View pressedAction;
        private int confirmKey = -1;
        private long confirmTime;
        private Runnable dismissed;
        Modal(LinearLayout panel) {
            shade.setBackgroundColor(0x99040B13);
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
                if (e.getAction() == KeyEvent.ACTION_UP) dismiss();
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
            else leave();
            if (dismissed != null) dismissed.run();
        }
    }

    boolean hasModal() { return modal != null; }
    void closeModal() { if (modal != null) modal.dismiss(); }

    Modal dialog(String title, LinearLayout panel) {
        closeModal();
        panel.setPadding(px(24), px(21), px(24), px(21));
        panel.setBackground(color(0xFF1A2C40, LINE, 1, 16));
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
        view.setBackground(button(false));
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

    /** One 24-unit stroke grid for the navigation icons and row chevrons. */
    private static final class Glyph extends View {
        private final Page page;
        private final Paint pen = new Paint(Paint.ANTI_ALIAS_FLAG);
        Glyph(Context context, Page page) {
            super(context);
            this.page = page;
            pen.setColor(page == null ? 0xFF8FAAC4 : CYAN);
            pen.setStrokeWidth(1.8f);
            pen.setStrokeCap(Paint.Cap.ROUND);
            pen.setStrokeJoin(Paint.Join.ROUND);
            pen.setStyle(Paint.Style.STROKE);
            setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
        }
        private void line(Canvas c, float... p) {
            Path path = new Path();
            path.moveTo(p[0], p[1]);
            for (int i = 2; i < p.length; i += 2) path.lineTo(p[i], p[i+1]);
            c.drawPath(path, pen);
        }
        @Override protected void onDraw(Canvas c) {
            c.scale(getWidth() / 24f, getHeight() / 24f);
            if (page == null) { line(c, 9, 5, 16, 12, 9, 19); return; }
            switch (page) {
                case HOME:
                    line(c, 2, 11, 12, 2.5f, 22, 11, 20, 11, 20, 21, 14.5f, 21, 14.5f, 14, 9.5f, 14, 9.5f, 21, 4, 21, 4, 11, 2, 11); break;
                case NETWORK:
                    for (float n : new float[]{14, 9, 4}) c.drawArc(new RectF(12-n, 19-n, 12+n, 19+n), 225, 90, false, pen);
                    c.drawCircle(12, 19, .8f, pen); break;
                case REMOTE:
                    c.drawRoundRect(8, 2, 16, 14, 4, 4, pen);
                    c.drawArc(4, 2, 20, 18, 0, 180, false, pen);
                    line(c, 12, 18, 12, 22); line(c, 9, 22, 15, 22); break;
                case MEDIA:
                    c.drawRoundRect(2, 4, 22, 18, 2, 2, pen);
                    line(c, 8, 21, 16, 21); break;
                case APPS:
                    for (int x : new int[]{3, 14}) for (int y : new int[]{3, 14}) c.drawRoundRect(x, y, x+7, y+7, 1.5f, 1.5f, pen);
                    break;
                case SYSTEM:
                    for (int y = 5; y <= 19; y += 7) {
                        int x = y == 12 ? 16 : 8;
                        line(c, 3, y, x-2, y); line(c, x+2, y, 21, y); c.drawCircle(x, y, 2, pen);
                    }
                    break;
                case ABOUT:
                    c.drawCircle(12, 12, 9.5f, pen); line(c, 12, 11, 12, 17); c.drawCircle(12, 7, .4f, pen); break;
            }
        }
    }
}
