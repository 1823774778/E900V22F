package com.e900v22f.suite;

import android.app.Activity;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.drawable.Drawable;
import android.location.LocationManager;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.provider.Settings;
import android.util.Log;
import android.view.KeyEvent;
import android.widget.Toast;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;

import static com.e900v22f.suite.SettingsUi.Page;

/** A single navigation stack for the remote, GenTV deep links and ordinary launcher entry. */
public final class SettingsActivity extends Activity {
    static final int BG = 0xFF10161F, WHITE = 0xFFF2F5FA, MIST = 0xFFABC0D5,
            CYAN = 0xFF78B9F0, AQUA = 0xFF89C8FF, AMBER = 0xFFFFD184, SIDE = 0xFF202D3C;
    private static final class Screen {
        final String title;
        final Runnable populate;
        int index;
        Screen(String title, Runnable populate) { this.title = title; this.populate = populate; }
    }
    private final ArrayDeque<Screen> stack = new ArrayDeque<>();
    private final List<SettingsUi.Row> rows = new ArrayList<>();
    SettingsUi ui;
    private Page page;
    private SettingsWifi wifi;
    private SettingsRemote remote;
    private SettingsApps apps;
    private SettingsDevice device;
    private boolean active;
    private Toast toast;

    @Override protected void onCreate(Bundle saved) {
        super.onCreate(saved);
        SystemRoutes.publish(this);
        ui = new SettingsUi(this);
        wifi = new SettingsWifi(this);
        remote = new SettingsRemote(this);
        apps = new SettingsApps(this);
        device = new SettingsDevice(this);
        route(getIntent());
    }

    @Override protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        ui.closeModal();
        setIntent(intent);
        route(intent);
    }

    private void route(Intent intent) {
        String action = intent == null ? null : intent.getAction();
        Page target = Page.HOME;
        if (Settings.ACTION_WIFI_SETTINGS.equals(action) || Settings.ACTION_WIRELESS_SETTINGS.equals(action)
                || SystemRoutes.ETHERNET.equals(action)) target = Page.NETWORK;
        else if (Settings.ACTION_BLUETOOTH_SETTINGS.equals(action)) target = Page.REMOTE;
        else if (Settings.ACTION_SOUND_SETTINGS.equals(action) || Settings.ACTION_DISPLAY_SETTINGS.equals(action)) target = Page.MEDIA;
        else if (Settings.ACTION_APPLICATION_SETTINGS.equals(action) || Settings.ACTION_MANAGE_APPLICATIONS_SETTINGS.equals(action)
                || Settings.ACTION_MANAGE_ALL_APPLICATIONS_SETTINGS.equals(action) || Settings.ACTION_APPLICATION_DETAILS_SETTINGS.equals(action)) target = Page.APPS;
        else if (Settings.ACTION_DEVICE_INFO_SETTINGS.equals(action)) target = Page.ABOUT;
        else if (Settings.ACTION_ACCESSIBILITY_SETTINGS.equals(action) || Settings.ACTION_LOCATION_SOURCE_SETTINGS.equals(action)
                || Settings.ACTION_DATE_SETTINGS.equals(action) || Settings.ACTION_INTERNAL_STORAGE_SETTINGS.equals(action)) target = Page.SYSTEM;
        select(target);
        if (UpdateDevice.ACTION.equals(action) && SystemRoutes.ota(this)) {
            select(Page.SYSTEM);
            launch(new Intent(this, UpdateActivity.class));
        } else if (Settings.ACTION_APPLICATION_DETAILS_SETTINGS.equals(action)) {
            Uri uri = intent.getData();
            String pkg = uri == null || !"package".equals(uri.getScheme()) ? null : uri.getSchemeSpecificPart();
            if (pkg != null && pkg.matches("[A-Za-z0-9_.]{1,255}")) appDetails(pkg);
        } else if (Settings.ACTION_HOME_SETTINGS.equals(action)) device.homes();
        else if (Settings.ACTION_MANAGE_ALL_APPLICATIONS_SETTINGS.equals(action)
                || Settings.ACTION_MANAGE_APPLICATIONS_SETTINGS.equals(action)) apps.show(false);
        else if (Settings.ACTION_ACCESSIBILITY_SETTINGS.equals(action)) device.accessibility();
        else if (Settings.ACTION_DATE_SETTINGS.equals(action)) device.date();
        else if (Settings.ACTION_BLUETOOTH_SETTINGS.equals(action) && SystemRoutes.bluetooth(this) != null) remote.pairing();
        else if (Settings.ACTION_INTERNAL_STORAGE_SETTINGS.equals(action)) device.storage();
        else if (Settings.ACTION_SOUND_SETTINGS.equals(action)) focus("媒体音量", "音频输出");
        else if (Settings.ACTION_LOCATION_SOURCE_SETTINGS.equals(action)) focus("位置信息");
        else if (Settings.ACTION_WIFI_SETTINGS.equals(action)) focus("Wi-Fi", "无线网络");
        else if (SystemRoutes.ETHERNET.equals(action)) focus("有线网络");
    }

    private void focus(String... labels) {
        for (String label : labels) for (int i = 0; i < rows.size(); i++) {
            if (rows.get(i).title.contains(label)) {
                ui.show(page, page.title, rows, i, true);
                return;
            }
        }
        ui.enter();
    }

    @Override protected void onResume() {
        super.onResume();
        active = true;
        wifi.resume();
        remote.resume();
        apps.resume();
        refresh();
    }

    @Override protected void onPause() {
        active = false;
        wifi.pause();
        remote.pause();
        super.onPause();
    }

    @Override protected void onDestroy() {
        apps.close();
        super.onDestroy();
    }

    @Override public void onRequestPermissionsResult(int code, String[] names, int[] grants) {
        super.onRequestPermissionsResult(code, names, grants);
        if (code == SettingsWifi.LOCATION) wifi.permissionResult();
        if (code == SettingsRemote.LOCATION) remote.permissionResult();
    }

    void select(Page next) {
        if (page == Page.REMOTE) remote.stopDiscovery();
        page = next;
        stack.clear();
        stack.push(new Screen(next.title, this::populate));
        show(0, false);
    }

    void push(String title, Runnable populate) {
        stack.peek().index = ui.index();
        stack.push(new Screen(title, populate));
        show(0, true);
    }

    private void show(int index, boolean focused) {
        rows.clear();
        Screen top = stack.peek();
        perform(top.populate);
        if (rows.isEmpty()) row("重新读取", "系统状态已变化，请重新读取", this::refresh);
        ui.show(page, top.title, rows, index, focused);
    }

    void refresh() {
        if (!isFinishing() && !isDestroyed() && !stack.isEmpty() && !ui.hasModal()) show(ui.index(), ui.inList());
    }

    void refresh(Page target) { if (active && page == target) refresh(); }
    void networkChanged() { refresh(Page.NETWORK); }
    void backToRail() {
        if (stack.size() > 1) {
            if (page == Page.REMOTE) remote.stopDiscovery();
            stack.pop();
            show(stack.peek().index, true);
        } else if (ui.inList()) ui.leave();
    }

    @Override public void onBackPressed() {
        if (ui.hasModal()) ui.closeModal();
        else if (stack.size() > 1 || ui.inList()) backToRail();
        else finish();
    }

    @Override public boolean dispatchKeyEvent(KeyEvent event) {
        if (ui != null && (RemoteKeys.foreground(this, event) || ui.dispatch(event))) return true;
        return super.dispatchKeyEvent(event);
    }

    private void populate() {
        switch (page) {
            case HOME: device.home(); break;
            case NETWORK:
                wifi.populate();
                if (getPackageManager().hasSystemFeature(PackageManager.FEATURE_ETHERNET) || SystemRoutes.fh(this, "ETHERNET") != null) {
                    routeRow("有线网络", "查看和配置以太网连接", SystemRoutes.fh(this, "ETHERNET"), new Intent(SystemRoutes.ETHERNET));
                }
                if (SystemRoutes.wifi(this)) {
                    routeRow("无线网络设置", "管理已保存的 Wi-Fi 网络", SystemRoutes.fh(this, "WIRELESS"), new Intent(Settings.ACTION_WIFI_SETTINGS));
                    routeRow("无线热点", "打开设备自带的热点设置", SystemRoutes.fh(this, "WIFI"));
                }
                routeRow("VPN", "管理虚拟专用网络", new Intent("android.settings.VPN_SETTINGS"));
                routeRow("网络共享", "管理热点与共享连接", new Intent("android.settings.TETHER_SETTINGS"));
                routeRow("网络检测", "使用设备自带的网络诊断工具", SystemRoutes.fh(this, "ONEKEYCHECK"));
                routeRow("网络测速", "打开设备自带的网络测速工具", SystemRoutes.fh(this, "SPEEDTEST"));
                row("刷新网络状态", "重新读取当前连接和地址", this::refresh);
                break;
            case REMOTE: remote.populate(); break;
            case MEDIA: device.media(); break;
            case APPS: apps.populate(); break;
            case SYSTEM: device.system(); break;
            case ABOUT: device.about(); break;
        }
    }

    void row(String title, String detail, Runnable action) { row(title, detail, false, action); }
    void row(String title, String detail, boolean warning, Runnable action) {
        rows.add(new SettingsUi.Row(title, detail, warning, null, action));
    }
    void iconRow(String title, String detail, Drawable icon, Runnable action) {
        rows.add(new SettingsUi.Row(title, detail, false, icon, action));
    }
    boolean routeRow(String title, String detail, Intent... routes) {
        for (Intent request : routes) {
            if (request == null) continue;
            Intent resolved = SystemRoutes.external(this, request);
            if (resolved == null) continue;
            row(title, detail, () -> launch(resolved));
            return true;
        }
        return false;
    }

    void perform(Runnable action) {
        try { action.run(); }
        catch (RuntimeException e) {
            Log.w("E900Settings", "Unavailable operation", e);
            tip("设备状态或权限已变化，请重新进入此页");
        }
    }
    void launch(Intent intent) {
        try { startActivity(intent); }
        catch (RuntimeException unavailable) { tip("此入口已不可用，请刷新后重试"); }
    }
    boolean external(Intent intent) {
        Intent resolved = SystemRoutes.external(this, intent);
        if (resolved == null) return false;
        try { startActivity(resolved); return true; }
        catch (RuntimeException unavailable) { return false; }
    }
    void appDetails(String pkg) { apps.details(pkg); }
    void tip(String message) {
        if (toast != null) toast.cancel();
        toast = Toast.makeText(this, message, Toast.LENGTH_SHORT);
        toast.show();
    }
    void info(String title, String message) { ui.message(title, message, null, null); }
    void confirm(String title, String message, String accept, Runnable action) { ui.message(title, message, accept, action); }
    int px(int n) { return ui.px(n); }
    String label(String pkg) {
        try { return getPackageManager().getApplicationLabel(getPackageManager().getApplicationInfo(pkg, 0)).toString(); }
        catch (PackageManager.NameNotFoundException | RuntimeException missing) { return pkg; }
    }
    String version(String pkg) {
        try { return getPackageManager().getPackageInfo(pkg, 0).versionName; }
        catch (PackageManager.NameNotFoundException | RuntimeException missing) { return ""; }
    }

    boolean locationAvailable() {
        return getSystemService(LocationManager.class) != null && (SystemRoutes.secure(this)
                || SystemRoutes.external(this, new Intent(Settings.ACTION_LOCATION_SOURCE_SETTINGS)) != null
                || getSystemService(LocationManager.class).isLocationEnabled());
    }

    void location(boolean enabled, Runnable after) {
        if (!SystemRoutes.secure(this)) {
            if (!external(new Intent(Settings.ACTION_LOCATION_SOURCE_SETTINGS))) tip("此设备未提供位置开关");
            return;
        }
        String label = enabled ? "开启" : "关闭";
        confirm(label + "位置信息", enabled ? "Android 9 扫描 Wi-Fi 和蓝牙设备时需要开启系统位置开关。已获授权的应用也能访问位置。"
                : "关闭后可能无法扫描附近的 Wi-Fi 和蓝牙设备。", label, () -> {
            int mode = enabled ? Settings.Secure.LOCATION_MODE_HIGH_ACCURACY : Settings.Secure.LOCATION_MODE_OFF;
            if (!Settings.Secure.putInt(getContentResolver(), Settings.Secure.LOCATION_MODE, mode)) {
                tip("系统未接受位置设置"); return;
            }
            getWindow().getDecorView().postDelayed(() -> {
                if (!active) return;
                if (getSystemService(LocationManager.class).isLocationEnabled() != enabled) tip("位置开关未切换，请检查系统限制");
                else if (after != null) perform(after);
                refresh();
            }, 500);
        });
    }
}
