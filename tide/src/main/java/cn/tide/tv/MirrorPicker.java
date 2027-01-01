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
    private static final int ROWS = 5;
    private final UpdatesActivity host;
    private final FrameLayout layer;
    private final Runnable dismiss;
    private final SharedPreferences prefs;
    private final List<String> names = new ArrayList<>();
    private final Map<String, String> results = new HashMap<>();
    private final Map<String, TextView> visible = new HashMap<>();
    private final Map<String, ReleaseLink> probes = new HashMap<>();
    private final List<View[]> navigation = new ArrayList<>();
    private ExecutorService workers;
    private ReleaseLink sync;
    private TextView footer;
    private int first;
    private String state;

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
            String data = prefs.getString("directory", "");
            if (data.isEmpty()) {
                try { data = SpeechFiles.text(host, "moretools-hosts.txt"); }
                catch (IOException missing) { host.tip("本地列表不可用，请刷新线路"); }
            }
            populate(MirrorDirectory.fromCache(data));
        }
        selectPage();
        state = "MoreTools   ·   " + (names.size() - 1) + " 条代理";
        draw(true);
        if (System.currentTimeMillis() - prefs.getLong("syncTime", 0) > 86400000L) refresh();
    }

    private void populate(List<String> mirrors) {
        names.clear();
        names.add("");
        names.addAll(mirrors);
    }

    private void selectPage() {
        int selected = Math.max(0, names.indexOf(prefs.getString("mirror", "")));
        first = selected / ROWS * ROWS;
    }

    void hide() {
        if (sync != null) sync.cancel();
        sync = null;
        for (ReleaseLink probe : probes.values()) probe.cancel();
        probes.clear();
        workers.shutdownNow();
        layer.removeAllViews();
        navigation.clear();
        visible.clear();
    }

    private void refresh() {
        if (sync != null || !probes.isEmpty()) { host.tip("请等待当前操作完成"); return; }
        ReleaseLink request = new ReleaseLink("");
        sync = request;
        state = "正在同步 MoreTools…";
        updateFooter();
        workers.execute(() -> {
            List<String> data;
            try { data = MirrorDirectory.fromPage(request.directory()); }
            catch (IOException unavailable) { data = new ArrayList<>(); }
            List<String> nodes = data;
            host.runOnUiThread(() -> {
                if (sync != request) return;
                sync = null;
                if (nodes.isEmpty()) {
                    state = "同步失败，使用已保存列表";
                    updateFooter();
                    return;
                }
                prefs.edit().putString("directory", String.join("\n", nodes))
                        .putLong("syncTime", System.currentTimeMillis()).apply();
                String saved = prefs.getString("mirror", "");
                if (!saved.isEmpty() && !nodes.contains(saved)) {
                    prefs.edit().remove("mirror").apply();
                    host.tip("原代理已下线，已切回 GitHub 直连");
                }
                state = "MoreTools   ·   " + nodes.size() + " 条代理";
                if (!names.subList(1, names.size()).equals(nodes)) {
                    populate(nodes);
                    selectPage();
                    draw(true);
                } else updateFooter();
            });
        });
    }

    private void test(String name) {
        if (probes.containsKey(name)) return;
        if (sync != null) {
            sync.cancel();
            sync = null;
            state = "MoreTools   ·   " + (names.size() - 1) + " 条代理";
        }
        ReleaseLink link = new ReleaseLink(name);
        probes.put(name, link);
        updateResult(name, "测速中…");
        workers.execute(() -> {
            String timing;
            try { timing = link.probe(); }
            catch (IOException unavailable) { timing = "不可用"; }
            String message = timing;
            host.runOnUiThread(() -> {
                if (probes.get(name) != link) return;
                probes.remove(name);
                updateResult(name, message);
            });
        });
    }

    private void updateResult(String name, String message) {
        if (!probes.containsKey(name)) results.put(name, message);
        TextView line = visible.get(name);
        if (line != null) line.setText(message);
        updateFooter();
    }

    private void updateFooter() {
        int count = (names.size() + ROWS - 1) / ROWS;
        String note = probes.isEmpty() ? state : "待完成 " + probes.size() + " 条";
        footer.setText(note + "      " + (first / ROWS + 1) + " / " + count);
    }

    private void choose(String name) {
        if (UpdateService.busy()) { host.tip("请在下载暂停后选择线路"); return; }
        if ("不可用".equals(results.get(name))) {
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
        FrameLayout item = host.button(layer, x, y, width, height, 22, title, click);
        host.label(item, title, 23, WHITE, 0, 0, width, height, CENTER, true).setTag(WHITE);
        return item;
    }

    private void move(int delta) {
        int next = first + delta * ROWS;
        if (next < 0 || next >= names.size()) return;
        first = next;
        draw(false);
    }

    private void draw(boolean highlightSelection) {
        navigation.clear();
        visible.clear();
        layer.removeAllViews();
        View body = put(layer, new View(host), 509, 93, 995, 699);
        body.setBackground(shape(0xff292c41, 0x49ffffff, 40));
        body.setClickable(true);
        host.label(layer, "下载线路", 37, WHITE, 560, 122, 345, 66, LEFT, true);
        navigation.add(new View[]{
                control("刷新列表", 919, 129, 163, 54, this::refresh),
                control("本页测速", 1096, 129, 163, 54, () -> {
                    for (int i = first; i < Math.min(first + ROWS, names.size()); i++) test(names.get(i));
                }),
                control("全部测速", 1273, 129, 174, 54, () -> {
                    for (String name : names) test(name);
                })});
        host.label(layer, "首字节用时与下载速度   ·   每条线路读取 128 KiB", 22, MUTED,
                562, 189, 895, 47, LEFT, false);
        String selected = prefs.getString("mirror", "");
        int focus = 1;
        for (int index = first; index < Math.min(names.size(), first + ROWS); index++) {
            String name = names.get(index);
            int y = 244 + 84 * (index - first);
            if (index != first) put(layer, new View(host), 560, y - 2, 890, 1).setBackgroundColor(HAIRLINE);
            FrameLayout row = host.button(layer, 542, y, 759, 80, 20, MirrorDirectory.label(name), () -> choose(name));
            if (selected.equals(name)) {
                host.icon(row, R.drawable.ic_check, 0xff44bf88, 16, 22, 36);
                if (highlightSelection) focus = index - first + 1;
            }
            host.label(row, MirrorDirectory.label(name), 25, WHITE, 64, 0, 395, 80, LEFT, true).setTag(WHITE);
            String text = probes.containsKey(name) ? "测速中…" : results.getOrDefault(name, "待测速");
            TextView result = host.label(row, text, 21, MUTED, 465, 0, 275, 80, RIGHT, false);
            result.setTag(MUTED);
            visible.put(name, result);
            navigation.add(new View[]{row, control("测速", 1323, y + 13, 123, 54, () -> test(name))});
        }
        footer = host.label(layer, "", 23, MUTED, 562, 689, 555, 57, LEFT, false);
        navigation.add(new View[]{control("上一页", 1123, 689, 155, 56, () -> move(-1)),
                control("下一页", 1292, 689, 155, 56, () -> move(1))});
        updateFooter();
        navigation.get(focus)[0].requestFocus();
    }

    boolean navigate(KeyEvent event) {
        int code = event.getKeyCode();
        if (code == KeyEvent.KEYCODE_PAGE_DOWN || code == KeyEvent.KEYCODE_PAGE_UP) {
            if (event.getAction() == KeyEvent.ACTION_DOWN) move(code == KeyEvent.KEYCODE_PAGE_DOWN ? 1 : -1);
            return true;
        }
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
                return true;
            }
        }
        navigation.get(1)[0].requestFocus();
        return true;
    }
}
