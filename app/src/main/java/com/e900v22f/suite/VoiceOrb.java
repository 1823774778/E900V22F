package com.e900v22f.suite;

import android.animation.ValueAnimator;
import android.graphics.Canvas;
import android.graphics.RadialGradient;
import android.graphics.Path;
import android.graphics.drawable.GradientDrawable;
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
    private final Shader color, frost, rim, glow;
    private final android.graphics.Bitmap haze;
    private final Path mask = new Path();
    private boolean expanded;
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
        setPadding(px(82), 0, px(24), 0);
        setFocusableInTouchMode(true);
        setOnClickListener(v -> accept());
        setWillNotDraw(false);
        title = line(21, 0xfff8fcff);
        detail = line(14, 0xffdae7ff);
        title.setShadowLayer(px(3),0,unit,0x99050a22);
        detail.setShadowLayer(px(3),0,unit,0xcc03081c);
        title.setAccessibilityLiveRegion(ACCESSIBILITY_LIVE_REGION_POLITE);
        color = new LinearGradient(px(17), px(16), px(61), px(65),
                new int[]{0xffa9ecff, 0xff88adff, 0xffad8dff, 0xffffadd9}, null, Shader.TileMode.CLAMP);
        frost = new LinearGradient(0, 0, px(452), px(110),
                new int[]{0xd82c416b, 0xcb151d3b, 0xc52d284e, 0xbf493958}, null, Shader.TileMode.CLAMP);
        rim = new LinearGradient(px(15),0,px(320),px(96),
                new int[]{0xbde0f6ff, 0x6692b5ff, 0x33eee5ff, 0x90e4cbff}, null, Shader.TileMode.CLAMP);
        glow = new RadialGradient(px(40),px(42),px(90),
                new int[]{0x995994ff,0x48597aff,0x006d77ff},null,Shader.TileMode.CLAMP);
        // Preblur the reflected highlights once on a small software canvas.
        haze = android.graphics.Bitmap.createBitmap(296, 63, android.graphics.Bitmap.Config.ARGB_8888);
        Canvas layer = new Canvas(haze);
        Paint soft = new Paint(Paint.ANTI_ALIAS_FLAG);
        soft.setMaskFilter(new android.graphics.BlurMaskFilter(14, android.graphics.BlurMaskFilter.Blur.NORMAL));
        soft.setColor(0x514193ff);
        layer.drawOval(-13,-8,92,38,soft);
        soft.setColor(0x40917dff);
        layer.drawOval(126,34,235,73,soft);
        soft.setColor(0x41ff9fcf);
        layer.drawOval(244,-9,302,22,soft);
        soft.setColor(0x3aeef9ff);
        layer.drawOval(41,-5,202,5,soft);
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
        if (android.os.Build.VERSION.SDK_INT >= 31) {
            GradientDrawable shape = new GradientDrawable();
            shape.setCornerRadius(px(40));
            shape.setColor(0x01000000);
            window.setBackgroundDrawable(shape);
            window.setBackgroundBlurRadius(px(32));
        }
        host.setContentView(this);
        requestFocus();
        postOnAnimation(reveal::start);
    }

    @Override protected void dispatchDraw(Canvas canvas) {
        float r = Math.min(px(40), getHeight()/2f);
        float y = getHeight()/2f;
        float right = 2*r + fraction * (getWidth() - 2*r);
        rect.set(unit,unit,right-unit,getHeight()-unit);
        mask.reset();
        mask.addRoundRect(rect,r,r,Path.Direction.CW);
        canvas.save();
        canvas.clipPath(mask);
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(0xffffffff);
        paint.setShader(frost);
        canvas.drawRect(rect,paint);
        paint.setShader(glow);
        canvas.drawRect(rect,paint);
        paint.setShader(null);
        // Android 9 has no compositor background blur. Soften a translucent
        // highlight locally without sampling protected windows or the screen.
        paint.setColor(0xffffffff);
        paint.setFilterBitmap(true);
        canvas.drawBitmap(haze, null, rect, paint);
        paint.setColor(0x0dffffff);
        canvas.drawOval(-px(30),-px(40),right+px(15),px(24),paint);
        canvas.restore();
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(1.3f*unit);
        paint.setColor(0xffffffff);
        paint.setShader(rim);
        canvas.drawRoundRect(rect,r,r,paint);
        paint.setShader(null);
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(0x377baaff);
        canvas.drawCircle(r, y, unit * (31 + 7 * level), paint);
        paint.setColor(0xffffffff);
        paint.setShader(color);
        canvas.drawCircle(r, y, 27 * unit, paint);
        paint.setShader(null);
        paint.setColor(0xff202044);
        paint.setStrokeWidth(3.3f * unit);
        paint.setStrokeCap(Paint.Cap.ROUND);
        for (int i = -2; i <= 2; i++) {
            float x = r + i * 6 * unit;
            float h = unit * (3 + (2-Math.abs(i)) * (3 + level * 3) + level * 2);
            canvas.drawLine(x, y-h, x, y+h, paint);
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
        resize(false);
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
    private void resize(boolean large) {
        if (expanded == large) return;
        expanded = large;
        Window window = host.getWindow();
        window.setLayout(px(large ? 592 : 452), px(large ? 126 : 80));
        title.setSingleLine(!large);
        title.setMaxLines(large ? 3 : 1);
        title.setTextSize(TypedValue.COMPLEX_UNIT_PX, px(large ? 18 : 21));
        title.setLayoutParams(new LayoutParams(-1,px(large ? 77 : 30)));
    }

    @Override void answer(String text, String source, boolean keep) {
        removeCallbacks(dismiss);
        resize(true);
        title.setText(text);
        detail.setTextColor(0xffe1e6ff);
        detail.setText(source + "  ·  返回关闭");
        if (!keep) postDelayed(dismiss, 9500);
    }

    void show(String text, String hint, boolean warning) {
        resize(false);
        removeCallbacks(dismiss);
        title.setText(text);
        detail.setText(hint);
        detail.setTextColor(warning ? 0xffffce86 : 0xffdae7ff);
        if (!recording) postDelayed(dismiss, warning ? 4800 : 2400);
    }
}
