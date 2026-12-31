package com.e900v22f.suite;

import android.Manifest;
import android.app.Activity;
import android.content.BroadcastReceiver;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ActivityInfo;
import android.content.pm.PackageManager;
import android.text.InputType;
import android.view.KeyEvent;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.function.Consumer;

/** Direct launcher commands are available before pairing. Other values come from HaloTV. */
final class HaloSettings {
    static final String ACTION = "com.e900v22f.suite.HALO_SETTINGS";
    private static final String PKG = BootReceiver.HALOTV.getPackageName();
    private static final ComponentName CONFIG = new ComponentName(PKG, "app.orchard.tv.guard.ConfigReceiver");
    private static final String WALLPAPER = "wallpaper";
    private final SettingsActivity host;

    private final HaloLink link;

    HaloSettings(SettingsActivity host) {
        this.host = host;
        link = new HaloLink(host);
    }

    void resume() { link.sync(); }
    void close() { link.close(); }

    private boolean available() {
        if (!SystemRoutes.secure(host) || !SystemRoutes.available(host, BootReceiver.HALOTV)) return false;
        try {
            PackageManager pm = host.getPackageManager();
            ActivityInfo receiver = pm.getReceiverInfo(CONFIG, 0);
            return SystemRoutes.allowed(host, receiver) && Manifest.permission.WRITE_SECURE_SETTINGS.equals(receiver.permission)
                    && pm.getPackageInfo(PKG, 0).getLongVersionCode() >= 443;
        } catch (PackageManager.NameNotFoundException | RuntimeException e) { return false; }
    }

    void appearance() {
        choice("桌面文字颜色", "clockTextColor", "自动|白色|深灰|黑色", "3|0|1|2");
        choice("设置图标位置", "settingsIconPosition", "左边|右边", "0|1");
        choice("设置图标显示", "settingsIconVisibility", "常驻|淡出|隐藏", "0|1|2");
        String[] labels = {"信号源", "网络", "清理后台", "电源", "切换壁纸", "扫码设置"};
        List<String> keys = Arrays.asList("source", "network", "clean", "power", "wallpaper", "phone_settings");
        List<Integer> picked = new ArrayList<>();
        if (link.connected()) {
            JSONArray values = link.settings().optJSONArray("desktopShortcuts");
            for (int i = 0; i < values.length(); i++) {
                int id = keys.indexOf(values.optString(i));
                if (id >= 0 && !picked.contains(id)) picked.add(id);
            }
        }
        host.shortcuts(new SettingsUi.Shortcuts(labels, picked, link.connected(), id -> {
            if (!ready()) return;
            List<Integer> next = new ArrayList<>(picked);
            if (!next.remove(Integer.valueOf(id))) {
                if (next.size() >= 3) { host.tip("已选三项，请先移除一项"); return; }
                next.add(id);
            }
            List<String> values = new ArrayList<>();
            for (int index : next) values.add(keys.get(index));
            link.change("desktopShortcuts", String.join(",", values));
        }));
    }

    void layout() {
        choice("每行应用数量", "homeColumns", "每行 4 个|每行 5 个|每行 6 个|每行 7 个|每行 8 个", "4|5|6|7|8",
                "home_columns", 4, 5, 6, 7, 8);
        if (link.connected()) choice("桌面排列", "homeLayout", "单排|第二排预览|双排显示", "0|1|2");
        else choice("桌面排列", "homeLayout", "单排|第二排预览", "0|1", "one_row_home", true, false);
        if (link.connected()) choice("应用名称显示", "appNameStyle", "仅选中时显示|始终显示|神奇气泡", "0|1|2");
        else choice("应用名称显示", "appNameStyle", "仅选中时显示|始终显示", "0|1", "show_all_names", false, true);
        pairingRow();
    }

    void dock() {
        if (link.connected()) choice("底板样式", "plateStyle", "磨砂|液态玻璃|不显示", "0|1|2");
        else choice("底板样式", "plateStyle", "磨砂|不显示", "0|2", "home_plate", true, false);
        choice("图标大小", "dockSize", "小|默认|大", "0|1|2");
        choice("图标形状", "iconShape", "矩形|方形|圆形", "0|1|2");
        toggle("紧凑圆角", "compactDockCorners");
    }

    void wallpaper() {
        choice("内置壁纸", "selected", "开往 2027 的第一班车|山海一日|黑胶唱片", "land:train2027|land:sea|land:vinyl",
                WALLPAPER, "land:train2027", "land:sea", "land:vinyl");
        if (available()) {
            String[] labels = {"数字时钟", "翻页时钟", "系统屏保", "航拍", "照片", "视频"};
            String[] keys = {"clock", "flip_clock", "system", "aerial", "photos", "videos"};
            host.row("HaloTV 屏保样式", label("screensaver", labels, keys, "选择样式"), () ->
                    host.ui.choose("HaloTV 屏保样式", labels, Arrays.asList(keys).indexOf(link.value("screensaver")),
                            i -> direct("screensaver", keys[i], labels[i])));
        }
        choice("屏保启动时间", "screensaverMinutes", "从不|2 分钟|5 分钟|10 分钟|20 分钟", "0|2|5|10|20");
        toggle("返回键启动屏保", "backStartsScreensaver");
        toggle("屏保时钟", "screensaverClock");
        toggle("视频壁纸静音", "videoWallpaperMuted");
    }

    void clock() {
        choice("时钟位置", "clockPosition", "左侧|居中|放入状态栏", "0|2|3", "clock_position", 0, 2, 3);
        choice("时钟大小", "clockSizeMode", "默认|大|特大", "0|1|2", "clock_size_mode", 0, 1, 2);
        choice("时间格式", "clockHours", "跟随系统|24 小时|12 小时", "system|24|12");
        toggle("细体时钟", "clockLight");
        toggle("显示时间", "showHomeTime");
        toggle("显示日期", "showHomeDate");
        toggle("显示农历", "showLunarDate");
    }

    void weather() {
        choice("天气显示", "weatherDisplay", "详细|简洁|关闭", "detailed|simple|off");
        host.row("桌面天气城市", link.connected() ? link.value("city") : "", () -> {
            if (ready()) edit("桌面天气城市", "输入城市名，如南宁", link.value("city"), false,
                    city -> link.change("city", city));
        });
        toggle("显示网络速度", "showNetworkSpeed");
        toggle("显示设备容量", "showDeviceCapacity");
        toggle("内置壁纸天气", "builtinWeather");
    }

    void effects() {
        choice("桌面动效", "effects", "自动|轻量|完整", "auto|lite|full", "effects", "auto", "lite", "full");
        choice("焦点样式", "focusStyle", "高对比|标准|液态滑动|经典玻璃滑动",
                "high_contrast|standard|liquid_slide|classic_glass_slide");
        choice("桌面按键音", "uiSounds", "电视|原声|轻柔|气泡|关闭", "tv|aerial|soft|pop|off");
        toggle("音乐灵动岛", "islandEnabled");
        toggle("显示音乐播放信息", "islandMusic");
        toggle("空闲时自动清理", "autoCleanIdle");
    }

    void profile() {
        toggle("显示头像", "showHomeAvatar");
        toggle("显示问候语", "showHomeGreeting");
        host.row("自定义问候语", link.connected() ? link.value("customGreeting") : "", () -> {
            if (ready()) edit("自定义问候语", "留空恢复默认问候语", link.value("customGreeting"), false,
                    value -> link.change("customGreeting", value));
        });
        pairingRow();
    }

    void family() {
        JSONObject family = link.family();
        if (family != null) {
            String active = "elders".equals(family.optString("kind")) ? "长辈模式" : "儿童模式";
            host.row("当前模式", family.optBoolean("active") ? active : "标准桌面", null);
            host.row("家长密码", family.optBoolean("pinSet") ? "已设置" : "未设置", null);
            host.row("儿童今日使用", family.optInt("usedMin") + " 分钟", null);
            host.row("长辈休息提醒", family.optInt("elderReminderMinutes") + " 分钟", null);
        } else pairingRow();
        host.row("管理儿童与长辈模式", "在 HaloTV 设置中选择可用应用、时长和家长密码", this::launch);
    }

    private void launch() {
        if (!BootReceiver.launch(host, BootReceiver.HALOTV)) host.tip("请先安装 HaloTV 标准版");
    }

    String hint() {
        return link.connected() ? "" : "按确定连接本机 HaloTV，读取并修改桌面设置。";
    }

    private void pairingRow() {
        host.row("连接 HaloTV", link.status(), this::pair);
    }

    void connection() {
        pairingRow();
        host.row("打开 HaloTV", "在桌面设置的「手机连接」中查看地址和二维码", this::launch);
        if (link.paired()) {
            host.row("刷新桌面设置", "读取 HaloTV 的当前配置", link::sync);
            host.row("解除连接", "删除本机保存的连接码", () ->
                    host.confirm("解除连接", "再次同步桌面设置时需重新输入连接码。", "解除", link::disconnect));
        }
    }

    private boolean ready() {
        if (!link.connected()) { pair(); return false; }
        return true;
    }

    private void pair() {
        if (!SystemRoutes.available(host, BootReceiver.HALOTV)) { host.tip("请先安装 HaloTV 标准版"); return; }
        edit("连接本机 HaloTV", "打开 HaloTV 设置 → 手机连接，输入地址末尾的 8 位连接码。端口非 8790 时，输入端口号、斜杠和连接码。", "", true, value -> {
            String[] parts = value.toLowerCase(java.util.Locale.ROOT).split("/", -1);
            link.pair(parts[parts.length - 1], parts.length == 1 ? 8790 : Integer.parseInt(parts[0]));
        });
    }

    private void edit(String title, String hint, String initial, boolean secret, Consumer<String> save) {
        LinearLayout panel = host.ui.box(true);
        SettingsUi.Modal dialog = host.ui.dialog(title, panel);
        panel.addView(host.ui.description(hint), -1, -2);
        EditText input = new EditText(host);
        input.setSingleLine(true);
        input.setSaveEnabled(false);
        input.setImportantForAutofill(EditText.IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS);
        if (secret) input.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        input.setText(initial);
        input.setSelectAllOnFocus(true);
        panel.addView(input, -1, host.px(54));
        LinearLayout actions = host.ui.box(false);
        TextView cancel = host.ui.action("取消", dialog::dismiss);
        TextView accept = host.ui.action(secret ? "连接" : "保存", () -> {
            String value = input.getText().toString().trim();
            if (secret && !value.matches("(879[0-9]/)?[A-Za-z0-9]{8}")) {
                input.setError("请核对 8 位连接码");
                input.requestFocus();
                return;
            }
            dialog.dismiss();
            save.accept(value);
        });
        actions.addView(cancel, new LinearLayout.LayoutParams(0, host.px(45), 1));
        actions.addView(new android.view.View(host), host.px(10), 1);
        actions.addView(accept, new LinearLayout.LayoutParams(0, host.px(45), 1));
        panel.addView(actions, -1, -2);
        dialog.setOnKeyListener((v, key, event) -> {
            if (input.hasFocus() && key != KeyEvent.KEYCODE_DPAD_DOWN) return false;
            if (key == KeyEvent.KEYCODE_DPAD_DOWN || key == KeyEvent.KEYCODE_DPAD_UP
                    || key == KeyEvent.KEYCODE_DPAD_LEFT || key == KeyEvent.KEYCODE_DPAD_RIGHT) {
                if (event.getAction() == KeyEvent.ACTION_DOWN) {
                    if (key == KeyEvent.KEYCODE_DPAD_UP) input.requestFocus();
                    else if (key == KeyEvent.KEYCODE_DPAD_LEFT) cancel.requestFocus();
                    else accept.requestFocus();
                }
                return true;
            }
            return dialog.confirm(event, panel.findFocus());
        });
        int secure = android.view.WindowManager.LayoutParams.FLAG_SECURE;
        boolean protect = secret && (host.getWindow().getAttributes().flags & secure) == 0;
        if (protect) host.getWindow().addFlags(secure);
        dialog.setOnDismissListener(() -> {
            input.getText().clear();
            if (protect) host.getWindow().clearFlags(secure);
        });
        input.setImeOptions(android.view.inputmethod.EditorInfo.IME_ACTION_DONE);
        input.setOnEditorActionListener((v, action, event) -> {
            if (action != android.view.inputmethod.EditorInfo.IME_ACTION_DONE) return false;
            accept.performClick();
            return true;
        });
        host.ui.open(dialog);
        input.requestFocus();
    }

    private void toggle(String title, String key) {
        if (link.settings() == null) {
            host.row(title, "", this::pair);
            return;
        }
        if (!link.settings().has(key)) return;
        boolean enabled = link.settings().optBoolean(key);
        host.toggle(title, enabled ? "已开启" : "已关闭", enabled, () -> link.change(key, String.valueOf(!enabled)));
    }

    private String label(String key, String[] labels, String[] keys, String fallback) {
        int index = Arrays.asList(keys).indexOf(link.value(key));
        return index < 0 ? fallback : labels[index];
    }

    private void choice(String title, String key, String labels, String keys) {
        choice(title, key, labels, keys, null);
    }

    private void choice(String title, String key, String labels, String keys, String broadcast, Object... values) {
        String[] names = labels.split("[|]");
        String[] ids = keys.split("[|]");
        boolean direct = broadcast != null && available();
        host.row(title, label(key, names, ids, ""), () -> {
            if (!direct && !ready()) return;
            host.ui.choose(title, names, Arrays.asList(ids).indexOf(link.value(key)), i -> {
                if (link.connected()) link.change(key, ids[i]);
                else if (direct) direct(broadcast, values[i], names[i]);
                else pair();
            });
        });
    }

    private void direct(String key, Object value, String title) {
        Intent request = request();
        if (value instanceof Integer) request.putExtra(key, (int) value);
        else if (value instanceof Boolean) request.putExtra(key, (boolean) value);
        else request.putExtra(key, (String) value);
        send(request, title, null);
    }

    private Intent request() {
        return new Intent("app.orchard.tv.CONFIG").setComponent(CONFIG).addFlags(Intent.FLAG_INCLUDE_STOPPED_PACKAGES);
    }

    // HaloTV returns the previous wallpaper ID. A second, read-only request verifies the new one.
    private void send(Intent request, String title, String expected) {
        if (!available()) { host.tip("桌面设置不可用"); return; }
        try {
            host.sendOrderedBroadcast(request, null, new BroadcastReceiver() {
                @Override public void onReceive(Context context, Intent ignored) {
                    if (host.isFinishing() || host.isDestroyed()) return;
                    String result = getResultData();
                    if (expected == null) link.sync();
                    String wallpaper = request.getStringExtra(WALLPAPER);
                    if (result != null && wallpaper != null && result.startsWith("wallpaper_before=")) {
                        if (expected == null) send(request().putExtra(WALLPAPER, ""), title, wallpaper);
                        else host.tip(result.startsWith("wallpaper_before=" + expected + " ")
                                ? "已应用 · " + title : "壁纸未生效，请在 HaloTV 中检查");
                    } else if (result != null && wallpaper == null && result.startsWith("keep_adb=")) {
                        host.tip("HaloTV 已接收 · " + title);
                    } else host.tip("未收到 HaloTV 确认，请检查桌面版本");
                }
            }, null, Activity.RESULT_CANCELED, null, null);
        } catch (RuntimeException unavailable) { host.tip("无法连接 HaloTV"); }
    }
}
