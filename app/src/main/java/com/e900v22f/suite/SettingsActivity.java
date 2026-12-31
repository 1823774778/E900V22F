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
import static com.e900v22f.suite.SettingsUi.Zone;

/** A single navigation stack for the remote, Android settings intents and the app icon. */
public final class SettingsActivity extends Activity {
    static final int BG = 0xFF141419, WHITE = 0xFFF7FAFF, MIST = 0xFFDEE2EB,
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
    private int tab;
    private final int[] sections = new int[Page.values().length];
    private final int[][] cursors = new int[Page.values().length][];
    HaloSettings halo;
    private SettingsWifi wifi;
    private SettingsRemote remote;
    private SettingsApps apps;
    private SettingsDevice device;
    final SettingsUpdates updates = new SettingsUpdates(this);
    private boolean active, deferredRefresh;
    private int locationRequest;
    private Toast toast;

    @Override protected void onCreate(Bundle saved) {
        super.onCreate(saved);
        for (Page item : Page.values()) cursors[item.ordinal()] = new int[item.tabs.length];
        halo = new HaloSettings(this);
        ui = new SettingsUi(this);
        wifi = new SettingsWifi(this);
        remote = new SettingsRemote(this);
        apps = new SettingsApps(this);
        device = new SettingsDevice(this);
        if (saved != null && saved.containsKey("tile")) {
            Page restored = Page.values()[saved.getInt("tile")];
            int section = saved.getInt("section");
            cursors[restored.ordinal()][section] = saved.getInt("cursor");
            open(restored, section, Zone.values()[saved.getInt("zone")]);
            if (ui.zone() == Zone.LIST) show(saved.getInt("cursor"), Zone.LIST);
        }
        else route(getIntent());
        getWindow().getDecorView().post(() -> {
            if (!isDestroyed() && !isFinishing()) SystemRoutes.publish(this);
        });
    }

    @Override protected void onSaveInstanceState(Bundle out) {
        super.onSaveInstanceState(out);
        if (stack.size() == 1) {
            out.putInt("tile", page.ordinal());
            out.putInt("section", tab);
            out.putInt("cursor", ui.index());
            out.putInt("zone", ui.zone().ordinal());
        }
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
        if (target == null) { open(Page.NETWORK, 0, Zone.SIDEBAR); return; }
        if (Settings.ACTION_DATE_SETTINGS.equals(action)) open(Page.CLOCK, 2, Zone.LIST);
        else if (SystemRoutes.DREAM.equals(action)) open(Page.HOME, 1, Zone.LIST);
        else if (Settings.ACTION_HOME_SETTINGS.equals(action)) open(Page.HOME, 2, Zone.LIST);
        else select(target);
        if (Settings.ACTION_APPLICATION_DETAILS_SETTINGS.equals(action)) {
            Uri uri = intent.getData();
            String pkg = uri == null || !"package".equals(uri.getScheme()) ? null : uri.getSchemeSpecificPart();
            if (pkg != null && pkg.matches("[A-Za-z0-9_.]{1,255}")) appDetails(pkg);
        } else if (Settings.ACTION_HOME_SETTINGS.equals(action)) device.homes();
        else if (SystemRoutes.DREAM.equals(action)) device.openDreams();
        else if (Settings.ACTION_MANAGE_ALL_APPLICATIONS_SETTINGS.equals(action)
                || Settings.ACTION_MANAGE_APPLICATIONS_SETTINGS.equals(action)) apps.show(false);
        else if (Settings.ACTION_ACCESSIBILITY_SETTINGS.equals(action)) device.accessibility();
        else if (Settings.ACTION_BLUETOOTH_SETTINGS.equals(action) && SystemRoutes.bluetooth(this) != null) remote.pairing();
        else if (Settings.ACTION_INTERNAL_STORAGE_SETTINGS.equals(action)) focus("内部存储");
        else if (Settings.ACTION_DISPLAY_SETTINGS.equals(action)) focus("当前显示模式", "分辨率设置");
        else if (Settings.ACTION_SOUND_SETTINGS.equals(action)) focus("媒体音量", "音频输出");
        else if (Settings.ACTION_LOCATION_SOURCE_SETTINGS.equals(action)) focus("位置信息");
        else if (Settings.ACTION_WIFI_SETTINGS.equals(action)) focus("Wi-Fi", "无线网络");
        else if (SystemRoutes.ETHERNET.equals(action)) focus("有线网络");
    }

    void focus(String... labels) {
        for (String label : labels) for (int i = 0; i < rows.size(); i++) {
            if (rows.get(i).title.contains(label)) {
                ui.show(page, tab, stack.peek().title, stack.size() > 1, rows, i, Zone.LIST);
                return;
            }
        }
    }

    @Override public void onWindowFocusChanged(boolean focused) {
        super.onWindowFocusChanged(focused);
        if (focused && ui != null) ui.immersive();
    }

    @Override protected void onResume() {
        super.onResume();
        active = true;
        wifi.resume();
        remote.resume();
        apps.resume();
        halo.resume();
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
        halo.close();
        super.onDestroy();
    }

    @Override public void onRequestPermissionsResult(int code, String[] names, int[] grants) {
        super.onRequestPermissionsResult(code, names, grants);
        if (code == SettingsWifi.LOCATION) wifi.permissionResult();
        if (code == SettingsRemote.LOCATION) remote.permissionResult();
    }

    void browse(Page next) {
        open(next, sections[next.ordinal()], Zone.SIDEBAR);
    }

    void select(Page next) { open(next, 0, Zone.LIST); }

    void section(int index) { open(page, index, Zone.TABS); }

    private void open(Page next, int section, Zone focus) {
        if (page != null && !stack.isEmpty()) {
            cursors[page.ordinal()][tab] = stack.size() == 1 ? ui.index() : stack.getLast().index;
        }
        updates.cancel();
        if (page == Page.REMOTE) remote.stopDiscovery();
        locationRequest++;
        page = next;
        tab = section;
        sections[next.ordinal()] = section;
        stack.clear();
        stack.push(new Screen(next.title, this::populate));
        show(focus == Zone.LIST ? 0 : cursors[next.ordinal()][section], focus);
    }

    void push(String title, Runnable populate) {
        stack.peek().index = ui.index();
        stack.push(new Screen(title, populate));
        show(0, Zone.LIST);
    }

    private void show(int index, Zone focus) {
        rows.clear();
        Screen top = stack.peek();
        perform(top.populate);
        if (rows.isEmpty()) row("重新读取", "系统状态已变化，请重新读取", this::refresh);
        ui.show(page, tab, top.title, stack.size() > 1, rows, index, focus);
    }

    void applyDeferredRefresh() {
        if (deferredRefresh) refresh();
    }

    void refresh() {
        if (isFinishing() || isDestroyed()) return;
        if (ui.hasModal()) { deferredRefresh = true; return; }
        deferredRefresh = false;
        if (!stack.isEmpty()) show(ui.index(), ui.zone());
    }

    void refresh(Page target) {
        if (active && page == target) refresh();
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
            show(stack.peek().index, Zone.LIST);
        } else if (ui.zone() == Zone.SIDEBAR) finish();
        else ui.focus(Zone.SIDEBAR);
    }

    @Override public void onBackPressed() {
        if (ui.hasModal()) ui.closeModal();
        else backOneLevel();
    }

    @Override public boolean dispatchKeyEvent(KeyEvent event) {
        if (ui != null && (RemoteKeys.foreground(this, event) || ui.dispatch(event))) return true;
        return super.dispatchKeyEvent(event);
    }

    private void populate() {
        switch (page) {
            case NETWORK:
                if (tab == 0) {
                    wifi.populate();
                    if (getPackageManager().hasSystemFeature(PackageManager.FEATURE_ETHERNET) || SystemRoutes.fh(this, "ETHERNET") != null)
                        routeRow("有线网络", "查看和配置以太网连接", SystemRoutes.fh(this, "ETHERNET"), new Intent(SystemRoutes.ETHERNET));
                    if (SystemRoutes.wifi(this))
                        routeRow("无线网络设置", "管理已保存的 Wi-Fi 网络", SystemRoutes.fh(this, "WIRELESS"), new Intent(Settings.ACTION_WIFI_SETTINGS));
                    routeRow("网络检测", "使用设备自带的网络诊断工具", SystemRoutes.fh(this, "ONEKEYCHECK"));
                    routeRow("网络测速", "打开设备自带的网络测速工具", SystemRoutes.fh(this, "SPEEDTEST"));
                    row("刷新网络状态", "重新读取当前连接和地址", this::refresh);
                } else {
                    if (SystemRoutes.wifi(this)) routeRow("无线热点", "管理热点", SystemRoutes.fh(this, "WIFI"));
                    routeRow("网络共享", "管理热点与共享连接", new Intent("android.settings.TETHER_SETTINGS"));
                    routeRow("VPN", "管理虚拟专用网络", new Intent("android.settings.VPN_SETTINGS"));
                    halo.connection();
                }
                break;
            case HOME:
                if (tab == 0) halo.appearance();
                else if (tab == 1) {
                    halo.wallpaper();
                    device.savers();
                } else device.home();
                break;
            case APPS:
                if (tab == 0) apps.populate();
                else if (tab == 1) halo.layout();
                else halo.dock();
                break;
            case CLOCK:
                if (tab == 0) halo.clock();
                else if (tab == 1) halo.weather();
                else device.date();
                break;
            case MEDIA:
                if (tab == 0) device.media();
                else halo.effects();
                break;
            case REMOTE:
                if (tab == 0) remote.populate();
                else remote.shortcuts();
                break;
            case VOICE:
                if (tab == 0) remote.voice();
                else new VoiceOptions(this).show(this);
                break;
            case FAMILY:
                if (tab == 0) halo.profile();
                else if (tab == 1) halo.family();
                else halo.connection();
                break;
            case SYSTEM:
                if (tab == 0) device.system();
                else if (tab == 1) device.input();
                else device.power();
                break;
            case ABOUT:
                if (tab == 0) device.about();
                else device.support();
                break;
        }
    }

    void shortcuts(SettingsUi.Shortcuts shortcuts) {
        SettingsUi.Row row = new SettingsUi.Row("桌面快捷栏", "选择最多三项。方向键移动，确定添加或移除。", false, null, null, -1, null);
        row.shortcuts = shortcuts;
        rows.add(row);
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
