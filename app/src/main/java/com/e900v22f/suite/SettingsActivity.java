package com.e900v22f.suite;

import android.app.Activity;
import android.app.AlertDialog;
import android.app.ActivityManager;
import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothDevice;
import android.content.ComponentName;
import android.content.Intent;
import android.content.pm.ActivityInfo;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Typeface;
import android.media.AudioManager;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Environment;
import android.os.StatFs;
import android.os.SystemClock;
import android.provider.Settings;
import android.text.TextUtils;
import android.text.format.Formatter;
import android.util.TypedValue;
import android.view.Display;
import android.view.Gravity;
import android.view.InputDevice;
import android.view.KeyEvent;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.TextView;
import android.widget.Toast;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.TreeMap;

/** A two-pane TV settings surface. Focus, not selection, owns the solid highlight. */
public class SettingsActivity extends Activity {
    static final int BG = 0xFF0B1929, SIDE = 0xFF122B42, WHITE = 0xFFF1F7FC,
            MIST = 0xFFA7C1D6, AQUA = 0xFF66E1D0, AMBER = 0xFFFFD184;
    private static final int NETWORK = 0, INPUT = 1, AV = 2, HOME = 3, APPS = 4, DEVICE = 5;
    private static final String[] CATEGORIES = {"网络连接", "蓝牙与遥控", "显示与声音", "桌面与语音", "应用与存储", "设备与更新"};
    private static final String[] TITLES = {"网络连接", "蓝牙与遥控器", "显示与声音", "桌面与语音助手", "应用与存储空间", "设备信息与系统更新"};
    private static final int MUSIC = AudioManager.STREAM_MUSIC;
    private static final String SKY = "com.skyworthdigital.settings";
    private static final String GEN = "com.gentv.tv";
    private final List<View> tabs = new ArrayList<>(), rows = new ArrayList<>();
    private LinearLayout list;
    private ScrollView scroll;
    private TextView heading;
    private int section = -1, lastRow;
    private float unit;
    private SettingsWifi network;
    private AudioManager audio;
    private boolean resumed;

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        getWindow().setStatusBarColor(BG);
        getWindow().setNavigationBarColor(BG);
        audio = getSystemService(AudioManager.class);
        setVolumeControlStream(MUSIC);
        network = new SettingsWifi(this);
        int width = getResources().getDisplayMetrics().widthPixels;
        int height = getResources().getDisplayMetrics().heightPixels;
        unit = Math.min(width / 960f, height / 540f);
        build();
        int initial = state == null ? route(getIntent()) : state.getInt("page");
        showPage(initial);
        tabs.get(initial).requestFocus();
        if (state != null && state.containsKey("row")) enterList(state.getInt("row"));
    }

    private int route(Intent intent) {
        String a = intent.getAction();
        if (Settings.ACTION_WIFI_SETTINGS.equals(a)) return NETWORK;
        if (Settings.ACTION_BLUETOOTH_SETTINGS.equals(a)) return INPUT;
        if (Settings.ACTION_HOME_SETTINGS.equals(a)) return HOME;
        if (Settings.ACTION_SOUND_SETTINGS.equals(a) || Settings.ACTION_DISPLAY_SETTINGS.equals(a)) return AV;
        if (Settings.ACTION_APPLICATION_SETTINGS.equals(a) || Settings.ACTION_MANAGE_APPLICATIONS_SETTINGS.equals(a)) return APPS;
        if (Settings.ACTION_DEVICE_INFO_SETTINGS.equals(a)) return DEVICE;
        return NETWORK;
    }

    @Override protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        int target = route(intent);
        showPage(target);
        tabs.get(target).requestFocus();
    }

    @Override protected void onSaveInstanceState(Bundle state) {
        super.onSaveInstanceState(state);
        state.putInt("page", section);
        if (list.hasFocus()) state.putInt("row", lastRow);
    }

    @Override protected void onResume() {
        super.onResume();
        resumed = true;
        network.resume();
        refresh();
    }

    @Override protected void onPause() {
        resumed = false;
        network.pause();
        super.onPause();
    }

    @Override public void onRequestPermissionsResult(int code, String[] names, int[] grants) {
        super.onRequestPermissionsResult(code, names, grants);
        if (code == SettingsWifi.LOCATION) network.permissionResult();
    }

    int px(float size) { return Math.max(1, Math.round(unit * size)); }

    private TextView text(String s, int size, int color, boolean bold) {
        TextView t = new TextView(this);
        t.setText(s);
        t.setTextColor(color);
        t.setTextSize(TypedValue.COMPLEX_UNIT_PX, px(size));
        t.setTypeface(Typeface.create(bold ? "sans-serif-medium" : "sans-serif", Typeface.NORMAL));
        t.setGravity(Gravity.CENTER_VERTICAL);
        t.setIncludeFontPadding(false);
        return t;
    }

    private LinearLayout column() {
        LinearLayout l = new LinearLayout(this);
        l.setOrientation(LinearLayout.VERTICAL);
        return l;
    }

    private void build() {
        LinearLayout root = new LinearLayout(this);
        root.setBackgroundColor(BG);
        LinearLayout rail = column();
        rail.setBackgroundColor(SIDE);
        rail.setPadding(px(24), px(23), px(16), px(18));
        root.addView(rail, px(246), -1);
        TextView brand = text("系统设置", 26, WHITE, true);
        brand.setPadding(px(14), 0, 0, 0);
        rail.addView(brand, -1, px(51));
        LinearLayout menu = column();
        menu.setGravity(Gravity.CENTER_VERTICAL);
        rail.addView(menu, new LinearLayout.LayoutParams(-1, 0, 1));
        for (int i = 0; i < CATEGORIES.length; i++) {
            final int index = i;
            LinearLayout tab = new LinearLayout(this);
            tab.setGravity(Gravity.CENTER_VERTICAL);
            tab.setPadding(px(14), 0, px(8), 0);
            tab.addView(new Symbol(i), px(24), px(24));
            TextView label = text(CATEGORIES[i], 19, WHITE, false);
            label.setPadding(px(15), 0, 0, 0);
            tab.addView(label, -1, -2);
            tab.setFocusable(true);
            tab.setOnFocusChangeListener((v, focused) -> {
                if (focused && index != section) showPage(index);
                paintTabs();
            });
            tab.setOnClickListener(v -> { if (index != section) showPage(index); enterList(lastRow); });
            tabs.add(tab);
            menu.addView(tab, -1, px(54));
        }
        TextView model = text("E900V22F", 15, MIST, true);
        model.setPadding(px(14), 0, 0, 0);
        rail.addView(model, -1, px(30));
        LinearLayout right = column();
        right.setPadding(px(34), px(23), px(34), px(17));
        root.addView(right, new LinearLayout.LayoutParams(0, -1, 1));
        heading = text("", 28, WHITE, true);
        heading.setPadding(px(14), 0, 0, 0);
        right.addView(heading, -1, px(65));
        scroll = new ScrollView(this);
        scroll.setFocusable(false);
        scroll.setSmoothScrollingEnabled(false);
        scroll.setVerticalScrollBarEnabled(true);
        list = column();
        list.setPadding(0, 0, px(8), px(6));
        scroll.addView(list);
        right.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1));
        TextView hint = text("↑ ↓  选择      →  进入      确认  操作      ← / 返回  回到分类", 15, MIST, false);
        hint.setPadding(px(14), px(7), 0, 0);
        right.addView(hint, -1, px(39));
        // Select the requested page ourselves after inflation, including deep links.
        root.setFocusableInTouchMode(true);
        root.requestFocus();
        setContentView(root);
        root.setFocusable(false);
    }

    private void paintTabs() {
        for (int i = 0; i < tabs.size(); i++) {
            LinearLayout tab = (LinearLayout) tabs.get(i);
            int ink = tab.isFocused() ? BG : i == section ? AQUA : WHITE;
            tab.setBackgroundColor(tab.isFocused() ? AQUA : SIDE);
            ((Symbol) tab.getChildAt(0)).tint(ink);
            ((TextView) tab.getChildAt(1)).setTextColor(ink);
        }
    }

    private void showPage(int which) {
        boolean changed = section != which;
        boolean restore = !changed && list.hasFocus();
        int index = changed ? 0 : lastRow;
        section = which;
        heading.setText(TITLES[which]);
        // Removing a focused row can otherwise make Android transfer focus to tab zero.
        if (restore) tabs.get(section).requestFocus();
        list.removeAllViews();
        rows.clear();
        if (changed) scroll.scrollTo(0, 0);
        switch (which) {
            case NETWORK: network.populate(); break;
            case INPUT: accessories(); break;
            case AV: displayAndSound(); break;
            case HOME: launcher(); break;
            case APPS: apps(); break;
            case DEVICE: device(); break;
        }
        lastRow = Math.min(index, Math.max(0, rows.size() - 1));
        if (restore) enterList(lastRow);
        paintTabs();
    }

    void networkChanged() { if (resumed && section == NETWORK) refresh(); }
    private void refresh() { if (section >= 0) showPage(section); }

    private void enterList(int index) {
        if (rows.isEmpty()) return;
        View row = rows.get(Math.max(0, Math.min(index, rows.size() - 1)));
        row.requestFocus();
    }

    @Override public boolean dispatchKeyEvent(KeyEvent event) {
        int code = event.getKeyCode();
        if (event.getAction() != KeyEvent.ACTION_DOWN) return super.dispatchKeyEvent(event);
        boolean inList = list.hasFocus();
        if (code == KeyEvent.KEYCODE_DPAD_LEFT || code == KeyEvent.KEYCODE_DPAD_RIGHT) {
            if (code == KeyEvent.KEYCODE_DPAD_LEFT) tabs.get(section).requestFocus();
            else if (!inList) enterList(lastRow);
            return true;
        }
        if (code == KeyEvent.KEYCODE_DPAD_UP || code == KeyEvent.KEYCODE_DPAD_DOWN) {
            int delta = code == KeyEvent.KEYCODE_DPAD_UP ? -1 : 1;
            if (inList) enterList(lastRow + delta);
            else tabs.get(Math.max(0, Math.min(section + delta, tabs.size() - 1))).requestFocus();
            return true;
        }
        return super.dispatchKeyEvent(event);
    }

    @Override public void onBackPressed() {
        if (list.hasFocus()) tabs.get(section).requestFocus();
        else super.onBackPressed();
    }

    void row(String label, String detail, Runnable action) { row(label, detail, false, action); }
    void row(String label, String detail, boolean warning, Runnable action) {
        int index = rows.size();
        LinearLayout r = new LinearLayout(this);
        r.setPadding(px(15), px(10), px(15), px(10));
        r.setGravity(Gravity.CENTER_VERTICAL);
        r.setMinimumHeight(px(66));
        LinearLayout body = column();
        TextView name = text(label, 19, WHITE, true);
        name.setSingleLine();
        name.setEllipsize(TextUtils.TruncateAt.END);
        body.addView(name, -1, -2);
        TextView sub = text(detail, 15, warning ? AMBER : MIST, false);
        sub.setMaxLines(2);
        sub.setEllipsize(TextUtils.TruncateAt.END);
        sub.setPadding(0, px(3), 0, 0);
        body.addView(sub, -1, -2);
        r.addView(body, new LinearLayout.LayoutParams(0, -2, 1));
        TextView mark = text(action == null ? "" : "›", 26, MIST, false);
        mark.setGravity(Gravity.CENTER);
        r.addView(mark, px(25), -2);
        r.setFocusable(true);
        r.setOnFocusChangeListener((v, focused) -> {
            if (focused) lastRow = index;
            v.setBackgroundColor(focused ? AQUA : BG);
            name.setTextColor(focused ? BG : WHITE);
            sub.setTextColor(focused ? SIDE : warning ? AMBER : MIST);
            mark.setTextColor(focused ? BG : MIST);
        });
        r.setOnClickListener(v -> {
            lastRow = index;
            if (action == null) info(label, detail);
            else action.run();
        });
        rows.add(r);
        list.addView(r, -1, -2);
        View line = new View(this);
        line.setBackgroundColor(0x253E8BA5);
        list.addView(line, -1, px(1));
    }

    void info(String title, String body) {
        new AlertDialog.Builder(this).setTitle(title).setMessage(body).setPositiveButton("知道了", null).show();
    }

    void tip(String message) { Toast.makeText(this, message, Toast.LENGTH_LONG).show(); }

    private boolean launch(Intent intent) {
        try { startActivity(intent); return true; }
        catch (RuntimeException e) { return false; }
    }

    /** Restrict implicit settings requests to another exported, preinstalled handler. */
    boolean external(Intent intent) {
        PackageManager pm = getPackageManager();
        for (ResolveInfo result : pm.queryIntentActivities(intent, PackageManager.MATCH_DEFAULT_ONLY)) {
            ActivityInfo a = result.activityInfo;
            if (a == null || !a.exported || getPackageName().equals(a.packageName)) continue;
            if ((a.applicationInfo.flags & (ApplicationInfo.FLAG_SYSTEM | ApplicationInfo.FLAG_UPDATED_SYSTEM_APP)) == 0) continue;
            if (launch(new Intent(intent).setClassName(a.packageName, a.name))) return true;
        }
        return false;
    }

    void appDetails(String pkg) {
        if (!external(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:" + pkg))))
            tip("此系统没有可用的应用详情页");
    }

    private void accessories() {
        BluetoothAdapter bt = BluetoothAdapter.getDefaultAdapter();
        String state = "未发现蓝牙适配器";
        List<String> paired = new ArrayList<>();
        if (bt != null) {
            try {
                state = bt.isEnabled() ? "已开启" : "已关闭";
                Set<BluetoothDevice> devices = bt.getBondedDevices();
                if (devices != null) for (BluetoothDevice device : devices) {
                    String name = device.getName();
                    paired.add(TextUtils.isEmpty(name) ? "未命名设备" : name);
                }
            } catch (SecurityException e) { state = "无权读取配对信息"; }
        }
        row("蓝牙配对", state + "  ·  打开系统设置，选择蓝牙或遥控器", () -> {
            if (!external(new Intent(Settings.ACTION_BLUETOOTH_SETTINGS)) &&
                    !external(new Intent(Settings.ACTION_SETTINGS).setPackage(SKY)))
                tip("未找到可用的系统蓝牙设置，请检查厂商设置组件");
        });
        row("已配对设备", paired.isEmpty() ? "暂无可显示的配对记录" : TextUtils.join("、", paired), null);
        row("遥控器按键测试", "检查本页能收到的键值，按返回结束", this::testKeys);
        ArrayList<String> devices = new ArrayList<>();
        for (int id : InputDevice.getDeviceIds()) {
            InputDevice d = InputDevice.getDevice(id);
            if (d != null && !d.isVirtual()) devices.add(d.getName());
        }
        row("输入设备", devices.isEmpty() ? "未检测到实体输入设备" : TextUtils.join("、", devices), null);
        row("刷新设备列表", "重新读取蓝牙和输入设备", this::refresh);
    }

    private void testKeys() {
        AlertDialog d = new AlertDialog.Builder(this).setTitle("按键测试")
                .setMessage("请按方向键或确认键。系统可能会拦截主页、语音等按键。\n按返回结束测试。")
                .setNegativeButton("结束测试", null).create();
        d.setOnKeyListener((dialog, code, e) -> {
            if (code == KeyEvent.KEYCODE_BACK) return false;
            if (e.getAction() == KeyEvent.ACTION_DOWN) {
                InputDevice device = e.getDevice();
                d.setMessage(KeyEvent.keyCodeToString(code) + "\n键值  " + code + "      扫描码  " + e.getScanCode()
                        + "\n设备  " + (device == null ? "未知" : device.getName()) + "\n按返回结束测试");
            }
            return true;
        });
        d.show();
    }

    private interface SaveLevel { boolean save(int value); }
    private void level(String label, int minimum, int maximum, int current, SaveLevel save) {
        LinearLayout content = column();
        content.setPadding(px(20), px(12), px(20), px(12));
        TextView number = text("", 20, WHITE, true);
        content.addView(number, -1, -2);
        SeekBar bar = new SeekBar(this);
        bar.setMax(maximum);
        bar.setMin(minimum);
        bar.setKeyProgressIncrement(Math.max(1, maximum / 40));
        bar.setProgress(current);
        number.setText(current + " / " + maximum);
        bar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar view, int progress, boolean user) { number.setText(progress + " / " + maximum); }
            @Override public void onStartTrackingTouch(SeekBar view) {}
            @Override public void onStopTrackingTouch(SeekBar view) {}
        });
        content.addView(bar, -1, px(54));
        AlertDialog dialog = new AlertDialog.Builder(this).setTitle(label + "  ·  左右调整")
                .setView(content).setNegativeButton("取消", null).setPositiveButton("应用", (d, w) -> {
                    try { if (!save.save(bar.getProgress())) tip("系统未接受更改，请检查权限或设备支持情况"); }
                    catch (RuntimeException e) { tip("无法调整，请检查系统权限"); }
                    refresh();
                }).show();
        bar.setOnClickListener(v -> dialog.getButton(AlertDialog.BUTTON_POSITIVE).performClick());
        bar.requestFocus();
    }

    private void displayAndSound() {
        if (audio != null) {
            int volume = audio.getStreamVolume(MUSIC), maximum = audio.getStreamMaxVolume(MUSIC);
            boolean muted = audio.isStreamMute(MUSIC) || volume == 0;
            row("媒体音量", audio.isVolumeFixed() ? "固定音量，请使用电视遥控器" : volume + " / " + maximum, () -> {
                if (audio.isVolumeFixed()) { tip("请使用电视遥控器调整音量"); return; }
                level("媒体音量", audio.getStreamMinVolume(MUSIC), maximum, volume, value -> {
                    audio.setStreamVolume(MUSIC, value, 0);
                    return audio.getStreamVolume(MUSIC) == value;
                });
            });
            row(muted ? "取消静音" : "静音", muted ? "媒体已静音" : "仅调整媒体声音", () -> {
                try {
                    audio.adjustStreamVolume(MUSIC, muted ? AudioManager.ADJUST_UNMUTE : AudioManager.ADJUST_MUTE, 0);
                    if (muted && audio.getStreamVolume(MUSIC) == 0) audio.setStreamVolume(MUSIC, Math.max(1, maximum / 4), 0);
                    if (audio.isStreamMute(MUSIC) == muted) tip("设备未切换静音状态");
                } catch (RuntimeException e) { tip("设备不允许更改静音状态"); }
                refresh();
            });
        }
        int value = Settings.System.getInt(getContentResolver(), Settings.System.SCREEN_BRIGHTNESS, 180);
        row("屏幕亮度", value + " / 255  ·  HDMI 外接电视可能需单独调整", () -> {
            if (!Settings.System.canWrite(this)) {
                if (!external(new Intent(Settings.ACTION_MANAGE_WRITE_SETTINGS, Uri.parse("package:" + getPackageName()))))
                    tip("需要允许修改系统设置");
                return;
            }
            level("手动亮度", 1, 255, Math.max(1, value), v ->
                    Settings.System.putInt(getContentResolver(), Settings.System.SCREEN_BRIGHTNESS_MODE, Settings.System.SCREEN_BRIGHTNESS_MODE_MANUAL)
                    && Settings.System.putInt(getContentResolver(), Settings.System.SCREEN_BRIGHTNESS, v));
        });
        Display.Mode mode = getWindowManager().getDefaultDisplay().getMode();
        row("当前显示模式", String.format(Locale.ROOT, "%d × %d  ·  %.2f Hz", mode.getPhysicalWidth(), mode.getPhysicalHeight(), mode.getRefreshRate()), null);
    }

    @Override public boolean onKeyUp(int code, KeyEvent e) {
        boolean handled = super.onKeyUp(code, e);
        if (section == AV && (code == KeyEvent.KEYCODE_VOLUME_UP || code == KeyEvent.KEYCODE_VOLUME_DOWN || code == KeyEvent.KEYCODE_VOLUME_MUTE)) refresh();
        return handled;
    }

    private boolean voiceEnabled() {
        String entries = Settings.Secure.getString(getContentResolver(), Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES);
        if (entries == null || Settings.Secure.getInt(getContentResolver(), Settings.Secure.ACCESSIBILITY_ENABLED, 0) == 0) return false;
        ComponentName service = ComponentName.unflattenFromString(BootReceiver.VOICE_COMPONENT);
        for (String entry : entries.split(":")) if (service.equals(ComponentName.unflattenFromString(entry))) return true;
        return false;
    }

    private String resolvedHome() {
        ComponentName home = new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME).resolveActivity(getPackageManager());
        return home == null ? "未发现桌面" : "android".equals(home.getPackageName()) ? "系统尚未选定默认桌面" : home.flattenToShortString();
    }

    private void launcher() {
        row("打开 GenTV 桌面", version(GEN), () -> {
            if (!launch(new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME).setClassName(GEN, GEN + ".MainActivity"))) tip("GenTV 未安装或无法启动");
        });
        row("本机应用", "无需进入桌面，直接选择已安装的应用", this::showApps);
        row("备用桌面", "打开 Mbox，不改变默认桌面", () -> {
            if (!launch(new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)
                    .setClassName("com.droidlogic.mboxlauncher", "com.droidlogic.mboxlauncher.Launcher")))
                tip("Mbox 无法启动，请使用本机应用入口");
        });
        row("默认桌面", resolvedHome(), null);
        row("离线语音助手", "使用遥控器语音键或搜索键唤起", () -> {
            if (!launch(new Intent(this, VoiceAssistantActivity.class))) tip("暂时无法打开语音助手");
        });
        boolean enabled = voiceEnabled();
        row("重新启用语音按键", enabled ? "已启用按键捕获" : "尚未启用按键捕获", !enabled, () -> {
            BootReceiver.enableVoiceService(this);
            tip(voiceEnabled() ? "按键捕获已启用" : "启用失败，请检查无障碍服务权限");
            refresh();
        });
    }

    private String version(String pkg) {
        try { return "版本  " + getPackageManager().getPackageInfo(pkg, 0).versionName; }
        catch (PackageManager.NameNotFoundException e) { return "未安装"; }
    }

    private String size(long bytes) { return Formatter.formatShortFileSize(this, bytes); }

    private void apps() {
        StatFs disk = new StatFs(Environment.getDataDirectory().getAbsolutePath());
        row("内部存储", "可用 " + size(disk.getAvailableBytes()) + "  /  共 " + size(disk.getTotalBytes()), null);
        ActivityManager.MemoryInfo memory = new ActivityManager.MemoryInfo();
        getSystemService(ActivityManager.class).getMemoryInfo(memory);
        row("运行内存", "可用 " + size(memory.availMem) + "  /  共 " + size(memory.totalMem), null);
        row("已安装的应用", "查看可启动应用、版本和应用详情", this::showApps);
        row("刷新使用情况", "重新读取存储空间和运行内存", this::refresh);
    }

    private void showApps() {
        PackageManager pm = getPackageManager();
        TreeMap<String, ResolveInfo> entries = new TreeMap<>();
        for (String category : new String[]{Intent.CATEGORY_LEANBACK_LAUNCHER, Intent.CATEGORY_LAUNCHER}) {
            for (ResolveInfo app : pm.queryIntentActivities(new Intent(Intent.ACTION_MAIN).addCategory(category), 0)) {
                String pkg = app.activityInfo.packageName;
                if (app.activityInfo.exported && !pkg.equals(getPackageName())) entries.putIfAbsent(pkg, app);
            }
        }
        List<ResolveInfo> all = new ArrayList<>(entries.values());
        if (all.isEmpty()) { tip("未发现其他可启动的应用"); return; }
        String[] labels = new String[all.size()];
        for (int i = 0; i < all.size(); i++) labels[i] = all.get(i).loadLabel(pm).toString();
        new AlertDialog.Builder(this).setTitle("可启动的应用").setItems(labels, (d, i) -> {
            ActivityInfo a = all.get(i).activityInfo;
            new AlertDialog.Builder(this).setTitle(labels[i]).setMessage(version(a.packageName) + "\n" + a.packageName)
                    .setNegativeButton("取消", null).setNeutralButton("应用详情", (dialog, w) -> appDetails(a.packageName))
                    .setPositiveButton("打开", (dialog, w) -> {
                        Intent start = pm.getLeanbackLaunchIntentForPackage(a.packageName);
                        if (start == null) start = pm.getLaunchIntentForPackage(a.packageName);
                        if (start == null || !launch(start)) tip("无法启动此应用");
                    }).show();
        }).show();
    }

    private void device() {
        row("系统更新", "选择本地 recovery OTA，核对 SHA-256 后按说明手动进入 Recovery（不会联网或自动安装）", () -> {
            if (!launch(new Intent(this, UpdateActivity.class))) tip("更新功能暂不可用");
        });
        row("启动诊断", "当前 HOME  ·  " + resolvedHome(), () -> info("启动诊断",
                "设备  " + Build.DEVICE + "\n主板  " + Build.BOARD + "\n默认桌面  " + resolvedHome()
                + "\nGenTV  " + version(GEN) + "\nMbox  " + version("com.droidlogic.mboxlauncher")
                + "\n按键服务  " + (voiceEnabled() ? "已启用" : "未启用") + "\n\n系统指纹\n" + Build.FINGERPRINT));
        row("启动链记录", "保留最近 24 个本机启动/按键里程碑", () -> info("启动链记录", BootTrace.read(this)));
        row("设备型号", Build.MANUFACTURER + "  " + Build.MODEL + "  ·  " + Build.DEVICE + "  ·  " + Build.BOARD, null);
        row("Android 版本", Build.VERSION.RELEASE + "  ·  API " + Build.VERSION.SDK_INT, null);
        row("系统固件", Build.DISPLAY, null);
        row("安全补丁", Build.VERSION.SECURITY_PATCH, null);
        row("设置与语音套件", version(getPackageName()), null);
        long mins = SystemClock.elapsedRealtime() / 60000L;
        row("本次运行时间", mins / 60 + " 小时 " + mins % 60 + " 分钟", null);
    }

    /** Consistent line icons without relying on optional glyphs in the vendor font. */
    private final class Symbol extends View {
        private final int kind;
        private final Paint ink = new Paint(Paint.ANTI_ALIAS_FLAG);
        Symbol(int kind) {
            super(SettingsActivity.this);
            this.kind = kind;
            ink.setStyle(Paint.Style.STROKE);
            ink.setStrokeCap(Paint.Cap.ROUND);
            ink.setStrokeJoin(Paint.Join.ROUND);
            ink.setStrokeWidth(1.8f);
        }
        void tint(int color) { ink.setColor(color); invalidate(); }
        @Override protected void onDraw(Canvas c) {
            c.scale(getWidth() / 24f, getHeight() / 24f);
            switch (kind) {
                case NETWORK:
                    for (int radius : new int[]{5, 10, 15}) c.drawArc(12-radius, 20-radius, 12+radius, 20+radius, 228, 84, false, ink);
                    c.drawPoint(12, 20, ink); break;
                case INPUT:
                    c.drawLines(new float[]{5,6,18,16, 18,16,11,22, 11,22,11,2, 11,2,18,8, 18,8,5,18}, ink); break;
                case AV:
                    c.drawRoundRect(2,4,22,17,2,2,ink); c.drawLine(8,21,16,21,ink); break;
                case HOME:
                    c.drawLines(new float[]{2,11,12,3, 12,3,22,11, 5,9,5,21, 5,21,19,21, 19,21,19,9, 12,21,12,15}, ink); break;
                case APPS:
                    for (int x : new int[]{3,14}) for (int y : new int[]{3,14}) c.drawRoundRect(x,y,x+7,y+7,1,1,ink); break;
                case DEVICE:
                    c.drawCircle(12,12,9,ink); c.drawPoint(12,8,ink); c.drawLine(12,12,12,17,ink); break;
            }
        }
    }
}
