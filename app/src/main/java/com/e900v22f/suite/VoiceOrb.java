package com.e900v22f.suite;

import android.animation.ValueAnimator;
import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Shader;
import android.text.TextUtils;
import android.util.DisplayMetrics;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.Window;
import android.view.WindowManager;
import android.view.animation.DecelerateInterpolator;
import android.widget.TextView;
import java.util.List;
import java.util.function.IntConsumer;

/** One fixed-size translucent window. Expanding its painted bounds avoids relayout per frame. */
final class VoiceOrb extends VoiceSurface {
    private final VoiceAssistantActivity host;
    private final float unit;
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF rect = new RectF();
    private final Shader color;
    private final TextView title, detail;
    private final Runnable dismiss;
    private final ValueAnimator reveal = ValueAnimator.ofFloat(0f, 1f);
    private float fraction, level;
    private List<String> choices;
    private IntConsumer choose;
    private int index;
    private boolean recording;

    VoiceOrb(VoiceAssistantActivity host) {
        super(host);
        this.host = host;
        dismiss = host::finish;
        DisplayMetrics dm = getResources().getDisplayMetrics();
        unit = Math.min(dm.widthPixels / 960f, dm.heightPixels / 540f);
        setOrientation(VERTICAL);
        setGravity(Gravity.CENTER_VERTICAL);
        setPadding(px(81), 0, px(26), 0);
        setFocusableInTouchMode(true);
        setOnClickListener(v -> accept());
        setWillNotDraw(false);
        title = line(21, 0xfff8fcff);
        detail = line(14, 0xff9edeca);
        title.setAccessibilityLiveRegion(ACCESSIBILITY_LIVE_REGION_POLITE);
        color = new LinearGradient(px(15), px(12), px(60), px(65),
                new int[]{0xffa9ffe5, 0xff49ddd4, 0xff609aff}, null, Shader.TileMode.CLAMP);
        reveal.setDuration(245);
        reveal.setInterpolator(new DecelerateInterpolator(1.6f));
        reveal.addUpdateListener(a -> {
            fraction = (float) a.getAnimatedValue();
            invalidate();
        });
    }

    private int px(int n) { return Math.round(unit * n); }
    private TextView line(int size, int tint) {
        TextView v = new TextView(host);
        v.setTextSize(TypedValue.COMPLEX_UNIT_PX, px(size));
        v.setTextColor(tint);
        v.setSingleLine();
        v.setEllipsize(TextUtils.TruncateAt.END);
        v.setGravity(Gravity.CENTER_VERTICAL);
        addView(v, -1, px(size + 9));
        return v;
    }

    void attach() {
        Window window = host.getWindow();
        window.clearFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND);
        window.setGravity(Gravity.BOTTOM | Gravity.LEFT);
        WindowManager.LayoutParams p = window.getAttributes();
        p.x = px(30);
        p.y = px(27);
        p.width = px(452);
        p.height = px(80);
        window.setAttributes(p);
        host.setContentView(this);
        requestFocus();
        postOnAnimation(reveal::start);
    }

    @Override protected void dispatchDraw(Canvas canvas) {
        float r = getHeight() / 2f;
        float right = 2*r + fraction * (getWidth() - 2*r);
        rect.set(1, 1, right-1, getHeight()-1);
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(0xf510202e);
        canvas.drawRoundRect(rect, r, r, paint);
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(unit);
        paint.setColor(0x706acbc7);
        canvas.drawRoundRect(rect, r, r, paint);
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(0x4053e4cf);
        canvas.drawCircle(r, r, unit * (30 + 7 * level), paint);
        paint.setShader(color);
        canvas.drawCircle(r, r, 27 * unit, paint);
        paint.setShader(null);
        paint.setColor(0xff0c2635);
        paint.setStrokeWidth(3.3f * unit);
        paint.setStrokeCap(Paint.Cap.ROUND);
        for (int i = -2; i <= 2; i++) {
            float x = r + i * 6 * unit;
            float h = unit * (3 + (2-Math.abs(i)) * (3 + level * 3) + level * 2);
            canvas.drawLine(x, r-h, x, r+h, paint);
        }
        if (right > px(84)) {
            canvas.save();
            canvas.clipRect(0, 0, right - px(19), getHeight());
            super.dispatchDraw(canvas);
            canvas.restore();
        }
    }

    @Override protected void onDetachedFromWindow() {
        reveal.cancel();
        removeCallbacks(dismiss);
        super.onDetachedFromWindow();
    }

    private void accept() {
        if (choose != null) {
            IntConsumer action = choose;
            choose = null;
            action.accept(index);
        } else host.toggle();
    }
    @Override public boolean onKeyDown(int key, KeyEvent event) {
        if (key == KeyEvent.KEYCODE_DPAD_CENTER || key == KeyEvent.KEYCODE_ENTER) {
            if (event.getRepeatCount() == 0) accept();
            return true;
        }
        if (choose != null && (key == KeyEvent.KEYCODE_DPAD_LEFT || key == KeyEvent.KEYCODE_DPAD_RIGHT)) {
            index = Math.floorMod(index + (key == KeyEvent.KEYCODE_DPAD_RIGHT ? 1 : -1), choices.size());
            candidate();
            return true;
        }
        return super.onKeyDown(key, event);
    }
    @Override public boolean onKeyUp(int key, KeyEvent event) {
        return key == KeyEvent.KEYCODE_DPAD_CENTER || key == KeyEvent.KEYCODE_ENTER || super.onKeyUp(key, event);
    }
    private void candidate() {
        title.setText(choices.get(index).replace('\n', ' '));
        detail.setText(choices.size() == 1 ? "确定执行 · 返回取消" :
                "‹  " + (index+1) + " / " + choices.size() + "  ›    左右选择 · 确定打开");
    }
    void suggestions(String label, List<String> names, IntConsumer action) {
        removeCallbacks(dismiss);
        choices = names;
        choose = action;
        index = 0;
        candidate();
    }
    void idle() {
        recording = false;
        choose = null;
        level(0);
        removeCallbacks(dismiss);
    }
    void mode(VoiceText.Mode mode, Dictation draft) {
        idle();
        title.setText("语音助手");
        detail.setText("按确定说话");
    }
    void prepare() { idle(); recording = true; show("正在连接麦克风", "本机识别", false); }
    void listening(String source) { show("请说话", source + "  ·  正在收音", false); }
    void processing() { level(0); detail.setText("正在识别…"); }
    void level(float value) { level = value; invalidate(); }
    void transcript(String text) { title.setText(text); }
    void permissionButton() { detail.setText("按确定打开麦克风权限"); removeCallbacks(dismiss); }
    void hold() { removeCallbacks(dismiss); }
    void show(String text, String hint, boolean warning) {
        removeCallbacks(dismiss);
        title.setText(text);
        detail.setText(hint);
        detail.setTextColor(warning ? 0xffffce86 : 0xff9edeca);
        if (!recording) postDelayed(dismiss, warning ? 4800 : 2400);
    }
}
