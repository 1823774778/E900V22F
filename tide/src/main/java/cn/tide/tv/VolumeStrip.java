package cn.tide.tv;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PixelFormat;
import android.graphics.RectF;
import android.media.AudioManager;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.WindowManager;

/** Shared media-stream indicator for the focused row and the non-focusable TV overlay. */
final class VolumeStrip extends View {
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF innerWave = new RectF(34, 27, 64, 57);
    private final RectF outerWave = new RectF(24, 17, 74, 67);
    private final Path speaker = new Path();
    private final AudioManager audio;
    private final boolean floating;
    private final Runnable timeout = this::dismiss;

    VolumeStrip(Context context, boolean floating) {
        super(context);
        this.floating = floating;
        audio = context.getSystemService(AudioManager.class);
        speaker.moveTo(29, 35);
        speaker.lineTo(38, 35);
        speaker.lineTo(50, 24);
        speaker.lineTo(50, 60);
        speaker.lineTo(38, 49);
        speaker.lineTo(29, 49);
        speaker.close();
    }

    static boolean key(int code) {
        return code == KeyEvent.KEYCODE_VOLUME_UP || code == KeyEvent.KEYCODE_VOLUME_DOWN
                || code == KeyEvent.KEYCODE_VOLUME_MUTE;
    }

    static boolean adjust(Context context, int code) {
        AudioManager audio = context.getSystemService(AudioManager.class);
        if (audio == null || audio.isVolumeFixed()) return false;
        int direction = AudioManager.ADJUST_TOGGLE_MUTE;
        if (code == KeyEvent.KEYCODE_VOLUME_UP || code == KeyEvent.KEYCODE_DPAD_RIGHT)
            direction = AudioManager.ADJUST_RAISE;
        if (code == KeyEvent.KEYCODE_VOLUME_DOWN || code == KeyEvent.KEYCODE_DPAD_LEFT)
            direction = AudioManager.ADJUST_LOWER;
        try {
            audio.adjustStreamVolume(AudioManager.STREAM_MUSIC, direction, 0);
            return true;
        } catch (SecurityException unavailable) {
            return false;
        }
    }

    @Override protected void onDraw(Canvas canvas) {
        int percent = Device.percent(getContext());
        boolean mute = audio.isStreamMute(AudioManager.STREAM_MUSIC);
        canvas.scale(getWidth() / 660f, getHeight() / 84f);
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(floating ? 0xee242736 : 0xff414759);
        canvas.drawRoundRect(0, 0, 660, 84, 42, 42, paint);
        paint.setColor(Color.WHITE);
        canvas.drawPath(speaker, paint);
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(4);
        paint.setStrokeCap(Paint.Cap.ROUND);
        if (mute || percent == 0) {
            canvas.drawLine(58, 35, 72, 49, paint);
            canvas.drawLine(58, 49, 72, 35, paint);
        } else {
            canvas.drawArc(innerWave, -42, 84, false, paint);
            if (percent > 40) canvas.drawArc(outerWave, -42, 84, false, paint);
        }
        paint.setStrokeWidth(14);
        paint.setColor(0x50ffffff);
        canvas.drawLine(105, 42, 532, 42, paint);
        paint.setColor(Color.WHITE);
        if (!mute && percent > 0) canvas.drawLine(105, 42, 105 + 4.27f * percent, 42, paint);
        paint.setStyle(Paint.Style.FILL);
        paint.setTextAlign(Paint.Align.CENTER);
        paint.setTextSize(28);
        canvas.drawText(audio.isVolumeFixed() ? "外接" : mute ? "静音" : percent + "%", 596, 52, paint);
    }

    void present() {
        removeCallbacks(timeout);
        if (getParent() == null) {
            android.util.DisplayMetrics screen = getResources().getDisplayMetrics();
            float scale = Math.min(screen.widthPixels / 1600f, screen.heightPixels / 900f);
            WindowManager.LayoutParams params = new WindowManager.LayoutParams(
                    Math.round(660 * scale), Math.round(84 * scale),
                    WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                    WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE | WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
                    PixelFormat.TRANSLUCENT);
            params.gravity = Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL;
            params.y = Math.round(78 * scale);
            try {
                getContext().getSystemService(WindowManager.class).addView(this, params);
            } catch (RuntimeException unavailable) {
                SeaActivity.notice(getContext(), "音量 " + Device.percent(getContext()) + "%");
                return;
            }
            setAlpha(0);
            animate().alpha(1).setDuration(110).start();
        }
        invalidate();
        postInvalidateDelayed(90);
        postDelayed(timeout, 1700);
    }

    void dismiss() {
        removeCallbacks(timeout);
        if (getParent() != null) {
            try { getContext().getSystemService(WindowManager.class).removeViewImmediate(this); }
            catch (IllegalArgumentException detached) { /* service window already gone */ }
        }
    }
}
