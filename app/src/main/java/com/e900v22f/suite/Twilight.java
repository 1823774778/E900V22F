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
        void paint() {
            brush.setShader(new LinearGradient(0, 0, 950, 540, 0xff18181e, 0xff101117, Shader.TileMode.CLAMP));
            c.drawRect(0, 0, 960, 540, brush);
            bloom(45, 210, 350, 0x60354155);
            bloom(810, -30, 405, 0x6b55424b);
            bloom(890, 582, 375, 0x905e353d);
            bloom(155, 560, 255, 0x62492938);
        }
    }
}
