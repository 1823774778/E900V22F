package com.e900v22f.suite;

import android.view.Gravity;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.io.File;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import static com.e900v22f.suite.SettingsActivity.WHITE;
import static com.e900v22f.suite.SettingsUi.Page;

/** The rail stays mounted while a category, tab or child screen changes. */
final class SettingsOverview extends LinearLayout {
    private static final Page[] PAGES = Page.values();
    private static volatile long firmware;
    private final ExecutorService io = Executors.newSingleThreadExecutor();
    private final SettingsActivity host;
    private final SettingsUi ui;
    private final Entry[] entries = new Entry[PAGES.length];
    private Page selected = Page.NETWORK;

    SettingsOverview(SettingsActivity host, SettingsUi ui) {
        super(host);
        this.host = host;
        this.ui = ui;
        setOrientation(VERTICAL);
        LinearLayout brand = ui.box(false);
        brand.setGravity(Gravity.CENTER_VERTICAL);
        brand.setPadding(px(10), 0, 0, 0);
        ImageView logo = new ImageView(host);
        logo.setImageResource(R.mipmap.ic_launcher);
        brand.addView(logo, px(30), px(30));
        TextView name = ui.text(host.getString(R.string.app_name), 19, WHITE, true);
        name.setPadding(px(8), 0, 0, 0);
        brand.addView(name, -2, -1);
        addView(brand, -1, px(44));
        for (Page page : PAGES) {
            Entry entry = new Entry(host, page);
            entries[page.ordinal()] = entry;
            LayoutParams params = new LayoutParams(-1, px(38));
            params.topMargin = px(5);
            addView(entry, params);
        }
    }

    private int px(int value) { return ui.px(value); }

    void select(Page page, boolean inRail) {
        selected = page;
        for (Entry entry : entries) entry.paint(entry.page == page, inRail);
        if (inRail) entries[page.ordinal()].requestFocus();
    }

    void move(int step) {
        int next = selected.ordinal() + step;
        if (next >= 0 && next < PAGES.length) host.browse(PAGES[next]);
    }

    private final class Entry extends LinearLayout {
        final Page page;
        final ImageView icon, chevron;
        final TextView label;

        Entry(SettingsActivity context, Page page) {
            super(context);
            this.page = page;
            setGravity(Gravity.CENTER_VERTICAL);
            setPadding(px(16), 0, px(12), 0);
            setFocusableInTouchMode(true);
            setDefaultFocusHighlightEnabled(false);
            setContentDescription(page.title);
            icon = ui.image(page.symbol, WHITE);
            addView(icon, px(20), px(20));
            label = ui.text(page.title, 15, WHITE, true);
            label.setPadding(px(12), 0, 0, 0);
            addView(label, new LayoutParams(0, -1, 1));
            chevron = ui.image(R.drawable.symbol_chevron, WHITE);
            addView(chevron, px(14), px(14));
            setOnClickListener(v -> host.browse(page));
        }

        void paint(boolean selected, boolean inRail) {
            boolean active = selected && inRail;
            int ink = active ? 0xff232328 : WHITE;
            setSelected(selected);
            setBackground(ui.color(active ? 0xfffff7ef : selected ? 0xff26435b : 0xaa4a4d59,
                    selected && !inRail ? 0x9965b9df : 0x12ffffff, 1, 12));
            icon.setColorFilter(ink);
            label.setTextColor(ink);
            chevron.setColorFilter(active ? 0xff585861 : 0xffd7dae2);
        }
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
                host.refresh(Page.ABOUT);
            });
        });
    }

    void close() { io.shutdownNow(); }
}
