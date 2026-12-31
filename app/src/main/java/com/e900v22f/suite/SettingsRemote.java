package com.e900v22f.suite;

import android.Manifest;
import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothDevice;
import android.bluetooth.le.BluetoothLeScanner;
import android.bluetooth.le.ScanCallback;
import android.bluetooth.le.ScanResult;
import android.content.BroadcastReceiver;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.PackageManager;
import android.os.Handler;
import android.os.UserManager;
import android.provider.Settings;
import android.text.TextUtils;
import android.view.InputDevice;
import android.view.KeyEvent;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static com.e900v22f.suite.SettingsUi.Page.REMOTE;

/** User-initiated discovery. Neither discovery nor seeing a device authorizes pairing. */
@SuppressWarnings("deprecation")
final class SettingsRemote {
    static final int LOCATION = 12;
    private final SettingsActivity host;
    private final Handler handler = new Handler();
    private final Map<String, BluetoothDevice> found = new LinkedHashMap<>();
    private final ComponentName service;
    private boolean registered, classic, scanning, pendingScan, denied;
    private BluetoothLeScanner scanner;
    private String status = "靠近盒子，同时长按菜单和返回键 3 秒以上";
    private SettingsUi.Modal inspector;
    private final Runnable repaint = () -> refresh();
    private final Runnable timeout = () -> {
        stopDiscovery();
        status = found.isEmpty() ? "未发现新设备，确认遥控器进入配对状态后重试" : "选择下方的设备进行配对";
        refresh();
    };
    private final ScanCallback ble = new ScanCallback() {
        @Override public void onScanResult(int type, ScanResult result) {
            if (scanning && result != null) add(result.getDevice());
        }
        @Override public void onScanFailed(int error) {
            scanner = null;
            if (scanning && !classic) {
                stopDiscovery();
                status = "蓝牙扫描未启动，请重新开启蓝牙后再试";
                refresh();
            }
        }
    };
    private final BroadcastReceiver changes = new BroadcastReceiver() {
        @Override public void onReceive(Context context, Intent intent) {
            String action = intent.getAction();
            if (BluetoothDevice.ACTION_FOUND.equals(action)) {
                if (scanning) add(intent.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE));
                return;
            }
            if (BluetoothDevice.ACTION_BOND_STATE_CHANGED.equals(action)) {
                int state = intent.getIntExtra(BluetoothDevice.EXTRA_BOND_STATE, BluetoothDevice.ERROR);
                BluetoothDevice item = intent.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE);
                if (state == BluetoothDevice.BOND_BONDED && item != null) {
                    found.remove(item.getAddress());
                    status = "已配对  " + name(item);
                } else if (state == BluetoothDevice.BOND_NONE) status = "配对已结束，按确定重新搜索";
                else if (state == BluetoothDevice.BOND_BONDING) status = "正在配对，请留意系统提示";
            }
            if (BluetoothAdapter.ACTION_STATE_CHANGED.equals(action)
                    && intent.getIntExtra(BluetoothAdapter.EXTRA_STATE, -1) == BluetoothAdapter.STATE_OFF) {
                stopDiscovery(); found.clear();
            }
            refresh();
        }
    };

    SettingsRemote(SettingsActivity host) {
        this.host = host;
        service = new ComponentName(host, VoiceKeyService.class);
    }

    private void refresh() { host.refresh(REMOTE); }
    void resume() {
        if (SystemRoutes.bluetooth(host) != null && !registered) {
            IntentFilter f = new IntentFilter(BluetoothAdapter.ACTION_STATE_CHANGED);
            f.addAction(BluetoothDevice.ACTION_FOUND);
            f.addAction(BluetoothDevice.ACTION_BOND_STATE_CHANGED);
            try { host.registerReceiver(changes, f); registered = true; }
            catch (RuntimeException ignored) { }
        }
        if (pendingScan) { pendingScan = false; handler.post(this::resumeScan); }
    }

    void pause() {
        if (inspector != null) inspector.dismiss();
        stopDiscovery();
        if (registered) host.unregisterReceiver(changes);
        registered = false;
        handler.removeCallbacksAndMessages(null);
    }

    private void add(BluetoothDevice item) {
        if (item == null || found.size() >= 48) return;
        try {
            if (item.getBondState() != BluetoothDevice.BOND_NONE || found.containsKey(item.getAddress())) return;
            // Ignore anonymous LE beacons. A named peripheral or classic HID can be identified by the user.
            if (TextUtils.isEmpty(item.getName()) && item.getType() == BluetoothDevice.DEVICE_TYPE_LE
                    && (item.getBluetoothClass() == null || item.getBluetoothClass().getMajorDeviceClass() != android.bluetooth.BluetoothClass.Device.Major.PERIPHERAL)) return;
            found.put(item.getAddress(), item);
            handler.removeCallbacks(repaint);
            handler.postDelayed(repaint, 180);
        } catch (RuntimeException ignored) { }
    }

    void populate() {
        BluetoothAdapter adapter = SystemRoutes.bluetooth(host);
        if (adapter != null) host.row("蓝牙与配对", adapter.isEnabled() ? "蓝牙已开启  ·  管理遥控器和配件" : "蓝牙已关闭", this::pairing);
        else if (host.getPackageManager().hasSystemFeature(PackageManager.FEATURE_BLUETOOTH))
            host.routeRow("蓝牙与配对", "管理系统蓝牙设备", new Intent(Settings.ACTION_BLUETOOTH_SETTINGS));
        serviceRow();
        boolean enabled = AccessibilityAccess.enabled(host, service);
        host.row("按键测试", "查看键值、扫描码和输入设备，按返回结束", () -> inspect(false));
        boolean bound = !RemoteKeys.custom(host).isEmpty();
        String learn = bound ? "已保存自定义按键，按确定重新学习" : RemoteKeys.cmccDevice() != null
                ? "已识别移动语音遥控器，点按麦克风键即可说话" : "可绑定遥控器的专用按键";
        host.row("学习语音键", enabled || RemoteKeys.connected ? learn : "可在此绑定，启用遥控按键服务后可全局唤醒", () -> inspect(true));
        if (bound) host.row("清除自定义按键", "保留固件内置的语音键映射", () -> host.confirm("清除自定义按键", "仅移除本机学习的语音按键。", "清除", () -> {
            RemoteKeys.bind(host, ""); refresh();
        }));
        List<String> inputs = new ArrayList<>();
        for (int id : InputDevice.getDeviceIds()) {
            InputDevice d = InputDevice.getDevice(id);
            if (d != null && !d.isVirtual()) inputs.add(d.getName() + String.format(java.util.Locale.ROOT,
                    "  ·  %04x:%04x", d.getVendorId(), d.getProductId()));
        }
        if (!inputs.isEmpty()) host.row("输入设备", inputs.size() + " 个设备", () -> host.info("输入设备", TextUtils.join("\n", inputs)));
    }

    void voice() {
        host.row("打开语音助手", "问天气、听新闻、学知识或控制盒子", () -> {
            if (!RemoteKeys.launch(host, false)) host.tip("请解锁盒子后重试");
        });
        host.row("语音听写", "中文、英文字母和数字，可分段追加和复制", () ->
                host.launch(new Intent(host, VoiceAssistantActivity.class).putExtra("dictate", true)));
        host.row("常用说法", "知识问答、设备控制和听写示例", () -> host.info("常用说法",
                "快捷问答\n“几点了”  “十二乘以三等于多少”  “明天星期几”\n\n知识与生活\n“为什么会有彩虹”  “讲一个成语”  “背一首古诗”  “明天几点日出”\n\n联网问答\n“今天天气怎么样”  “明天南宁会下雨吗”  “最近的新闻是什么”\n\n系统设置（需确认）\n“打开屏保”  “关闭按键音”  “使用二十四小时制”\n\n控制盒子\n“打开声音设置”  “音量调到三十”  “返回桌面”\n\n打开应用\n“打开 HaloTV”  “打开电视桌面”  “打开桌面设置”\n\n语音听写\n选择混合模式，先说中文，再逐个念出字母和数字。也可以分段追加，确认后复制文字。"));
        host.row("遥控器语音键", "检查按键服务或学习自定义按键", () -> {
            host.select(REMOTE);
            host.focus(RemoteKeys.connected ? "学习语音键" : "遥控按键服务");
        });
        host.row("音频输入", VoiceCapture.summary(host), () -> host.info("音频输入", VoiceCapture.details(host)));
    }

    private void toggleService(boolean enabled) {
        String action = enabled ? "关闭" : "启用";
        host.confirm(action + "遥控按键服务", enabled ? "关闭后将停止全局语音按键捕获和自定义按键处理。"
                : "允许本机按键服务接收遥控按键。按语音键时会打开助手并尝试一次收音，首次使用需要允许麦克风权限。", action, () -> {
            if (AccessibilityAccess.set(host, service, !enabled)) BootReceiver.keysConfigured(host);
            else host.tip("系统未接受按键服务设置");
            refresh();
            handler.postDelayed(repaint, 800);
        });
    }

    void pairing() {
        host.push("蓝牙与配对", () -> {
            BluetoothAdapter adapter = SystemRoutes.bluetooth(host);
            if (adapter == null) { host.row("蓝牙已断开", "返回上一级", host::backOneLevel); return; }
            UserManager users = host.getSystemService(UserManager.class);
            boolean canEdit = users == null || (!users.hasUserRestriction(UserManager.DISALLOW_CONFIG_BLUETOOTH)
                    && !users.hasUserRestriction(UserManager.DISALLOW_BLUETOOTH));
            int state = adapter.getState();
            boolean enabled = state == BluetoothAdapter.STATE_ON;
            if (canEdit && (enabled || state == BluetoothAdapter.STATE_OFF)) {
                host.toggle("蓝牙", enabled ? "已开启  ·  关闭会断开已连接的遥控器和配件" : "已关闭  ·  开启后可以搜索附近的设备", enabled, () -> {
                    if (enabled) host.confirm("关闭蓝牙", "当前遥控器可能断开。请确认有红外遥控器或键盘可用。", "关闭", () -> {
                        stopDiscovery(); if (!adapter.disable()) host.tip("系统未关闭蓝牙");
                    });
                    else if (!adapter.enable()) host.tip("系统未开启蓝牙");
                });
            } else host.row("蓝牙", enabled ? "已开启" : state == BluetoothAdapter.STATE_OFF ? "已关闭" : "正在切换", null);
            if (enabled) {
                if (canEdit && registered)
                    host.row(scanning ? "停止搜索" : "搜索蓝牙设备", status, () -> {
                        if (scanning) { stopDiscovery(); status = "搜索已停止"; refresh(); } else scan();
                    });
                if (canEdit) for (BluetoothDevice item : found.values()) {
                    if (item.getBondState() == BluetoothDevice.BOND_NONE)
                        host.row(name(item), "可配对  ·  " + suffix(item), () -> pair(item));
                }
                Set<BluetoothDevice> devices = adapter.getBondedDevices();
                if (devices != null) for (BluetoothDevice item : devices) host.row(name(item), "已配对  ·  " + suffix(item), null);
            }
            host.routeRow("系统蓝牙设置", "使用设备自带的蓝牙管理页面", new Intent(Settings.ACTION_BLUETOOTH_SETTINGS));
        });
    }

    private String name(BluetoothDevice item) { return TextUtils.isEmpty(item.getName()) ? "蓝牙设备" : item.getName(); }
    private String suffix(BluetoothDevice item) { String a = item.getAddress(); return a.substring(Math.max(0, a.length() - 8)); }
    void permissionResult() {
        denied = !SystemRoutes.has(host, Manifest.permission.ACCESS_FINE_LOCATION);
        if (denied) { host.tip("搜索蓝牙设备需要位置权限"); return; }
        if (registered) resumeScan(); else pendingScan = true;
    }

    private void resumeScan() {
        if (host.showing(SettingsUi.Page.REMOTE)) host.perform(this::scan);
    }

    private void scan() {
        BluetoothAdapter adapter = SystemRoutes.bluetooth(host);
        if (adapter == null || !adapter.isEnabled() || !registered) return;
        if (!SystemRoutes.has(host, Manifest.permission.ACCESS_FINE_LOCATION)) {
            if (denied && !host.shouldShowRequestPermissionRationale(Manifest.permission.ACCESS_FINE_LOCATION)) {
                host.locationPermissionPage();
            } else host.requestPermissions(new String[]{Manifest.permission.ACCESS_FINE_LOCATION}, LOCATION);
            return;
        }
        if (!LocationAccess.scanEnabled(host)) { LocationAccess.change(host, true, this::scan); return; }
        stopDiscovery();
        found.clear();
        try { classic = !adapter.isDiscovering() && adapter.startDiscovery(); } catch (RuntimeException ignored) { }
        try {
            scanner = adapter.getBluetoothLeScanner();
            if (scanner != null) scanner.startScan(ble);
        } catch (RuntimeException failure) { scanner = null; }
        scanning = classic || scanner != null;
        status = scanning ? "正在搜索，保持遥控器靠近盒子" : "暂时无法开始搜索，请检查蓝牙状态";
        if (scanning) handler.postDelayed(timeout, 18000);
        refresh();
    }

    void stopDiscovery() {
        handler.removeCallbacks(timeout);
        if (scanning) status = "靠近盒子，同时长按菜单和返回键 3 秒以上";
        scanning = false;
        try { if (scanner != null) scanner.stopScan(ble); } catch (RuntimeException ignored) { }
        scanner = null;
        try {
            BluetoothAdapter adapter = SystemRoutes.bluetooth(host);
            if (classic && adapter != null && adapter.isDiscovering()) adapter.cancelDiscovery();
        } catch (RuntimeException ignored) { }
        classic = false;
    }

    private void pair(BluetoothDevice item) {
        host.confirm("配对蓝牙设备", "确认这是你的设备。\n" + name(item) + "  ·  " + suffix(item), "配对", () -> {
            stopDiscovery();
            if (item.getBondState() == BluetoothDevice.BOND_NONE && !item.createBond()) host.tip("系统未开始配对");
            refresh();
        });
    }

    private android.content.SharedPreferences buttons() {
        return host.getSharedPreferences("remote", Context.MODE_PRIVATE);
    }

    private void serviceRow() {
        boolean enabled = AccessibilityAccess.enabled(host, service);
        String state = RemoteKeys.connected ? "已连接  ·  全局快捷键可用" : enabled ? "已启用，正在等待系统连接" : "未启用";
        if (SystemRoutes.secure(host)) host.row("遥控按键服务", state, !RemoteKeys.connected, () -> toggleService(enabled));
        else host.routeRow("遥控按键服务", state, new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS));
    }

    void shortcuts() {
        String tv = RemoteKeys.shortcutTarget(host, "TV");
        host.row("TV 键",host.label(tv),()-> choose("TV","TV 键"));
        host.row("学习应用快捷键","按一次要绑定的实体按键",()-> inspect(true,true));
        host.row("测试启动 TV 应用", host.label(tv), () -> RemoteKeys.startShortcut(host, tv));
        serviceRow();
        host.row("按键测试", "查看键值、扫描码和输入设备，按返回结束", () -> inspect(false));
        if (buttons().contains(RemoteKeys.SHORTCUT+"TV")) host.row("恢复 TV 键默认应用","HTV",()->{
            buttons().edit().remove(RemoteKeys.SHORTCUT+"TV").apply();host.refresh();
        });
        for (String key : new java.util.TreeSet<>(buttons().getAll().keySet())) {
            if (!key.startsWith(RemoteKeys.SHORTCUT) || key.equals(RemoteKeys.SHORTCUT+"TV")) continue;
            String id=key.substring(RemoteKeys.SHORTCUT.length());
            String title=buttons().getString("key-label/"+id,"专用按键");
            host.row(title,host.label(RemoteKeys.shortcutTarget(host, id))+"  ·  更改或解除",()->choose(id,title));
        }
    }

    private void choose(String id,String title) {
        String key=RemoteKeys.SHORTCUT+id;
        host.push(title,()->{
            if (buttons().contains(key)) host.row("解除绑定", "TV".equals(id) ? "TV 键将恢复默认直播应用" : "取消此按键的应用快捷方式",()->{
                buttons().edit().remove(key).remove("key-label/"+id).apply();host.backOneLevel();
            });
            java.util.TreeMap<String,String> choices=new java.util.TreeMap<>();
            for(String cat:new String[]{Intent.CATEGORY_LEANBACK_LAUNCHER,Intent.CATEGORY_LAUNCHER})
                for(android.content.pm.ResolveInfo r:host.getPackageManager().queryIntentActivities(new Intent(Intent.ACTION_MAIN).addCategory(cat),0)){
                    if(!SystemRoutes.allowed(host,r.activityInfo))continue;
                    String pkg=r.activityInfo.packageName;
                    choices.putIfAbsent(pkg,r.loadLabel(host.getPackageManager()).toString());
                }
            choices.forEach((pkg,name)->host.iconRow(name,pkg,pkg,()->host.confirm("绑定应用",title+"  →  "+name,"绑定",()->{
                buttons().edit().putString(key,pkg).putString("key-label/"+id,title).apply();
                host.backOneLevel();host.tip("已绑定 "+name);
            })));
        });
    }

    private void inspect(boolean learn) { inspect(learn,false); }
    private void inspect(boolean learn, boolean app) {
        LinearLayout panel = host.ui.box(true);
        SettingsUi.Modal dialog = host.ui.dialog(app ? "学习应用快捷键" : learn ? "学习语音键" : "按键测试", panel);
        inspector = dialog;
        TextView text = host.ui.description(app ? "请点按遥控器的专用键。方向、音量、语音和电源键保留。按返回退出。" : learn ? "按一次遥控器上的麦克风键。方向、确定、返回和音量等常用按键不能绑定。\n按返回退出。"
                : "请按遥控器上的按键，按返回结束测试。\n若没有读到语音键，请先检查蓝牙配对。");
        panel.addView(text, -1, host.px(155));
        text.setFocusable(true);
        text.setFocusableInTouchMode(true);
        Runnable timeout = () -> text.setText("尚未收到按键。请按方向键对照。\n若只有 TV 键无响应，请检查遥控器配对或改用其他专用键。\n按返回退出。");
        text.postDelayed(timeout, 6000);
        RemoteKeys.inspector = event -> {
            text.removeCallbacks(timeout);
            int key = event.getKeyCode();
            InputDevice d = event.getDevice();
            String desc = KeyEvent.keyCodeToString(key) + "  ·  " + key
                    + (event.getAction() == KeyEvent.ACTION_UP ? "  ·  松开" : "  ·  按下") + "\n扫描码  " + event.getScanCode()
                    + "\n输入设备  " + (d == null ? "未知" : d.getName());
            if (app) {
                if (!RemoteKeys.assignable(host,event)) { text.setText(desc+"\n这个按键已保留");return; }
                String id = RemoteKeys.shortcutId(host, event);
                dialog.dismiss();
                host.tip(desc);
                String name = RemoteKeys.tv(event) ? "TV" : KeyEvent.keyCodeToString(key).replace("KEYCODE_", "");
                choose(id, name + "  ·  键值 " + key + "  ·  扫描码 " + event.getScanCode());
                return;
            }
            if (!learn || !RemoteKeys.canLearn(event) || buttons().contains(RemoteKeys.SHORTCUT+RemoteKeys.signature(event))) {
                text.setText(desc + (learn ? "\n此键不能绑定，请尝试专用按键" : "\n按返回结束测试"));
                return;
            }
            String signature = RemoteKeys.signature(event);
            dialog.dismiss();
            String note = RemoteKeys.connected ? "点按一次开始收音，无需长按。" : "绑定后请启用遥控按键服务，才能全局唤醒。";
            host.confirm("使用此键唤醒语音助手", desc + "\n" + note, "绑定", () -> {
                RemoteKeys.bind(host, signature);
                host.tip(RemoteKeys.connected ? "语音键已绑定，点按一次即可说话" : "已绑定，请检查遥控按键服务");
                refresh();
            });
        };
        dialog.setOnKeyListener((dlg, key, event) -> {
            if (key == KeyEvent.KEYCODE_BACK || key == KeyEvent.KEYCODE_ESCAPE) return false;
            if (event.getAction() == KeyEvent.ACTION_DOWN && !event.isCanceled() && event.getRepeatCount() == 0 && RemoteKeys.inspector != null)
                RemoteKeys.inspector.accept(event);
            return true;
        });
        dialog.setOnDismissListener(() -> {
            text.removeCallbacks(timeout);
            if (inspector == dialog) { inspector = null; RemoteKeys.inspector = null; }
        });
        host.ui.open(dialog);
        text.requestFocus();
    }
}
