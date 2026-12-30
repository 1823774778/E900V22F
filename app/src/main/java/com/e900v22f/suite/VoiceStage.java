package com.e900v22f.suite;

import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.StateListDrawable;
import android.text.TextUtils;
import android.util.DisplayMetrics;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.util.Arrays;
import java.util.ArrayList;
import java.util.List;

import static com.e900v22f.suite.VoiceText.Mode;

/** D-pad first. Dictation and command actions never share a button or a handler. */
final class VoiceStage extends VoiceSurface {
    static final int BG = 0xFF0B1929;
    private static final int RAIL = 0xFF122B42, WHITE = 0xFFF1F7FC, MUTED = 0xFFA7C1D6;
    private static final int ACCENT = 0xFFB3BCFF, AMBER = 0xFFFFD184;
    private final float scale;
    private final Button talk;
    private final TextView title, hint, status, heading, foot;
    private final Meter meter;
    private final LinearLayout rail, tabs;
    private final List<Button> choices = new ArrayList<>();
    private final VoiceAssistantActivity host;
    private Mode mode;
    private boolean recording;

    VoiceStage(VoiceAssistantActivity context) {
        super(context);
        host = context;
        DisplayMetrics display = getResources().getDisplayMetrics();
        scale = Math.min(display.widthPixels / 960f, display.heightPixels / 540f);
        setBackgroundColor(BG);
        setOrientation(HORIZONTAL);
        LinearLayout stage = column(BG, 31, 23);
        addView(stage, new LayoutParams(0, -1, 63));
        LinearLayout bar = new LinearLayout(context);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        heading = text("语音助手", 24, WHITE, true, Gravity.START);
        bar.addView(heading, new LayoutParams(0, -1, 1));
        status = text("离线识别", 16, ACCENT, false, Gravity.END);
        bar.addView(status, new LayoutParams(-2, -1));
        stage.addView(bar, row(45));
        tabs = new LinearLayout(context);
        stage.addView(tabs, row(47));
        meter = new Meter(context);
        stage.addView(meter, row(105));
        title = text("想做什么？", 34, WHITE, true, Gravity.CENTER);
        title.setMaxLines(4);
        title.setAutoSizeTextTypeUniformWithConfiguration(px(18), px(34), 1, TypedValue.COMPLEX_UNIT_PX);
        stage.addView(title, row(108));
        hint = text("", 17, MUTED, false, Gravity.CENTER);
        hint.setMaxLines(2);
        hint.setAccessibilityLiveRegion(ACCESSIBILITY_LIVE_REGION_POLITE);
        stage.addView(hint, row(64));
        stage.addView(new View(context), row(8));
        talk = button("按确定说话", true, host::toggle);
        LayoutParams primary = row(62);
        primary.width = px(255);
        primary.gravity = Gravity.CENTER_HORIZONTAL;
        stage.addView(talk, primary);
        foot = text("", 15, MUTED, false, Gravity.CENTER);
        foot.setMaxLines(2);
        stage.addView(foot, row(55));
        rail = column(RAIL, 24, 23);
        addView(rail, new LayoutParams(0, -1, 37));
        for (Mode item : Mode.values()) {
            if (host.dictationOnly() && item == Mode.CONTROL) continue;
            Button tab = button(item.label, false, () -> host.select(item));
            tab.setTag(item);
            tab.setTextSize(TypedValue.COMPLEX_UNIT_PX, px(16));
            tab.setGravity(Gravity.CENTER);
            tab.setPadding(0, 0, 0, 0);
            tab.setNextFocusDownId(talk.getId());
            LayoutParams slot = new LayoutParams(0, -1, item.label.length() > 2 ? 1.35f : 0.88f);
            if (tabs.getChildCount() > 0) slot.leftMargin = px(4);
            tabs.addView(tab, slot);
        }
    }

    void mode(Mode value, Dictation draft) {
        mode = value;
        boolean control = mode == Mode.CONTROL;
        heading.setText(control ? "语音助手" : "听写  /  " + mode.label + (draft.text().isEmpty() ? "" : "    ·    " + draft.text().length() + " 字"));
        foot.setText(control ? "上键切换听写模式     右键选择指令" : host.destination());
        for (int i = 0; i < tabs.getChildCount(); i++) {
            View tab = tabs.getChildAt(i);
            tab.setSelected(tab.getTag() == mode);
            if (tab.isSelected()) talk.setNextFocusUpId(tab.getId());
        }
        idle();
        if (control) {
            show("想做什么？", mode.guide, false);
            commands();
        } else {
            draft(draft, mode.guide, false);
        }
        focusTalk();
    }

    private void section(String label, String summary) {
        choices.clear();
        rail.removeAllViews();
        rail.addView(text(label, 23, WHITE, true, Gravity.START), row(49));
        rail.addView(text(summary, 16, MUTED, false, Gravity.START), row(37));
        rail.addView(new View(getContext()), row(7));
    }

    private void choice(String label, Runnable run) { choice(rail,label,run); }

    private void choice(LinearLayout container, String label, Runnable run) {
        Button b = button(label, false, run);
        LayoutParams slot = row(56);
        slot.topMargin = px(3);
        container.addView(b, slot);
        b.setNextFocusLeftId(talk.getId());
        if (choices.isEmpty()) talk.setNextFocusRightId(b.getId());
        else {
            Button previous = choices.get(choices.size() - 1);
            previous.setNextFocusDownId(b.getId());
            b.setNextFocusUpId(previous.getId());
        }
        choices.add(b);
    }

    void commands() {
        section("试试这些指令", "也可直接选择，按确定执行");
        ScrollView scroll = new ScrollView(host);
        scroll.setScrollbarFadingEnabled(false);
        LinearLayout list = column(RAIL,0,0);
        scroll.addView(list,-1,-2);
        rail.addView(scroll,row(410));
        sample(list,"开始听写");
        if (SystemRoutes.adjustableVolume(host)) sample(list,"音量调到百分之三十");
        sample(list,"打开网络设置");
        if (SystemRoutes.bluetooth(host) != null) sample(list,"打开蓝牙设置");
        sample(list,"今天天气怎么样");
        sample(list,"最近的新闻是什么");
        sample(list,"返回桌面");
        sample(list,"讲一个成语");
        sample(list,"为什么会有彩虹");
        sample(list,"十二乘以三等于多少");
    }

    private void sample(LinearLayout list, String phrase) { choice(list,phrase, () -> host.example(phrase)); }

    void suggestions(String label, List<String> names, java.util.function.IntConsumer select) {
        section(label, "按确定选择，返回取消");
        ScrollView scroll = new ScrollView(host);
        scroll.setScrollbarFadingEnabled(false);
        LinearLayout list = column(RAIL, 0, 0);
        scroll.addView(list, -1, -2);
        rail.addView(scroll, row(410));
        for (int i = 0; i < names.size(); i++) {
            final int index = i;
            Button b = button(names.get(i), false, () -> select.accept(index));
            b.setMaxLines(2);
            b.setTextSize(TypedValue.COMPLEX_UNIT_PX, px(17));
            b.setNextFocusLeftId(talk.getId());
            list.addView(b, -1, px(71));
            choices.add(b);
        }
        talk.setNextFocusRightId(choices.get(0).getId());
        choices.get(0).requestFocus();
    }

    void draft(Dictation draft, String message, boolean warning) {
        String value = draft.text();
        heading.setText("听写  /  " + mode.label + (value.isEmpty() ? "" : "    ·    " + value.length() + " 字"));
        show(value.isEmpty() ? "按确定开始听写" : value, message, warning);
        section("编辑听写", "分段追加，听写不会执行指令");
        if (!value.isEmpty()) {
            choice(host.hasCaller() ? "确认返回文字" : "复制到剪贴板", host::deliver);
            choice("查看完整文字", host::preview);
            if (!draft.alternative().isEmpty()) choice("换成  " + draft.alternative(), () -> host.edit(draft::swap));
            choice("删除末字", () -> host.edit(draft::delete));
        }
        if (draft.hasUndo()) choice("撤销上一步", () -> host.edit(draft::undo));
        choice(draft.lower() ? "下次输入大写字母" : "下次输入小写字母", () -> host.edit(draft::toggleCase));
        if (!value.isEmpty()) choice("清空文字", () -> host.edit(draft::clear));
        else {
            choice("输入中文", () -> host.select(Mode.CHINESE));
            choice("拼读字母和英文数字", () -> host.select(Mode.SPELL));
            choice("输入中文数字", () -> host.select(Mode.DIGITS));
        }
    }

    void preview(String draft) {
        section("完整文字", "上下滚动，返回继续编辑");
        ScrollView scroll = new ScrollView(host);
        scroll.setScrollbarFadingEnabled(false);
        TextView body = text(draft, 20, WHITE, false, Gravity.START);
        body.setMaxLines(Integer.MAX_VALUE);
        body.setEllipsize(null);
        body.setPadding(px(8), px(4), px(12), px(16));
        scroll.addView(body, -1, -2);
        scroll.setId(generateViewId());
        scroll.setFocusable(true);
        scroll.setFocusableInTouchMode(true);
        rail.addView(scroll, row(360));
        choice("继续编辑", host::closePanel);
        talk.setNextFocusRightId(scroll.getId());
        scroll.requestFocus();
    }

    void busy(boolean active) {
        tabs.setDescendantFocusability(active ? FOCUS_BLOCK_DESCENDANTS : FOCUS_AFTER_DESCENDANTS);
        rail.setDescendantFocusability(active ? FOCUS_BLOCK_DESCENDANTS : FOCUS_AFTER_DESCENDANTS);
        for (int i = 0; i < tabs.getChildCount(); i++) tabs.getChildAt(i).setEnabled(!active);
        for (Button b : choices) b.setEnabled(!active);
        rail.setAlpha(active ? .55f : 1f);
    }

    private int px(int designUnits) { return Math.max(1, Math.round(designUnits * scale)); }
    private LayoutParams row(int weight) { return new LayoutParams(-1, 0, weight); }

    private LinearLayout column(int color, int horizontal, int vertical) {
        LinearLayout column = new LinearLayout(getContext());
        column.setOrientation(VERTICAL);
        column.setBackgroundColor(color);
        column.setPadding(px(horizontal), px(vertical), px(horizontal), px(vertical));
        return column;
    }

    private TextView text(String s, int size, int color, boolean strong, int align) {
        TextView t = new TextView(getContext());
        t.setText(s);
        t.setGravity(align | Gravity.CENTER_VERTICAL);
        t.setTextColor(color);
        t.setTextSize(TypedValue.COMPLEX_UNIT_PX, px(size));
        t.setTypeface(Typeface.create("sans-serif", strong ? Typeface.BOLD : Typeface.NORMAL));
        t.setIncludeFontPadding(false);
        t.setMaxLines(1);
        t.setEllipsize(TextUtils.TruncateAt.END);
        return t;
    }

    private GradientDrawable surface(int fill, int stroke) {
        GradientDrawable d = new GradientDrawable();
        d.setColor(fill);
        d.setCornerRadius(px(10));
        if (stroke != 0) d.setStroke(px(2), stroke);
        return d;
    }

    private Button button(String label, boolean primary, Runnable action) {
        Button b = new Button(getContext());
        b.setId(generateViewId());
        b.setFocusable(true);
        b.setFocusableInTouchMode(true);
        b.setStateListAnimator(null);
        b.setBackgroundTintList(null);
        b.setAllCaps(false);
        b.setEllipsize(TextUtils.TruncateAt.END);
        b.setMinimumWidth(0);
        b.setMinWidth(0);
        b.setMaxLines(1);
        b.setText(label);
        b.setTextSize(TypedValue.COMPLEX_UNIT_PX, px(primary ? 21 : 18));
        b.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        b.setGravity(primary ? Gravity.CENTER : Gravity.START | Gravity.CENTER_VERTICAL);
        int[][] states = {{android.R.attr.state_pressed}, {android.R.attr.state_focused}, {android.R.attr.state_selected}, {}};
        StateListDrawable background = new StateListDrawable();
        background.addState(states[0], surface(WHITE, 0));
        background.addState(states[1], surface(ACCENT, 0));
        background.addState(states[2], surface(0xFF313366, ACCENT));
        background.addState(states[3], surface(primary ? RAIL : 0, primary ? ACCENT : 0));
        b.setBackground(background);
        b.setTextColor(new ColorStateList(states, new int[]{BG, BG, ACCENT, WHITE}));
        b.setPadding(px(16), 0, px(16), 0);
        b.setOnClickListener(v -> action.run());
        return b;
    }

    void focusTalk() { talk.requestFocus(); }
    void permissionButton() { talk.setText("打开应用权限"); }

    void prepare() {
        focusTalk();
        busy(true);
        if (mode == Mode.CONTROL) foot.setText("说完停顿即可     返回取消");
        show("正在连接麦克风", "看到“请说话”后直接说，无需按住语音键", false);
        talk.setText("取消");
    }

    void processing() {
        recording = false;
        meter.clear();
        status.setText("本机识别中");
        hint.setText("已停止收音，正在识别。首次加载模型需要一点时间");
        talk.setText("取消识别");
    }

    void idle() {
        busy(false);
        if (mode == Mode.CONTROL) foot.setText("上键切换听写模式     右键选择指令");
        recording = false;
        meter.clear();
        status.setText("离线识别");
        status.setTextColor(ACCENT);
        talk.setText("按确定说话");
    }

    void listening(String label) {
        status.setText(label + "  ·  收音中");
        status.setTextColor(AMBER);
        show("请说话", "无需按住语音键，说完停顿即可。按返回取消", false);
    }

    void level(float amplitude) {
        if (!recording) {
            recording = true;
            show("请说话", "说完停顿或按确定结束，最长 " + VoiceInput.duration(mode) + " 秒", false);
            talk.setText("说完了");
        }
        meter.push(amplitude);
    }

    @Override void answer(String text, String source, boolean hold) {
        show(text, source, false);
        status.setText("联网问答");
        foot.setText("左右切换内容     按确定重新说话     返回退出");
        focusTalk();
    }

    void show(String text, String description, boolean warning) {
        title.setText(text);
        hint.setText(description);
        hint.setTextColor(warning ? AMBER : MUTED);
    }

    void transcript(String partial) { title.setText(partial.replace(" ", "")); }

    /** Inactive: a stationary microphone. Active: actual PCM levels ordered oldest to newest. */
    private final class Meter extends View {
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final float[] history = new float[48];

        Meter(Context c) {
            super(c);
            paint.setStrokeCap(Paint.Cap.ROUND);
            paint.setStyle(Paint.Style.STROKE);
            setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
        }

        void push(float value) {
            System.arraycopy(history, 1, history, 0, history.length - 1);
            history[history.length - 1] = value;
            invalidate();
        }

        void clear() { Arrays.fill(history, 0); invalidate(); }

        @Override protected void onDraw(Canvas canvas) {
            float x = getWidth() / 2f, y = getHeight() / 2f;
            paint.setColor(ACCENT);
            if (!recording) {
                float u = Math.min(y / 66f, scale);
                paint.setStrokeWidth(4 * u);
                canvas.drawRoundRect(x - 15*u, y - 38*u, x + 15*u, y + 10*u, 15*u, 15*u, paint);
                canvas.drawArc(x - 27*u, y - 31*u, x + 27*u, y + 23*u, 0, 180, false, paint);
                canvas.drawLine(x, y + 23*u, x, y + 38*u, paint);
                canvas.drawLine(x - 13*u, y + 38*u, x + 13*u, y + 38*u, paint);
                return;
            }
            float step = getWidth() * .84f / history.length;
            paint.setStrokeWidth(step * .55f);
            for (int i = 0; i < history.length; i++) {
                float h = Math.max(1, history[i] * y * .8f);
                float cx = x + (i - (history.length - 1) / 2f) * step;
                paint.setAlpha(75 + i * 180 / (history.length - 1));
                canvas.drawLine(cx, y - h, cx, y + h, paint);
            }
        }
    }
}
