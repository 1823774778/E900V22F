package com.e900v22f.suite;

import android.animation.ValueAnimator;
import android.bluetooth.BluetoothAdapter;
import android.content.ComponentName;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.net.ConnectivityManager;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.os.Build;
import android.os.Environment;
import android.os.StatFs;
import android.text.format.Formatter;
import android.util.TypedValue;
import android.view.Display;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.animation.DecelerateInterpolator;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextClock;
import android.widget.TextView;

import java.io.File;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import static com.e900v22f.suite.SettingsActivity.*;
import static com.e900v22f.suite.SettingsUi.Page;

/** Dashboard selection is independent of the page stack. Arrow keys never open or scan a page. */
final class SettingsOverview extends FrameLayout {
    private static final Page[] PAGES = Page.values();
    private static final int COLUMNS = 4;
    private static final DecelerateInterpolator EASE = new DecelerateInterpolator();
    private static volatile long firmware;
    private final ExecutorService io = Executors.newSingleThreadExecutor();
    private final SettingsActivity host;
    private final SettingsUi ui;
    private final Tile[] cards = new Tile[PAGES.length];
    private final TextView device, selectedTitle, selectedHint;
    private final ImageView selectedIcon;
    private final ImageView connection, bluetooth;
    private Page selected = Page.NETWORK;
    private boolean queued, pending;

    SettingsOverview(SettingsActivity host, SettingsUi ui) {
        super(host);
        this.host = host;
        this.ui = ui;
        setClipChildren(false);
        setLayoutDirection(LAYOUT_DIRECTION_LTR);
        LinearLayout top = ui.box(false);
        top.setGravity(Gravity.CENTER_VERTICAL);
        device = ui.text("", 15, 0xffdae7ff, true);
        device.setLetterSpacing(.05f);
        showDevice();
        top.addView(device, new LinearLayout.LayoutParams(0, -1, 1));
        bluetooth = statusIcon(R.drawable.symbol_bt);
        connection = statusIcon(R.drawable.symbol_network);
        top.addView(bluetooth, px(22), px(18));
        top.addView(connection, px(30), px(19));
        TextClock clock = new TextClock(host);
        clock.setFormat12Hour("h:mm a");
        clock.setFormat24Hour("HH:mm");
        clock.setTextSize(TypedValue.COMPLEX_UNIT_PX, px(21));
        clock.setTextColor(WHITE);
        clock.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        clock.setGravity(Gravity.CENTER_VERTICAL);
        clock.setPadding(px(11), 0, 0, 0);
        top.addView(clock, -2, -1);
        addView(top, at(49, 31, 862, 36));
        TextView title = ui.text("系统设置", 32, WHITE, true);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        addView(title, at(48, 77, 340, 51));
        TextView hint = ui.text("选择下方分类，按确定进入",14,MIST,false);
        hint.setGravity(Gravity.END|Gravity.CENTER_VERTICAL);
        addView(hint,at(535,82,377,44));
        selectedIcon=ui.image(Page.NETWORK.symbol,Page.NETWORK.accent);
        selectedTitle=ui.text(Page.NETWORK.title,19,WHITE,true);
        selectedHint=ui.text(Page.NETWORK.description.replace("\n",""),14,MIST,false);
        addView(selectedIcon,at(52,405,30,30));
        addView(selectedTitle,at(97,396,158,48));
        addView(selectedHint,at(255,398,652,46));
        for (Page page : PAGES) {
            int i = page.ordinal();
            Tile card = new Tile(page);
            addView(card, at(48 + i % COLUMNS * 219, 149 + i / COLUMNS * 122, 207, 108));
            cards[i] = card;
        }
        LinearLayout hints = ui.box(false);
        hints.setGravity(Gravity.CENTER_VERTICAL);
        hints.addView(ui.image(R.drawable.symbol_dpad, MIST), px(18), px(18));
        hint(hints, "移动");
        TextView ok = ui.text("OK", 10, MIST, true);
        ok.setGravity(Gravity.CENTER);
        ok.setBackground(ui.color(0, 0xaabecde6, 1, 5));
        hints.addView(ok, px(25), px(16));
        hint(hints, "进入");
        hints.addView(ui.image(R.drawable.symbol_back, MIST), px(19), px(19));
        hint(hints, "退出");
        addView(hints, at(49, 477, 600, 35));
        TextClock date = new TextClock(host);
        date.setFormat12Hour("yyyy年M月d日");
        date.setFormat24Hour("yyyy年M月d日");
        date.setGravity(Gravity.END | Gravity.CENTER_VERTICAL);
        date.setTextSize(TypedValue.COMPLEX_UNIT_PX, px(14));
        date.setTextColor(MIST);
        addView(date, at(650, 477, 261, 35));
    }

    private int px(int n) { return ui.px(n); }
    private LayoutParams at(int x, int y, int w, int h) {
        LayoutParams p = new LayoutParams(px(w), px(h), Gravity.LEFT | Gravity.TOP);
        p.setMargins(px(x), px(y), 0, 0);
        return p;
    }

    private void hint(LinearLayout hints, String label) {
        TextView caption = ui.text(label, 14, MIST, false);
        caption.setPadding(px(8), 0, px(24), 0);
        hints.addView(caption, -2, -1);
    }

    private ImageView statusIcon(int id) {
        ImageView image = ui.image(id, WHITE);
        image.setVisibility(GONE);
        return image;
    }

    private void showDevice() {
        device.setText(firmware > 0 ? "E900V22F    ·    构建 " + firmware : "Android " + Build.VERSION.RELEASE);
    }

    long firmware() { return firmware; }
    void loadVersion() {
        if (firmware != 0) return;
        io.execute(() -> {
            // Older 16/17 images require hashing a 53 MB system APK. Never read it on a key press.
            try { firmware = FirmwareIdentity.read(new File("/system")); }
            catch (Exception unavailable) { firmware = -1; }
            host.runOnUiThread(() -> {
                if (io.isShutdown()) return;
                showDevice();
                host.refresh(Page.ABOUT);
            });
        });
    }

    void close() { io.shutdownNow(); }
    Page selected() { return selected; }
    void select(Page page) {
        selected = page;
        cards[page.ordinal()].requestFocus();
    }

    void move(int key) {
        int i = selected.ordinal();
        switch (key) {
            case KeyEvent.KEYCODE_DPAD_LEFT: if (i % COLUMNS != 0) i--; break;
            case KeyEvent.KEYCODE_DPAD_RIGHT: if (i % COLUMNS != COLUMNS - 1) i++; break;
            case KeyEvent.KEYCODE_DPAD_UP: i -= COLUMNS; break;
            case KeyEvent.KEYCODE_DPAD_DOWN: i += COLUMNS; break;
        }
        if (i >= 0 && i < cards.length) select(PAGES[i]);
    }

    /** Coalesce connectivity broadcasts without moving focus or rebuilding the eight tiles. */
    void refresh() {
        if (io.isShutdown()) return;
        if (queued) { pending = true; return; }
        queued = true;
        postDelayed(() -> {
            pending = false;
            if (io.isShutdown() || getVisibility() != VISIBLE) { queued = false; return; }
            io.execute(() -> {
                Summary values = new Summary(host);
                host.runOnUiThread(() -> {
                    if (io.isShutdown()) return;
                    queued = false;
                    if (pending && getVisibility() == VISIBLE) refresh();
                    for (Page page : PAGES) cards[page.ordinal()].summary(values.text[page.ordinal()]);
                    bluetooth.setVisibility(values.bluetoothOn ? VISIBLE : GONE);
                    connection.setVisibility(values.networkIcon != 0 ? VISIBLE : GONE);
                    if (values.networkIcon != 0) connection.setImageResource(values.networkIcon);
                });
            });
        }, 80);
    }

    private static final class Summary {
        final String[] text = new String[PAGES.length];
        boolean bluetoothOn;
        int networkIcon;
        Summary(SettingsActivity host) {
            for (Page page : PAGES) text[page.ordinal()] = page.caption;
            try {
                ConnectivityManager cm = host.getSystemService(ConnectivityManager.class);
                Network network = cm == null ? null : cm.getActiveNetwork();
                NetworkCapabilities caps = network == null ? null : cm.getNetworkCapabilities(network);
                if (caps == null) text[Page.NETWORK.ordinal()] = "尚未连接网络";
                else {
                    boolean ethernet = caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET);
                    boolean wifi = caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI);
                    networkIcon = ethernet ? R.drawable.symbol_lan : wifi ? R.drawable.symbol_network : 0;
                    text[Page.NETWORK.ordinal()] = caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_CAPTIVE_PORTAL)
                            ? "需要登录网络" : ethernet ? "有线网络已连接" : wifi ? "Wi-Fi 已连接" : "网络已连接";
                }
            } catch (RuntimeException ignored) { }
            try {
                Display.Mode mode = host.getWindowManager().getDefaultDisplay().getMode();
                text[Page.MEDIA.ordinal()] = mode.getPhysicalHeight() + "p  ·  " + Math.round(mode.getRefreshRate()) + " Hz";
            } catch (RuntimeException ignored) { }
            try {
                BluetoothAdapter adapter = SystemRoutes.bluetooth(host);
                if (adapter != null) {
                    bluetoothOn = adapter.isEnabled();
                    text[Page.REMOTE.ordinal()] = bluetoothOn ? "蓝牙已开启" : "蓝牙已关闭";
                }
            } catch (RuntimeException ignored) { }
            try {
                ComponentName home = SystemRoutes.resolvedHome(host);
                if (home != null) text[Page.HOME.ordinal()] = "默认桌面  ·  " + host.label(home.getPackageName());
            } catch (RuntimeException ignored) { }
            try {
                StatFs disk = new StatFs(Environment.getDataDirectory().getAbsolutePath());
                text[Page.SYSTEM.ordinal()] = "可用空间  " + Formatter.formatShortFileSize(host, disk.getAvailableBytes());
            } catch (RuntimeException ignored) { }
            text[Page.ABOUT.ordinal()] = "Android " + Build.VERSION.RELEASE + "  ·  版本信息";
        }
    }

    private final class Tile extends FrameLayout {
        private final Page page;
        private final ImageView symbol, arrow;
        private final TextView label, detail;
        private final GradientDrawable surface, focus;
        Tile(Page page) {
            super(host);
            this.page = page;
            setFocusableInTouchMode(true);
            setFocusable(true);
            setDefaultFocusHighlightEnabled(false);
            surface = ui.color(0, 0x1fffffff, 1, 17);
            surface.setOrientation(GradientDrawable.Orientation.TL_BR);
            surface.setColors(new int[]{(page.accent & 0x00ffffff) | 0x40202020, 0xc418233d});
            focus = ui.color(page.accent, 0x99ffffff, 1, 17);
            focus.setColors(new int[]{0xfff8fcff,page.accent});
            focus.setOrientation(GradientDrawable.Orientation.TL_BR);
            symbol = ui.image(page.symbol, page.accent);
            arrow = ui.image(R.drawable.symbol_chevron, SettingsUi.BLUE);
            label = ui.text(page.title, 19, WHITE, true);
            detail = ui.text(page.caption, 13, MIST, false);
            addView(symbol, at(17, 20, 30, 30));
            addView(arrow, at(173, 25, 15, 15));
            addView(label, at(56, 20, 115, 30));
            addView(detail, at(18, 63, 174, 25));
            setOnClickListener(v -> host.select(page));
            setOnFocusChangeListener((v, active) -> {
                if (active) {
                    selected = page;
                    selectedTitle.setText(page.title);
                    selectedHint.setText(page.description.replace("\n",""));
                    selectedIcon.setImageResource(page.symbol);
                    selectedIcon.setColorFilter(page.accent);
                }
                paint(active);
            });
            summary(page.caption);
            paint(false);
        }
        void summary(String value) {
            if (value.contentEquals(detail.getText()) && getContentDescription() != null) return;
            detail.setText(value);
            setContentDescription(page.title + "，" + value);
        }
        void paint(boolean active) {
            setBackground(active ? focus : surface);
            label.setTextColor(active ? SettingsUi.INK : WHITE);
            detail.setTextColor(active ? SettingsUi.SLATE : MIST);
            symbol.setColorFilter(active ? SettingsUi.BLUE : page.accent);
            arrow.setVisibility(active ? VISIBLE : INVISIBLE);
            float zoom = active ? 1.04f : 1f;
            animate().cancel();
            if (isLaidOut() && isShown() && ValueAnimator.areAnimatorsEnabled())
                animate().scaleX(zoom).scaleY(zoom).setDuration(125).setInterpolator(EASE).start();
            else { setScaleX(zoom); setScaleY(zoom); }
        }
    }
}
