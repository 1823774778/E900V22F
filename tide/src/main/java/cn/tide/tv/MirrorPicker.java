package cn.tide.tv;

import android.content.SharedPreferences;
import android.view.KeyEvent;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.TextView;

import java.io.IOException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import static cn.tide.tv.SeaActivity.*;

/** TV dropdown with an independent test button beside every selectable route. */
final class MirrorPicker {
    private android.widget.ScrollView scroll;
    private FrameLayout list;
    private final UpdatesActivity host;
    private final FrameLayout layer;
    private final Runnable dismiss;
    private final SharedPreferences prefs;
    private final List<String> names = new ArrayList<>();
    private final Map<String, MirrorDirectory.Measurement> results = MirrorSpeed.results;
    private final Map<String, TextView> visible = new HashMap<>();
    private final Map<String, ReleaseLink> probes = MirrorSpeed.running;
    private final List<View[]> navigation = new ArrayList<>();
    private ExecutorService workers;
    private ReleaseLink sync;
    private TextView footer;
    private String state;
    private final Runnable changed = this::reorder;

    MirrorPicker(UpdatesActivity host, FrameLayout layer, Runnable dismiss) {
        this.host = host;
        this.layer = layer;
        this.dismiss = dismiss;
        this.prefs = UpdateService.state(host);
        layer.setBackgroundColor(0x89080b1a);
        layer.setOnClickListener(v -> dismiss.run());
    }

    void show() {
        workers = Executors.newFixedThreadPool(3);
        if (names.isEmpty()) {
            String data = prefs.getString("akams.directory", "");
            if (data.isEmpty()) {
                try { data = SpeechFiles.text(host, "akams-hosts.txt"); }
                catch (IOException missing) { host.tip("本地列表不可用，请刷新线路"); }
            }
            populate(MirrorDirectory.fromCache(data));
        }
        MirrorSpeed.listener = changed;
        state = "AKAMS   ·   " + (names.size() - 1) + " 条代理";
        MirrorDirectory.fastestFirst(names, results);
        draw();
        if (!MirrorSpeed.starting && probes.isEmpty() && System.currentTimeMillis() - prefs.getLong("akams.syncTime", 0) > 86400000L) refresh();
    }

    private void populate(List<String> mirrors) {
        names.clear();
        names.add("");
        names.add(MirrorDirectory.DEFAULT);
        String saved = prefs.getString("mirror", "");
        if (!saved.isEmpty() && saved.equals(MirrorDirectory.normalize(saved)) && !names.contains(saved)) names.add(saved);
        for (String node : mirrors) if (!names.contains(node)) names.add(node);
    }

    void hide() {
        if (MirrorSpeed.listener == changed) MirrorSpeed.listener = null;
        if (sync != null) sync.cancel();
        sync = null;
        workers.shutdownNow();
        layer.removeAllViews();
        navigation.clear();
        visible.clear();
    }

    private void refresh() {
        if (MirrorSpeed.starting || sync != null || !probes.isEmpty()) { host.tip("请等待当前操作完成"); return; }
        ReleaseLink request = new ReleaseLink("");
        sync = request;
        state = "正在同步 AKAMS…";
        updateFooter();
        workers.execute(() -> {
            List<String> data;
            try { data = MirrorDirectory.fromSource(request.directory()); }
            catch (IOException | RuntimeException unavailable) { data = new ArrayList<>(); }
            List<String> nodes = data;
            host.runOnUiThread(() -> {
                if (sync != request) return;
                sync = null;
                if (nodes.isEmpty()) {
                    state = "同步失败，使用已保存列表";
                    updateFooter();
                    return;
                }
                prefs.edit().putString("akams.directory", String.join("\n", nodes))
                        .putLong("akams.syncTime", System.currentTimeMillis()).apply();
                populate(nodes);
                MirrorDirectory.fastestFirst(names, results);
                state = "AKAMS  ·  " + (names.size() - 1) + " 条代理";
                draw();
            });
        });
    }

    private void start(String... routes) {
        if (!probes.isEmpty() || MirrorSpeed.starting) { host.tip("测速仍在进行"); return; }
        if (sync != null) { sync.cancel(); sync = null; }
        if (routes.length > 1) {
            navigation.get(0)[1].requestFocus();
            scroll.scrollTo(0, 0);
        }
        MirrorSpeed.starting = true;
        try {
            host.startForegroundService(new android.content.Intent(host, MirrorSpeed.class).putExtra("names", routes));
        } catch (RuntimeException denied) {
            MirrorSpeed.starting = false;
            host.tip("无法启动后台测速");
        }
    }

    private String resultText(String name) {
        if (probes.containsKey(name)) return "测速中…";
        if (!results.containsKey(name)) return "待测速";
        MirrorDirectory.Measurement result = results.get(name);
        return result == null ? "不可用" : result.display();
    }

    private void reorder() {
        View focus = host.getCurrentFocus();
        int old = -1;
        Map<String, View[]> byName = new HashMap<>();
        for (int i = 0; i < names.size(); i++) {
            View[] row = navigation.get(i + 1);
            byName.put(names.get(i), row);
            if (focus == row[0] || focus == row[1]) old = i;
        }
        MirrorDirectory.fastestFirst(names, results);
        for (int i = 0; i < names.size(); i++) {
            String name = names.get(i);
            View[] row = byName.get(name);
            navigation.set(i + 1, row);
            for (int j = 0; j < 2; j++) {
                FrameLayout.LayoutParams p = (FrameLayout.LayoutParams) row[j].getLayoutParams();
                p.topMargin = i * 84 + j * 13;
                row[j].setLayoutParams(p);
            }
            visible.get(name).setText(resultText(name));
            if (old >= 0 && (focus == row[0] || focus == row[1])) {
                final int delta = (i - old) * 84;
                scroll.scrollBy(0, delta);
            }
        }
        state = results.get(names.get(0)) == null ? "暂无可用结果" : "最快  ·  " + MirrorDirectory.label(names.get(0));
        updateFooter();
    }

    private void updateFooter() {
        footer.setText(probes.isEmpty() ? state : "后台测速中  ·  剩余 " + probes.size() + " 条    " + state);
    }

    private void choose(String name) {
        if (UpdateService.busy()) { host.tip("请在下载暂停后选择线路"); return; }
        if (results.containsKey(name) && results.get(name) == null) {
            host.confirm("这条线路上次测速失败", "仍然使用 " + MirrorDirectory.label(name) + " 吗？", "选用",
                    () -> save(name));
        } else save(name);
    }

    private void save(String name) {
        prefs.edit().putString("mirror", name).apply();
        dismiss.run();
        host.tip("已选用 " + MirrorDirectory.label(name));
    }

    private View control(String title, int x, int y, int width, int height, Runnable click) {
        FrameLayout item = host.button(title.equals("测速") ? list : layer, x, y, width, height, 22, title, click);
        host.label(item, title, 23, TEXT, 0, 0, width, height, CENTER, true).setTag(TEXT);
        return item;
    }

    private void draw() {
        navigation.clear();
        visible.clear();
        layer.removeAllViews();
        View body = put(layer, new View(host), 509, 93, 995, 699);
        body.setBackground(MATERIAL.panel(40));
        body.setClickable(true);
        host.label(layer, "下载线路", 37, TEXT, 560, 122, 345, 66, LEFT, true);
        navigation.add(new View[]{
                control("刷新列表", 919, 129, 163, 54, this::refresh),
                control("全部测速", 1100, 129, 174, 54, () -> start(names.toArray(new String[0])))});
        host.label(layer, "AKAMS  ·  每条读取 128 KiB，实时按速度排序，离开后继续测速", 22, MUTED,
                562, 189, 895, 47, LEFT, false);
        String selected = prefs.getString("mirror", "");
        scroll = put(layer, new android.widget.ScrollView(host), 530, 240, 943, 427);
        scroll.setFocusable(false);
        list = new FrameLayout(host);
        scroll.addView(list, new FrameLayout.LayoutParams(-1, names.size() * 84));
        int focus = results.isEmpty() ? 1 : 0;
        for (int index = 0; index < names.size(); index++) {
            String name = names.get(index);
            int y = 84 * index;
            FrameLayout row = host.button(list, 12, y, 759, 80, 20, MirrorDirectory.label(name), () -> choose(name));
            if (selected.equals(name)) {
                host.icon(row, R.drawable.ic_check, 0xff44bf88, 16, 22, 36);
                if (results.isEmpty()) focus = index + 1;
            }
            host.label(row, MirrorDirectory.label(name), 25, TEXT, 64, 0, 395, 80, LEFT, true).setTag(TEXT);
            String text = resultText(name);
            TextView result = host.label(row, text, 21, MUTED, 465, 0, 275, 80, RIGHT, false);
            result.setTag(MUTED);
            visible.put(name, result);
            navigation.add(new View[]{row, control("测速", 793, y + 13, 123, 54, () -> start(name))});
        }
        footer = host.label(layer, "", 23, MUTED, 562, 689, 890, 57, LEFT, false);
        updateFooter();
        navigation.get(focus)[0].requestFocus();
        if (focus > 1) { int y = (focus - 1) * 84; scroll.post(() -> scroll.scrollTo(0, y)); }
    }

    boolean navigate(KeyEvent event) {
        int code = event.getKeyCode();
        if (code < KeyEvent.KEYCODE_DPAD_UP || code > KeyEvent.KEYCODE_DPAD_RIGHT) return false;
        if (event.getAction() != KeyEvent.ACTION_DOWN) return true;
        View current = host.getCurrentFocus();
        for (int y = 0; y < navigation.size(); y++) {
            View[] line = navigation.get(y);
            for (int x = 0; x < line.length; x++) {
                if (current != line[x]) continue;
                int row = y, column = x;
                if (code == KeyEvent.KEYCODE_DPAD_UP) row--;
                if (code == KeyEvent.KEYCODE_DPAD_DOWN) row++;
                if (code == KeyEvent.KEYCODE_DPAD_LEFT) column--;
                if (code == KeyEvent.KEYCODE_DPAD_RIGHT) column++;
                row = Math.max(0, Math.min(row, navigation.size() - 1));
                View[] other = navigation.get(row);
                other[Math.max(0, Math.min(column, other.length - 1))].requestFocus();
                if (row > 0) {
                    int top = (row - 1) * 84;
                    if (top < scroll.getScrollY()) scroll.scrollTo(0, top);
                    else if (top + 84 > scroll.getScrollY() + 427) scroll.scrollTo(0, top + 84 - 427);
                }
                return true;
            }
        }
        navigation.get(1)[0].requestFocus();
        return true;
    }
}
