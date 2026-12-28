package com.e900v22f.suite;

import android.app.Activity;
import android.graphics.Typeface;
import android.os.Bundle;
import android.util.DisplayMetrics;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import static com.e900v22f.suite.SettingsActivity.*;

/** Uses actual display pixels, including boxes with an incorrect density override. */
abstract class TvPage extends Activity {
    LinearLayout body;
    float unit;

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        DisplayMetrics m = getResources().getDisplayMetrics();
        unit = Math.min(m.widthPixels / 960f, m.heightPixels / 540f);
        getWindow().setStatusBarColor(BG);
        getWindow().setNavigationBarColor(BG);
        body = new LinearLayout(this);
        body.setGravity(Gravity.CENTER_VERTICAL);
        body.setOrientation(LinearLayout.VERTICAL);
        body.setPadding(px(66), px(26), px(66), px(26));
        body.setBackgroundColor(BG);
        // Leave enough room for multiline status messages even with navigation bars
        // or a different output aspect ratio. Keep HOME centred when it fits.
        ScrollView page = new ScrollView(this);
        page.setFillViewport(true);
        page.setBackgroundColor(BG);
        page.setDescendantFocusability(ViewGroup.FOCUS_AFTER_DESCENDANTS);
        page.addView(body, -1, -2);
        setContentView(page);
    }

    int px(int n) { return Math.round(n * unit); }

    TextView line(String caption, int size, int color) {
        TextView t = new TextView(this);
        t.setTextColor(color);
        t.setText(caption);
        t.setTextSize(TypedValue.COMPLEX_UNIT_PX, size * unit);
        if (size >= 26) t.setTypeface(Typeface.DEFAULT_BOLD);
        t.setPadding(0, px(5), 0, px(5));
        body.addView(t);
        return t;
    }

    TextView action(String caption, Runnable click) {
        TextView t = line(caption, 21, WHITE);
        t.setGravity(Gravity.CENTER_VERTICAL);
        t.setPadding(px(20), 0, px(20), 0);
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(-1, px(54));
        params.topMargin = px(6);
        t.setLayoutParams(params);
        t.setBackgroundColor(SIDE);
        t.setFocusable(true);
        t.setOnClickListener(v -> click.run());
        t.setOnFocusChangeListener((v, focused) -> {
            t.setBackgroundColor(focused ? AQUA : SIDE);
            t.setTextColor(focused ? BG : WHITE);
            t.setTypeface(focused ? Typeface.DEFAULT_BOLD : Typeface.DEFAULT);
        });
        return t;
    }
}
