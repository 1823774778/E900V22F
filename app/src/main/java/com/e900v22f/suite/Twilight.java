package com.e900v22f.suite;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.Picture;
import android.graphics.RadialGradient;
import android.graphics.Shader;
import android.view.View;

import java.util.Random;

/** Static landscape, recorded once. No bitmap decoding, per-frame paths, blur or animation. */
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
            // Reframe the sunset over the left column, clear of the list and the page heading.
            canvas.translate(960, 0);
            canvas.scale(-1.12f, 1.12f);
        }
        canvas.drawPicture(picture);
        canvas.restore();
    }

    private static final class Scene {
        final Canvas canvas;
        final Paint brush = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.DITHER_FLAG);
        final Random random = new Random(8188);
        Scene(Canvas canvas) { this.canvas = canvas; }

        void fill(Shader shader, float top, float bottom) {
            brush.setColor(0xffffffff);
            brush.setShader(shader);
            canvas.drawRect(0, top, 960, bottom, brush);
            brush.setShader(null);
        }

        void glow(float x, float y, float radius, int color) {
            fill(new RadialGradient(x, y, radius, color, color & 0xffffff, Shader.TileMode.CLAMP), y - radius, y + radius);
        }

        void shape(int color, float... points) {
            Path path = new Path();
            path.moveTo(points[0], points[1]);
            for (int i = 2; i < points.length; i += 2) path.lineTo(points[i], points[i + 1]);
            path.close();
            brush.setColor(color);
            canvas.drawPath(path, brush);
        }

        void pine(float x, float y, float height) {
            canvas.save();
            canvas.translate(x, y);
            canvas.scale(height / 100f, height / 100f);
            shape(0xff172441, -2,1, -2,-12, -19,-11, -8,-25, -16,-24, -6,-40, -13,-39, -5,-53,
                    -10,-52, -4,-68, -7,-66, 0,-100, 7,-67, 4,-68, 10,-51, 5,-53, 13,-38, 6,-39,
                    16,-23, 9,-24, 19,-11, 2,-12, 2,1);
            canvas.restore();
        }

        void paint() {
            fill(new LinearGradient(0, 0, 0, 165, new int[]{0xff24386d, 0xff6566ae, 0xffcd8ca9, 0xfffac293},
                    new float[]{0, .38f, .76f, 1}, Shader.TileMode.CLAMP), 0, 540);
            glow(635, 138, 254, 0xaffe9e7a);
            for (int i = 0; i < 76; i++) {
                brush.setColor(i % 5 == 0 ? 0xbafff8e7 : 0x70efeaff);
                canvas.drawCircle(random.nextFloat() * 960, random.nextFloat() * 79, random.nextFloat() * .6f + .22f, brush);
            }
            glow(644, 86, 78, 0x88ffcd8a);
            brush.setColor(0xffffecc0);
            canvas.drawCircle(644, 86, 24, brush);
            // Thin ribbons catch the evening light in front of the sun.
            shape(0x60ffe3c8, 335,84, 393,79, 428,80, 447,78, 506,83, 474,85);
            shape(0x59fce3cc, 569,102, 616,98, 637,99, 647,98, 695,102);
            shape(0x4fffc3b6, 682,65, 745,60, 777,61, 801,58, 907,66, 759,64);
            shape(0x49ffdece, 487,95, 555,90, 596,94);
            // Three receding ridgelines. The lake and far bank sit just above the tile grid.
            shape(0xffa37da1, 0,96, 144,71, 220,110, 271,91, 333,123, 411,99, 454,115, 504,105,
                    541,121, 558,116, 603,137, 636,119, 648,122, 688,101, 713,108, 761,77, 831,112, 899,93, 960,115, 960,174, 0,174);
            shape(0xffdc9f9f, 706,112, 762,77, 791,92, 773,88, 761,84, 752,97, 749,92, 738,101, 735,99);
            shape(0xff73709e, 0,149, 160,124, 302,81, 331,98, 379,72, 434,104, 445,102, 470,115, 488,111,
                    507,121, 534,130, 551,129, 594,147, 658,138, 688,131, 721,108, 740,112, 776,102, 844,134,
                    864,119, 960,96, 960,175, 0,175);
            shape(0xffb489a5, 379,72, 434,104, 410,98, 404,89, 395,94, 383,84, 376,92, 365,94);
            shape(0xff494f81, 0,119, 112,80, 151,96, 176,93, 264,136, 330,114, 357,122, 388,115, 414,127,
                    451,130, 476,139, 516,144, 551,156, 652,154, 701,142, 741,120, 774,119, 813,92, 858,108,
                    925,81, 960,74, 960,176, 0,176);
            fill(new LinearGradient(0, 156, 0, 249, 0xffb084a9, 0xff303c6b, Shader.TileMode.CLAMP), 156, 262);
            glow(628, 156, 104, 0x88ffbe8e);
            brush.setColor(0x70ffdeb8);
            for (int i = 0; i < 21; i++) {
                float x = 592 + random.nextFloat() * 70, y = 157 + random.nextFloat() * 36;
                canvas.drawRect(x, y, x + random.nextFloat() * 19 + 2, y + .8f, brush);
            }
            shape(0xff303e6b, 0,117, 108,87, 223,117, 278,128, 308,126, 348,146, 407,147, 445,155, 501,159,
                    539,173, 0,196);
            shape(0xff172441, 0,133, 70,90, 130,118, 198,129, 261,117, 342,157, 379,160, 466,187, 579,211,
                    678,194, 732,170, 785,149, 822,142, 864,120, 920,116, 960,86, 960,540, 0,540);
            for (int i = 0; i < 40; i++) {
                float x = 792 + random.nextFloat() * 170;
                pine(x, 158 - (x - 792) * .28f, 8 + random.nextFloat() * 31);
            }
            pine(898, 127, 66); pine(944, 116, 84); pine(292, 151, 54); pine(270, 141, 67);
            pine(322, 165, 46); pine(349, 169, 31); pine(821, 153, 47); pine(830, 151, 35);
            // Cabin and soft window light on the headland.
            shape(0xff16213e, 740,169, 740,150, 755,134, 785,134, 800,149, 800,164);
            shape(0xff343151, 742,166, 742,150, 755,137, 769,150, 769,164);
            shape(0xff152140, 736,152, 755,131, 785,131, 803,150, 770,150, 755,136, 740,152);
            shape(0xff19223c, 778,134, 778,125, 782,125, 782,134);
            glow(755, 152, 22, 0x66ff8c42);
            brush.setColor(0xffffcf86);
            canvas.drawRect(750, 149, 754, 156, brush); canvas.drawRect(755, 149, 759, 156, brush);
            canvas.drawRect(776, 151, 780, 155, brush);
            pine(731, 174, 36); pine(807, 153, 53);
            for (int i = 0; i < 3; i++) {
                float x = 520 + i * 16, y = i == 1 ? 62 : 71 + i * 2;
                shape(0xff3e3c68, x-6,y-2, x-2,y-1.6f, x,y, x+2,y-1.6f, x+6,y-2, x+2,y, x,y+2, x-2,y);
            }
            fill(new LinearGradient(0, 0, 960, 0, new int[]{0xe4101c36, 0xa51b2847, 0x001a2341, 0x001a2341, 0x70101c36},
                    new float[]{0, .22f, .54f, .76f, 1}, Shader.TileMode.CLAMP), 0, 540);
            fill(new LinearGradient(0, 0, 0, 540, new int[]{0x640b152b, 0x000b152b, 0x00101a34, 0xf0142140, 0xff0b1428},
                    new float[]{0, .14f, .265f, .45f, 1}, Shader.TileMode.CLAMP), 0, 540);
        }
    }
}
