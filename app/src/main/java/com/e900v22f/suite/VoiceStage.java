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
import android.widget.TextView;

import java.util.Arrays;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;

/** A single large type stage, with a separate remote-operated command rail. */
final class VoiceStage extends LinearLayout {
    static final int BG = 0xFF0B1929;
    private static final int RAIL = 0xFF122B42, WHITE = 0xFFF1F7FC, MUTED = 0xFFA7C1D6;
    private static final int TEAL = 0xFF66E1D0, AMBER = 0xFFFFD184;
    private final float scale;
    private final Button talk;
    private final TextView title, hint, status;
    private final Meter meter;
    private boolean recording;

    VoiceStage(Context context, Runnable onTalk, Consumer<String> execute) {
        super(context);
        DisplayMetrics display = getResources().getDisplayMetrics();
        scale = Math.min(display.widthPixels / 960f, display.heightPixels / 540f);
        setBackgroundColor(BG);
        setOrientation(HORIZONTAL);

        LinearLayout stage = column(BG, 42, 28);
        addView(stage, new LayoutParams(0, -1, 63));
        LinearLayout heading = new LinearLayout(context);
        heading.setGravity(Gravity.CENTER_VERTICAL);
        heading.addView(text("语音助手", 25, WHITE, true, Gravity.START), new LayoutParams(0, -1, 1));
        status = text("离线识别", 17, TEAL, false, Gravity.END);
        heading.addView(status, new LayoutParams(-2, -1));
        stage.addView(heading, row(48));

        meter = new Meter(context);
        stage.addView(meter, row(164));
        title = text("想做什么？", 38, WHITE, true, Gravity.CENTER);
        title.setMaxLines(2);
        title.setAutoSizeTextTypeUniformWithConfiguration(px(22), px(38), 1, TypedValue.COMPLEX_UNIT_PX);
        stage.addView(title, row(82));
        hint = text("说一句指令，停顿后自动识别", 20, MUTED, false, Gravity.CENTER);
        hint.setMaxLines(2);
        hint.setAccessibilityLiveRegion(ACCESSIBILITY_LIVE_REGION_POLITE);
        stage.addView(hint, row(62));
        stage.addView(new View(context), row(14));
        talk = button("按确定说话", true, onTalk);
        LayoutParams primary = row(62);
        primary.width = px(268);
        primary.gravity = Gravity.CENTER_HORIZONTAL;
        stage.addView(talk, primary);
        stage.addView(text("按返回键取消或退出", 16, MUTED, false, Gravity.CENTER), row(52));

        LinearLayout rail = column(RAIL, 27, 28);
        addView(rail, new LayoutParams(0, -1, 37));
        rail.addView(text("试试这些指令", 24, WHITE, true, Gravity.START), row(47));
        rail.addView(text("也可直接选择，按确定执行", 17, MUTED, false, Gravity.START), row(40));
        rail.addView(new View(context), row(10));
        Button previous = null;
        List<String> samples = new ArrayList<>();
        if (SystemRoutes.adjustableVolume(context)) samples.add("音量调到百分之三十");
        samples.add("打开网络设置");
        if (SystemRoutes.bluetooth(context) != null) samples.add("打开蓝牙设置");
        samples.add("打开应用管理");
        if (SystemRoutes.ota(context)) samples.add("打开系统更新");
        else samples.add("打开设备信息");
        if (samples.size() < 5) samples.add("打开显示设置");
        samples.add("返回桌面");
        for (String phrase : samples) {
            Button sample = button(phrase, false, () -> execute.accept(phrase));
            LayoutParams slot = row(64);
            slot.topMargin = px(5);
            rail.addView(sample, slot);
            sample.setNextFocusLeftId(talk.getId());
            if (previous == null) talk.setNextFocusRightId(sample.getId());
            else {
                previous.setNextFocusDownId(sample.getId());
                sample.setNextFocusUpId(previous.getId());
            }
            previous = sample;
        }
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
        b.setMaxLines(1);
        b.setText(label);
        b.setTextSize(TypedValue.COMPLEX_UNIT_PX, px(primary ? 23 : 20));
        b.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        b.setGravity(primary ? Gravity.CENTER : Gravity.START | Gravity.CENTER_VERTICAL);
        int[][] states = {{android.R.attr.state_pressed}, {android.R.attr.state_focused}, {}};
        StateListDrawable background = new StateListDrawable();
        background.addState(states[0], surface(WHITE, 0));
        background.addState(states[1], surface(TEAL, 0));
        background.addState(states[2], surface(primary ? RAIL : 0, primary ? TEAL : 0));
        b.setBackground(background);
        b.setTextColor(new ColorStateList(states, new int[]{BG, BG, WHITE}));
        b.setPadding(px(16), 0, px(16), 0);
        b.setOnClickListener(v -> action.run());
        return b;
    }

    void focusTalk() { talk.requestFocus(); }
    void permissionButton() { talk.setText("打开应用权限"); }

    void prepare() {
        show("正在准备麦克风", "首次加载离线中文模型需要一点时间", false);
        talk.setText("取消");
    }

    void idle() {
        recording = false;
        meter.clear();
        status.setText("离线识别");
        status.setTextColor(TEAL);
        talk.setText("按确定说话");
    }

    void level(float amplitude) {
        if (!recording) {
            recording = true;
            status.setText("离线收音中");
            status.setTextColor(AMBER);
            show("请说话", "说完停顿即可，最长收音 9 秒", false);
            talk.setText("取消收音");
        }
        meter.push(amplitude);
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
            paint.setColor(TEAL);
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
