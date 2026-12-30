package com.e900v22f.suite;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Picture;
import android.graphics.RadialGradient;
import android.graphics.Shader;
import android.view.View;


/** Ambient color field, recorded once. No bitmap decoding, per-frame paths, blur or animation. */
final class Twilight extends View {
    private final Picture picture = new Picture();
    private boolean detail;

    void setDetail(boolean detail) {
        if (this.detail == detail) return;
        this.detail = detail;
        invalidate();
    }

    Twilight(Context context) {
        super(context);
        setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
        Canvas canvas = picture.beginRecording(960, 540);
        new Scene(canvas).paint();
        picture.endRecording();
    }

    @Override protected void onDraw(Canvas canvas) {
        canvas.save();
        canvas.scale(getWidth() / 960f, getHeight() / 540f);
        if (detail) {
            // Mirror the brighter area behind the navigation column.
            canvas.translate(960, 0);
            canvas.scale(-1.12f, 1.12f);
        }
        canvas.drawPicture(picture);
        canvas.restore();
    }

    private static final class Scene {
        final Canvas c;
        final Paint brush=new Paint(Paint.ANTI_ALIAS_FLAG|Paint.DITHER_FLAG);
        Scene(Canvas c){this.c=c;}
        void bloom(int x,int y,int r,int color){
            brush.setShader(new RadialGradient(x,y,r,color,color&0xffffff,Shader.TileMode.CLAMP));
            c.drawCircle(x,y,r,brush);
        }
        void paint(){
            brush.setShader(new LinearGradient(0,0,950,540,0xff0b1b2b,0xff17162e,Shader.TileMode.CLAMP));
            c.drawRect(0,0,960,540,brush);
            bloom(100,-90,490,0x996393ad);
            bloom(845,10,400,0xa46652ae);
            bloom(535,610,380,0x70357995);
            brush.setShader(null);
            brush.setStyle(Paint.Style.STROKE);
            brush.setStrokeWidth(1);
            brush.setColor(0x13d5eaff);
            for(int i=0;i<6;i++)c.drawCircle(840,-345,410+i*22,brush);
        }
    }
}
