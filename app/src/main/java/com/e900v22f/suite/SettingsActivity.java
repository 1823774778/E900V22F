package com.e900v22f.suite;

import android.app.Activity;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Bundle;
import android.provider.Settings;
import android.util.Log;
import android.view.KeyEvent;
import android.widget.ImageView;
import android.widget.Toast;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;

import static com.e900v22f.suite.SettingsUi.Page;

/** A single navigation stack for the remote, Android settings intents and the app icon. */
public final class SettingsActivity extends Activity {
    static final int BG = 0xFF0C1221, WHITE = 0xFFF7FAFF, MIST = 0xFFC2CCE4,
            CYAN = 0xFF9FE5F6, AQUA = 0xFFA0E8DB, AMBER = 0xFFFFC48C, SIDE = 0xFF202B45;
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
    final SettingsUpdates updates = new SettingsUpdates(this);
    private boolean active;
    private int locationRequest;
    private Toast toast;

    @Override protected void onCreate(Bundle saved) {
        super.onCreate(saved);
        ui = new SettingsUi(this);
        wifi = new SettingsWifi(this);
        remote = new SettingsRemote(this);
        apps = new SettingsApps(this);
        device = new SettingsDevice(this);
        if (saved != null && saved.containsKey("tile")) overview(Page.values()[saved.getInt("tile")]);
        else route(getIntent());
        getWindow().getDecorView().post(() -> {
            if (!isDestroyed() && !isFinishing()) SystemRoutes.publish(this);
        });
    }

    @Override protected void onSaveInstanceState(Bundle out) {
        super.onSaveInstanceState(out);
        if (page == null) out.putInt("tile", ui.tile().ordinal());
    }

    @Override protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        ui.closeModal();
        locationRequest++;
        setIntent(intent);
        route(intent);
    }

    private void route(Intent intent) {
        String action = intent == null ? null : intent.getAction();
        Page target = null;
        if (Settings.ACTION_WIFI_SETTINGS.equals(action) || Settings.ACTION_WIRELESS_SETTINGS.equals(action)
                || SystemRoutes.ETHERNET.equals(action)) target = Page.NETWORK;
        else if (Settings.ACTION_HOME_SETTINGS.equals(action) || SystemRoutes.DREAM.equals(action)
                || HaloSettings.ACTION.equals(action)) target = Page.HOME;
        else if (Settings.ACTION_BLUETOOTH_SETTINGS.equals(action)) target = Page.REMOTE;
        else if (Settings.ACTION_SOUND_SETTINGS.equals(action) || Settings.ACTION_DISPLAY_SETTINGS.equals(action)) target = Page.MEDIA;
        else if (Settings.ACTION_APPLICATION_SETTINGS.equals(action) || Settings.ACTION_MANAGE_APPLICATIONS_SETTINGS.equals(action)
                || Settings.ACTION_MANAGE_ALL_APPLICATIONS_SETTINGS.equals(action) || Settings.ACTION_APPLICATION_DETAILS_SETTINGS.equals(action)) target = Page.APPS;
        else if (Settings.ACTION_DEVICE_INFO_SETTINGS.equals(action)) target = Page.ABOUT;
        else if (Settings.ACTION_ACCESSIBILITY_SETTINGS.equals(action) || Settings.ACTION_LOCATION_SOURCE_SETTINGS.equals(action)
                || Settings.ACTION_DATE_SETTINGS.equals(action) || Settings.ACTION_INTERNAL_STORAGE_SETTINGS.equals(action)) target = Page.SYSTEM;
        if (target == null) { overview(ui.tile()); return; }
        select(target);
        if (Settings.ACTION_APPLICATION_DETAILS_SETTINGS.equals(action)) {
            Uri uri = intent.getData();
            String pkg = uri == null || !"package".equals(uri.getScheme()) ? null : uri.getSchemeSpecificPart();
            if (pkg != null && pkg.matches("[A-Za-z0-9_.]{1,255}")) appDetails(pkg);
        } else if (Settings.ACTION_HOME_SETTINGS.equals(action)) device.homes();
        else if (SystemRoutes.DREAM.equals(action)) device.openDreams();
        else if (HaloSettings.ACTION.equals(action)) new HaloSettings(this).open();
        else if (Settings.ACTION_MANAGE_ALL_APPLICATIONS_SETTINGS.equals(action)
                || Settings.ACTION_MANAGE_APPLICATIONS_SETTINGS.equals(action)) apps.show(false);
        else if (Settings.ACTION_ACCESSIBILITY_SETTINGS.equals(action)) device.accessibility();
        else if (Settings.ACTION_DATE_SETTINGS.equals(action)) device.date();
        else if (Settings.ACTION_BLUETOOTH_SETTINGS.equals(action) && SystemRoutes.bluetooth(this) != null) remote.pairing();
        else if (Settings.ACTION_INTERNAL_STORAGE_SETTINGS.equals(action)) device.storage();
        else if (Settings.ACTION_DISPLAY_SETTINGS.equals(action)) focus("当前显示模式", "分辨率设置");
        else if (Settings.ACTION_SOUND_SETTINGS.equals(action)) focus("媒体音量", "音频输出");
        else if (Settings.ACTION_LOCATION_SOURCE_SETTINGS.equals(action)) focus("位置信息");
        else if (Settings.ACTION_WIFI_SETTINGS.equals(action)) focus("Wi-Fi", "无线网络");
        else if (SystemRoutes.ETHERNET.equals(action)) focus("有线网络");
    }

    void focus(String... labels) {
        for (String label : labels) for (int i = 0; i < rows.size(); i++) {
            if (rows.get(i).title.contains(label)) {
                ui.show(page, page.title, rows, i);
                return;
            }
        }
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
        updates.cancel();
        locationRequest++;
        wifi.pause();
        remote.pause();
        super.onPause();
    }

    @Override protected void onDestroy() {
        ui.close();
        apps.close();
        super.onDestroy();
    }

    @Override public void onRequestPermissionsResult(int code, String[] names, int[] grants) {
        super.onRequestPermissionsResult(code, names, grants);
        if (code == SettingsWifi.LOCATION) wifi.permissionResult();
        if (code == SettingsRemote.LOCATION) remote.permissionResult();
    }

    private void overview(Page tile) {
        updates.cancel();
        if (page == Page.REMOTE) remote.stopDiscovery();
        locationRequest++;
        page = null;
        stack.clear();
        rows.clear();
        ui.overview(tile);
    }

    void select(Page next) {
        updates.cancel();
        if (page == Page.REMOTE) remote.stopDiscovery();
        locationRequest++;
        page = next;
        stack.clear();
        stack.push(new Screen(next.title, this::populate));
        show(0);
    }

    void push(String title, Runnable populate) {
        stack.peek().index = ui.index();
        stack.push(new Screen(title, populate));
        show(0);
    }

    private void show(int index) {
        rows.clear();
        Screen top = stack.peek();
        perform(top.populate);
        if (rows.isEmpty()) row("重新读取", "系统状态已变化，请重新读取", this::refresh);
        ui.show(page, top.title, rows, index);
    }

    void refresh() {
        if (isFinishing() || isDestroyed() || ui.hasModal()) return;
        if (page == null) ui.refreshOverview();
        else if (!stack.isEmpty()) show(ui.index());
    }

    void refresh(Page target) {
        if (active && (page == target || (page == null && (target == Page.NETWORK || target == Page.REMOTE)))) refresh();
    }
    boolean showing(Page target) { return active && page == target && !isFinishing() && !ui.hasModal(); }
    void locationPermissionPage() {
        Intent page = SystemRoutes.permissionPage(this);
        if (page != null) launch(page);
        else info("位置权限未授予", "此系统没有可用的权限管理页。请让设备管理员为“系统设置”恢复位置权限，再重新扫描。");
    }
    void networkChanged() { refresh(Page.NETWORK); }
    void backOneLevel() {
        updates.cancel();
        locationRequest++;
        if (stack.size() > 1) {
            if (page == Page.REMOTE) remote.stopDiscovery();
            stack.pop();
            show(stack.peek().index);
        } else if (page != null) overview(page);
    }

    @Override public void onBackPressed() {
        if (ui.hasModal()) ui.closeModal();
        else if (page != null) backOneLevel();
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
            case VOICE: remote.voice(); break;
            case APPS: apps.populate(); break;
            case SYSTEM: device.system(); break;
            case ABOUT: device.about(); break;
        }
    }

    void row(String title, String detail, Runnable action) { row(title, detail, false, action); }
    void row(String title, String detail, boolean warning, Runnable action) {
        rows.add(new SettingsUi.Row(title, detail, warning, null, null, -1, action));
    }
    void iconRow(String title, String detail, String pkg, Runnable action) {
        rows.add(new SettingsUi.Row(title, detail, false, pkg, null, -1, action));
    }
    void toggle(String title, String detail, boolean checked, Runnable action) {
        rows.add(new SettingsUi.Row(title, detail, false, null, checked, -1, action));
    }
    void meter(String title, String detail, long used, long total, Runnable action) {
        float fraction = total <= 0 ? -1 : Math.max(0, Math.min(1f, (float) used / total));
        rows.add(new SettingsUi.Row(title, detail, false, null, null, fraction, action));
    }
    void bindIcon(ImageView view, String pkg) { apps.bindIcon(view, pkg); }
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

    void checkLocation(boolean enabled, Runnable after, boolean accepted, int attempt) {
        int request = ++locationRequest;
        getWindow().getDecorView().postDelayed(() -> {
            if (!active || request != locationRequest) return;
            if (LocationAccess.scanEnabled(this) == enabled) {
                refresh();
                if (after != null) perform(after);
                else tip(enabled ? "已开启位置信息" : "已关闭位置信息");
            } else if (attempt < 3) checkLocation(enabled, after, accepted, attempt + 1);
            else {
                refresh();
                info("位置开关未切换", accepted ? "系统回读的扫描开关没有变化，请检查设备策略或稍后重试。"
                        : "系统拒绝了位置设置，请检查当前用户的系统权限和设备限制。");
            }
        }, 150L << attempt);
    }
}
