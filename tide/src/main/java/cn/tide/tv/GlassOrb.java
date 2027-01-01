package cn.tide.tv;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.drawable.Drawable;
import android.os.SystemClock;
import android.text.Layout;
import android.text.StaticLayout;
import android.text.TextPaint;
import android.text.TextUtils;
import android.view.View;

/** Transparent pixels outside the ball and its unfolding glass panel reveal the current app. */
final class GlassOrb extends View {
    static final int WIDTH = 982, HEIGHT = 208;
    private static final float CENTER = HEIGHT / 2f;
    private static final int TEXT_WIDTH = 710;
    private static final int[] HEIGHTS = {10, 23, 34, 20, 12};
    private final Drawable ball;
    private final Paint surface = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint rim = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint wave = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final TextPaint heading = new TextPaint(Paint.ANTI_ALIAS_FLAG);
    private final TextPaint content = new TextPaint(Paint.ANTI_ALIAS_FLAG);
    private final TextPaint hint = new TextPaint(Paint.ANTI_ALIAS_FLAG);
    private final RectF panel = new RectF();
    private StaticLayout lines;
    private String title = "", body = "", footer = "";
    private float level, target;
    private long birth;
    private boolean recording;

    GlassOrb(Context context) {
        super(context);
        ball = context.getDrawable(R.drawable.tide_orb);
        ball.setBounds(0, 0, HEIGHT, HEIGHT);
        surface.setShader(new LinearGradient(0, 15, 0, 193, 0xe339435f, 0xe316192e, Shader.TileMode.CLAMP));
        rim.setStyle(Paint.Style.STROKE);
        rim.setStrokeWidth(2);
        rim.setShader(new LinearGradient(0, 14, 0, 194, 0x9ed6edff, 0x36b3c9ff, Shader.TileMode.CLAMP));
        wave.setColor(Color.WHITE);
        wave.setShadowLayer(5, 0, 1, 0xdd283578);
        heading.setTextSize(23);
        heading.setColor(0xffa2daff);
        heading.setFakeBoldText(true);
        content.setColor(Color.WHITE);
        hint.setColor(0xffced4e9);
        hint.setTextSize(20);
        setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
    }

    void present(String prompt, String text, String clue) {
        title = TextUtils.ellipsize(prompt, heading, TEXT_WIDTH, TextUtils.TruncateAt.END).toString();
        recording = false;
        target = 0;
        content(text);
        footer(clue);
    }

    void content(String text) {
        if (body.equals(text)) return;
        body = text;
        content.setTextSize(text.length() <= 21 ? 34 : text.length() <= 48 ? 28 : 23);
        lines = StaticLayout.Builder.obtain(text, 0, text.length(), content, TEXT_WIDTH)
                .setAlignment(Layout.Alignment.ALIGN_NORMAL).setIncludePad(false)
                .setMaxLines(3).setEllipsize(TextUtils.TruncateAt.END).build();
        invalidate();
    }

    void footer(String clue) {
        footer = TextUtils.ellipsize(clue, hint, TEXT_WIDTH, TextUtils.TruncateAt.END).toString();
        invalidate();
    }

    void sound(String text, float peak) {
        if (!text.isEmpty()) content(text);
        recording = true;
        target = peak;
        invalidate();
    }

    @Override protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        birth = SystemClock.uptimeMillis();
    }

    private static float ease(float t) {
        float x = 1 - Math.max(0, Math.min(t, 1));
        return 1 - x * x * x;
    }

    @Override protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        canvas.scale(getWidth() / (float) WIDTH, getHeight() / (float) HEIGHT);
        long elapsed = SystemClock.uptimeMillis() - birth;
        float phase = elapsed / 460f;
        float appear = ease(elapsed / 160f);
        float open = ease((elapsed - 70) / 240f);
        level += (target - level) * .21f;
        if (open > 0) {
            panel.set(19, 15, 197 + 766 * open, 193);
            canvas.drawRoundRect(panel, 89, 89, surface);
            canvas.drawRoundRect(panel, 89, 89, rim);
            canvas.save();
            canvas.clipRect(207, 25, Math.max(207, panel.right - 40), 184);
            canvas.translate(214 - 9 * (1 - open), 0);
            canvas.drawText(title, 0, 55, heading);
            if (lines != null) {
                canvas.save();
                canvas.translate(0, 102 - lines.getHeight() / 2f);
                lines.draw(canvas);
                canvas.restore();
            }
            canvas.drawText(footer, 0, 168, hint);
            canvas.restore();
        }
        float pulse = (float) Math.sin(phase * 2) * .018f;
        float scale = appear * (.982f + pulse + level * .085f);
        canvas.scale(scale, scale, CENTER, CENTER);
        canvas.save();
        canvas.rotate(12 * (float) Math.sin(phase) + (1 - appear) * -42, CENTER, CENTER);
        ball.draw(canvas);
        canvas.restore();
        for (int i = 0; i < HEIGHTS.length; i++) {
            float x = CENTER + (i - 2) * 13;
            float motion = (float) Math.sin(phase * (recording ? 7 : 3) + i * 1.4f);
            float h = HEIGHTS[i] * (.72f + level * .48f + motion * .17f);
            canvas.drawRoundRect(x - 3.8f, CENTER - h, x + 3.8f, CENTER + h, 4, 4, wave);
        }
        postInvalidateDelayed(33);
    }
}
