package cn.tide.tv;

import android.app.Activity;
import android.app.Dialog;
import android.view.Window;
import android.graphics.drawable.ColorDrawable;
import android.widget.ScrollView;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.text.InputFilter;
import android.text.InputType;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.WindowManager;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.TextClock;
import android.widget.TextView;
import android.widget.Toast;

import java.util.function.Consumer;

/** A 16:9 canvas, fitted inside the display with an overscan-safe content area. */
abstract class SeaActivity extends Activity {
    static final int PAPER = 0xfffdfdff;
    static final int ACCENT = 0xff91cbff;
    static final int WHITE = 0xfff8f6ff;
    static final int MUTED = 0xffc6c4d7;
    static final int INK = 0xff101322;
    static final int SUB_INK = 0xff51576a;
    static final int GLASS = 0x8c545670;
    static final int HAIRLINE = 0x35ffffff;
    static final int LEFT = Gravity.LEFT | Gravity.CENTER_VERTICAL;
    static final int RIGHT = Gravity.RIGHT | Gravity.CENTER_VERTICAL;
    static final int CENTER = Gravity.CENTER;
    FrameLayout page;
    private View shade;
    private Dialog popup;
    private Runnable afterGrant;
    private static Toast lastToast;

    @Override protected void onCreate(Bundle saved) {
        super.onCreate(saved);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_FULLSCREEN);
        FrameLayout host = new FrameLayout(this);
        host.setBackgroundColor(0xff17192f);
        host.setClipChildren(false);
        FrameLayout stage = new FrameLayout(this);
        host.addView(stage, new FrameLayout.LayoutParams(1600, 900, CENTER));
        stage.setBackgroundResource(R.drawable.dusk);
        shade = put(stage, new View(this), 0, 0, 1600, 900);
        page = put(stage, new FrameLayout(this), 0, 0, 1600, 900);
        page.setClipChildren(false);
        host.addOnLayoutChangeListener((v, x, y, r, b, ox, oy, or, ob) -> {
            float scale = Math.min((r - x) / 1600f, (b - y) / 900f);
            stage.setScaleX(scale);
            stage.setScaleY(scale);
        });
        setContentView(host);
    }

    @Override public void onWindowFocusChanged(boolean focused) {
        super.onWindowFocusChanged(focused);
        if (focused) {
            getWindow().getDecorView().setSystemUiVisibility(View.SYSTEM_UI_FLAG_FULLSCREEN
                    | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION | View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY);
        }
    }

    void fresh(int overlay) {
        page.removeAllViews();
        shade.setBackgroundColor(overlay);
    }

    static <T extends View> T put(FrameLayout parent, T view, int x, int y, int width, int height) {
        FrameLayout.LayoutParams p = new FrameLayout.LayoutParams(width, height, Gravity.TOP | Gravity.LEFT);
        p.leftMargin = x;
        p.topMargin = y;
        parent.addView(view, p);
        return view;
    }

    static GradientDrawable shape(int fill, int edge, int radius) {
        GradientDrawable d = new GradientDrawable();
        d.setCornerRadius(radius);
        d.setColor(fill);
        if (edge != 0) d.setStroke(2, edge);
        return d;
    }

    TextView label(FrameLayout parent, String content, int size, int color, int x, int y,
                   int width, int height, int gravity, boolean bold) {
        TextView v = new TextView(this);
        v.setTextSize(TypedValue.COMPLEX_UNIT_PX, size);
        v.setTextColor(color);
        v.setGravity(gravity);
        v.setIncludeFontPadding(false);
        v.setMaxLines(1);
        v.setEllipsize(TextUtils.TruncateAt.END);
        v.setTypeface(Typeface.create("sans-serif", bold ? Typeface.BOLD : Typeface.NORMAL));
        v.setText(content);
        v.setFocusable(false);
        return put(parent, v, x, y, width, height);
    }

    TextView centered(String text, int size, int y, int height, int color, boolean bold) {
        return label(page, text, size, color, 125, y, 1350, height, CENTER, bold);
    }

    ImageView icon(FrameLayout parent, int symbol, int color, int x, int y, int size) {
        ImageView view = new ImageView(this);
        view.setImageResource(symbol);
        view.setColorFilter(color);
        view.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        return put(parent, view, x, y, size, size);
    }

    void badge(FrameLayout parent, int symbol, int x, int y, int size) {
        int base = 0xff0a84ff;
        if (symbol == R.drawable.ic_voice || symbol == R.drawable.ic_mic) base = 0xfffa325f;
        else if (symbol == R.drawable.ic_media || symbol == R.drawable.ic_audio) base = 0xffff7429;
        else if (symbol == R.drawable.ic_pad || symbol == R.drawable.ic_signal) base = 0xff6253e9;
        else if (symbol == R.drawable.ic_apps || symbol == R.drawable.ic_globe) base = 0xff18ae60;
        else if (symbol == R.drawable.ic_system || symbol == R.drawable.ic_tune) base = 0xff737889;
        else if (symbol == R.drawable.ic_edit || symbol == R.drawable.ic_time) base = 0xffa547df;
        int top = android.graphics.Color.rgb(
                Math.min(255, android.graphics.Color.red(base) + 32),
                Math.min(255, android.graphics.Color.green(base) + 27),
                Math.min(255, android.graphics.Color.blue(base) + 28));
        GradientDrawable square = new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
                new int[]{top, base});
        square.setCornerRadius(size * .265f);
        put(parent, new View(this), x, y, size, size).setBackground(square);
        int inset = size / 6;
        icon(parent, symbol, 0xffffffff, x + inset, y + inset, size - 2 * inset);
    }

    void indicator(FrameLayout line, boolean checked) {
        put(line, new View(this), 1314, 21, 64, 38).setBackground(
                shape(checked ? 0xff34c759 : 0xff9294a1, 0, 19));
        put(line, new View(this), checked ? 1343 : 1317, 24, 32, 32)
                .setBackground(shape(0xffffffff, 0, 16));
    }

    void masthead(String title, int symbol) {
        if (symbol == R.drawable.ic_back) icon(page, symbol, ACCENT, 88, 47, 49);
        else badge(page, symbol, 88, 46, 50);
        label(page, title, 32, symbol == R.drawable.ic_back ? ACCENT : WHITE, 151, 42, 890, 58, LEFT, true);
        boolean wifi = Device.wifiConnected(this);
        boolean bluetooth = Device.bluetoothOn(this);
        if (wifi || Device.hasTransport(this, android.net.NetworkCapabilities.TRANSPORT_ETHERNET)) {
            icon(page, wifi ? R.drawable.ic_network : R.drawable.ic_lan, WHITE, bluetooth ? 1260 : 1312, 54, 34);
        }
        if (bluetooth) icon(page, R.drawable.ic_bt, WHITE, 1312, 54, 34);
        put(page, new View(this), 1370, 57, 2, 28).setBackgroundColor(0x55ffffff);
        TextClock clock = new TextClock(this);
        clock.setFormat12Hour("h:mm a");
        clock.setFormat24Hour("HH:mm");
        clock.setGravity(RIGHT);
        clock.setTextColor(WHITE);
        clock.setTextSize(TypedValue.COMPLEX_UNIT_PX, 31);
        put(page, clock, 1381, 42, 133, 58);
    }

    void hints(String guidance, String right) {
        label(page, guidance, 22, MUTED, 90, 805, 990, 46, LEFT, false);
        label(page, right, 22, MUTED, 1060, 805, 450, 46, RIGHT, false);
    }

    /** Standard Android focus and click handling also supports USB keyboards and pointers. */
    FrameLayout button(int x, int y, int width, int height, int radius, String description, Runnable fire) {
        return button(page, x, y, width, height, radius, description, fire);
    }

    FrameLayout button(FrameLayout parent, int x, int y, int width, int height, int radius,
                       String description, Runnable fire) {
        FrameLayout item = put(parent, new FrameLayout(this), x, y, width, height);
        item.setId(View.generateViewId());
        boolean grouped = height == 80;
        item.setBackground(grouped ? null : shape(GLASS, HAIRLINE, radius));
        item.setContentDescription(description);
        item.setDescendantFocusability(FrameLayout.FOCUS_BLOCK_DESCENDANTS);
        item.setFocusable(true);
        item.setOnClickListener(v -> fire.run());
        item.setOnFocusChangeListener((v, focused) -> {
            item.setBackground(focused ? shape(PAPER, 0xffffffff, radius)
                    : grouped ? null : shape(GLASS, HAIRLINE, radius));
            item.setElevation(focused ? 9f : 0f);
            float scale = focused ? 1.018f : 1f;
            v.animate().scaleX(scale).scaleY(scale).setDuration(125).start();
            for (int i = 0; i < item.getChildCount(); i++) {
                View child = item.getChildAt(i);
                if (!(child.getTag() instanceof Integer)) continue;
                int base = (Integer) child.getTag();
                int color = focused ? (base == MUTED ? SUB_INK : INK) : base;
                if (child instanceof TextView) ((TextView) child).setTextColor(color);
                if (child instanceof ImageView) ((ImageView) child).setColorFilter(color);
            }
        });
        return item;
    }

    FrameLayout pill(int x, int y, int width, int symbol, String title, Runnable fire) {
        FrameLayout item = button(x, y, width, 74, 37, title, fire);
        icon(item, symbol, ACCENT, 24, 18, 38).setTag(ACCENT);
        label(item, title, 27, WHITE, 73, 0, width - 91, 74, CENTER, true).setTag(WHITE);
        return item;
    }

    void tip(String message) { notice(this, message); }

    @SuppressWarnings("deprecation")
    static void notice(android.content.Context context, String message) {
        if (lastToast != null) lastToast.cancel();
        android.content.Context app = context.getApplicationContext();
        float density = app.getResources().getDisplayMetrics().density;
        TextView bubble = new TextView(app);
        bubble.setText(message);
        bubble.setGravity(CENTER);
        bubble.setTextColor(WHITE);
        bubble.setTextSize(18);
        int inset = Math.round(density * 14);
        bubble.setPadding(inset * 2, inset, inset * 2, inset);
        bubble.setBackground(shape(0xf3262736, HAIRLINE, inset * 2));
        lastToast = new Toast(app);
        lastToast.setView(bubble);
        lastToast.setDuration(Toast.LENGTH_SHORT);
        lastToast.show();
    }

    void confirm(String title, String body, String action, Runnable accepted) {
        sheet(title, body, action, null, accepted);
    }

    void textEntry(String title, String initial, Consumer<String> done) {
        input(title, initial, false, done);
    }

    void password(String title, Consumer<String> done) {
        input(title, "", true, done);
    }

    private void input(String title, String initial, boolean secret, Consumer<String> done) {
        EditText field = new EditText(this);
        field.setSingleLine();
        field.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
                | (secret ? InputType.TYPE_TEXT_VARIATION_PASSWORD : 0));
        field.setFilters(new InputFilter[]{new InputFilter.LengthFilter(100)});
        field.setText(initial);
        field.setSelection(field.length());
        field.setTextColor(WHITE);
        field.setTextSize(TypedValue.COMPLEX_UNIT_PX, 29);
        field.setBackground(shape(0x60000000, HAIRLINE, 20));
        field.setPadding(26, 0, 26, 0);
        sheet(title, "", "确定", field, () -> {
            String value = field.getText().toString().trim();
            if (!value.isEmpty()) done.accept(value);
        });
    }

    private void sheet(String title, String body, String action, EditText field, Runnable accepted) {
        if (popup != null) popup.dismiss();
        Dialog dialog = new Dialog(this, android.R.style.Theme_Material_NoActionBar_Fullscreen);
        popup = dialog;
        Window window = dialog.getWindow();
        window.setBackgroundDrawable(new ColorDrawable(0x88050718));
        window.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_PAN);
        FrameLayout host = new FrameLayout(this);
        FrameLayout card = new FrameLayout(this);
        card.setBackground(shape(0xf7282938, 0x55ffffff, 42));
        card.setClipToOutline(true);
        card.setElevation(24);
        int height = field != null ? 298 : body.length() <= 54 ? 350 : 438;
        host.addView(card, new FrameLayout.LayoutParams(824, height, CENTER));
        host.addOnLayoutChangeListener((v, l, t, r, b, ol, ot, or, ob) -> {
            float scale = Math.min((r-l)/1600f, (b-t)/900f);
            card.setScaleX(scale);
            card.setScaleY(scale);
        });
        label(card, title, 36, WHITE, 32, 22, 760, 64, CENTER, true);
        if (field == null) {
            ScrollView scroll = put(card, new ScrollView(this), 46, 96, 732, height - 214);
            TextView content = new TextView(this);
            content.setText(body);
            content.setGravity(CENTER);
            content.setTextColor(0xffe2e2ef);
            content.setTextSize(TypedValue.COMPLEX_UNIT_PX, 26);
            content.setLineSpacing(6, 1);
            scroll.addView(content);
            scroll.setFillViewport(true);
            dialog.setOnKeyListener((d, key, event) -> {
                if (key != android.view.KeyEvent.KEYCODE_DPAD_DOWN && key != android.view.KeyEvent.KEYCODE_DPAD_UP)
                    return false;
                if (event.getAction() == 0) scroll.smoothScrollBy(0, key == android.view.KeyEvent.KEYCODE_DPAD_DOWN ? 105 : -105);
                return true;
            });
        } else {
            put(card, field, 44, 103, 736, 76);
        }
        put(card, new View(this), 0, height-94, 824, 1).setBackgroundColor(HAIRLINE);
        put(card, new View(this), 412, height-94, 1, 94).setBackgroundColor(HAIRLINE);
        View cancel = sheetButton(card, 12, height, "取消", dialog::dismiss);
        sheetButton(card, 424, height, action, () -> {
            dialog.dismiss();
            accepted.run();
        });
        dialog.setContentView(host);
        dialog.setOnDismissListener(ignored -> { if (popup == dialog) popup = null; });
        dialog.show();
        window.setLayout(WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.MATCH_PARENT);
        (field == null ? cancel : field).requestFocus();
    }

    private View sheetButton(FrameLayout card, int x, int height, String text, Runnable click) {
        TextView item = label(card, text, 29, ACCENT, x, height-83, 388, 72, CENTER, true);
        item.setFocusable(true);
        item.setOnClickListener(v -> click.run());
        item.setOnFocusChangeListener((v, focused) -> {
            item.setTextColor(focused ? WHITE : ACCENT);
            item.setBackground(focused ? shape(0xff087bfa, 0xff64baff, 30) : null);
        });
        return item;
    }

    void permission(String name, Runnable granted) {
        if (checkSelfPermission(name) == android.content.pm.PackageManager.PERMISSION_GRANTED) {
            granted.run();
        } else if (afterGrant == null) {
            afterGrant = granted;
            requestPermissions(new String[]{name}, 81);
        }
    }

    @Override public void onRequestPermissionsResult(int number, String[] names, int[] results) {
        super.onRequestPermissionsResult(number, names, results);
        if (number != 81) return;
        Runnable action = afterGrant;
        afterGrant = null;
        if (results.length == 1 && results[0] == android.content.pm.PackageManager.PERMISSION_GRANTED) {
            if (action != null && !isFinishing()) action.run();
        } else {
            tip("权限未开启，请在潮汐设置的应用管理中查看");
        }
    }

    @Override protected void onDestroy() {
        if (popup != null) popup.dismiss();
        afterGrant = null;
        super.onDestroy();
    }
}
