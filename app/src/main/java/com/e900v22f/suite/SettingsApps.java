package com.e900v22f.suite;

import android.Manifest;
import android.app.usage.StorageStats;
import android.app.usage.StorageStatsManager;
import android.content.ComponentName;
import android.content.Intent;
import android.content.pm.ActivityInfo;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.content.pm.PermissionInfo;
import android.content.pm.ResolveInfo;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.drawable.Drawable;
import android.util.LruCache;
import android.widget.ImageView;
import android.net.Uri;
import android.os.Process;
import android.os.UserManager;
import android.os.storage.StorageManager;
import android.provider.Settings;
import android.text.format.Formatter;

import java.text.Collator;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** Installed packages, including headless system apps. Package and icon I/O stays off the UI thread. */
final class SettingsApps {
    private final SettingsActivity host;
    private final PackageManager pm;
    private final ExecutorService io = Executors.newSingleThreadExecutor();
    // Cache only small, display-sized thumbnails. A long list must not retain an APK's original drawables.
    private final LruCache<String, Bitmap> icons = new LruCache<>(24);
    private List<Entry> installed;
    private boolean loading, requested;
    private int generation;
    private static final class Entry {
        final String pkg, title;
        final boolean system, enabled;
        Entry(ApplicationInfo app, PackageManager pm) {
            pkg = app.packageName;
            system = SystemRoutes.system(app);
            enabled = app.enabled;
            title = app.loadLabel(pm).toString();
        }
    }

    SettingsApps(SettingsActivity host) { this.host = host; pm = host.getPackageManager(); }
    void resume() {
        if (requested && !loading) {
            if (host.showing(SettingsUi.Page.APPS)) load();
            else installed = null;
        }
    }
    void close() { generation++; io.shutdownNow(); icons.evictAll(); }

    private static final class Request { volatile boolean cancelled; }
    void bindIcon(ImageView view, String pkg) {
        Object old = view.getTag();
        if (old instanceof Request) ((Request) old).cancelled = true;
        view.setTag(null);
        view.setImageDrawable(null);
        if (pkg == null || io.isShutdown()) return;
        Bitmap cached = icons.get(pkg);
        if (cached != null) { view.setImageBitmap(cached); return; }
        Request request = new Request();
        view.setTag(request);
        int size = Math.min(host.px(36), 144);
        int token = generation;
        io.execute(() -> {
            if (request.cancelled) return;
            try {
                Drawable icon = pm.getApplicationIcon(pkg);
                if (request.cancelled || Thread.currentThread().isInterrupted()) return;
                Bitmap bitmap = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888);
                icon.setBounds(0, 0, size, size);
                icon.draw(new Canvas(bitmap));
                host.runOnUiThread(() -> {
                    if (token != generation || io.isShutdown()) return;
                    icons.put(pkg, bitmap);
                    if (view.getTag() == request) view.setImageBitmap(bitmap);
                });
            } catch (PackageManager.NameNotFoundException | RuntimeException unavailable) {
                // Package disappeared or its resources are invalid. The label and action still work.
            }
        });
    }

    void populate() {
        if (installed == null) load();
        int user = 0;
        if (installed != null) for (Entry entry : installed) if (!entry.system) user++;
        host.row("全部应用", installed == null ? "读取安装列表…" : "共 " + installed.size() + " 个应用，包含系统组件", () -> show(false));
        if (user > 0) host.row("用户安装的应用", user + " 个应用", () -> show(true));
        if (SystemRoutes.available(host, BootReceiver.HALOTV)) {
            String halo = BootReceiver.HALOTV.getPackageName();
            host.iconRow("HaloTV", "应用详情与权限  ·  " + host.version(halo), halo, () -> details(halo));
        }
        host.row("设置与语音助手", "查看麦克风和位置等权限状态", () -> details(host.getPackageName()));
        host.routeRow("系统应用管理", "使用设备自带的应用管理工具", new Intent(Settings.ACTION_MANAGE_APPLICATIONS_SETTINGS), new Intent(Settings.ACTION_APPLICATION_SETTINGS));
        host.routeRow("管理存储空间", "使用设备自带的空间管理工具", SystemRoutes.fh(host, "SPACEMANAGER"), new Intent(Settings.ACTION_INTERNAL_STORAGE_SETTINGS));
        host.routeRow("应用权限管理", "按权限查看系统授权", new Intent("android.intent.action.MANAGE_PERMISSIONS"));
        host.routeRow("默认应用", "管理系统默认打开方式", new Intent(Settings.ACTION_MANAGE_DEFAULT_APPS_SETTINGS));
        host.row("刷新应用列表", "重新检测已安装、停用及卸载的应用", this::load);
    }

    private void load() {
        requested = true;
        if (loading || io.isShutdown()) return;
        loading = true;
        icons.evictAll();
        int token = ++generation;
        io.execute(() -> {
            List<Entry> result = new ArrayList<>();
            try {
                for (ApplicationInfo info : pm.getInstalledApplications(PackageManager.MATCH_DISABLED_COMPONENTS)) {
                    if (Thread.currentThread().isInterrupted()) return;
                    if ((info.flags & ApplicationInfo.FLAG_INSTALLED) == 0) continue;
                    try { result.add(new Entry(info, pm)); } catch (RuntimeException removed) { /* Package changed. */ }
                }
                Collator collator = Collator.getInstance(Locale.CHINA);
                result.sort((a, b) -> {
                    if (a.system != b.system) return a.system ? 1 : -1;
                    int byLabel = collator.compare(a.title, b.title);
                    return byLabel == 0 ? a.pkg.compareTo(b.pkg) : byLabel;
                });
            } catch (RuntimeException unavailable) { result.clear(); }
            host.runOnUiThread(() -> {
                if (token != generation) return;
                loading = false;
                installed = result;
                host.refresh(SettingsUi.Page.APPS);
            });
        });
    }

    void show(boolean user) {
        host.push(user ? "用户安装的应用" : "全部应用", () -> {
            if (installed == null) {
                load();
                host.row("正在读取应用", "完成后会自动更新", null);
                return;
            }
            int count = 0;
            for (Entry entry : installed) {
                if (user && entry.system) continue;
                count++;
                String type = !entry.enabled ? "已停用" : entry.system ? "系统" : "用户";
                host.iconRow(entry.title, type + "  ·  " + entry.pkg, entry.pkg, () -> details(entry.pkg));
            }
            if (count == 0) host.row("没有应用", "按确定重新读取", this::load);
        });
    }

    void details(String pkg) {
        host.push(host.label(pkg), () -> {
            PackageInfo info;
            try { info = pm.getPackageInfo(pkg, PackageManager.GET_PERMISSIONS | PackageManager.MATCH_DISABLED_COMPONENTS); }
            catch (PackageManager.NameNotFoundException removed) {
                host.row("应用已不存在", "返回应用列表", host::backOneLevel); return;
            }
            ApplicationInfo app = info.applicationInfo;
            String version = info.versionName == null ? "" : "版本 " + info.versionName + "  ·  ";
            host.iconRow(host.label(pkg), version + pkg, pkg, () -> host.info(host.label(pkg),
                    pkg + "\n" + version + info.getLongVersionCode() + "\n" + (SystemRoutes.system(app) ? "系统应用" : "用户应用")
                            + (app.enabled ? "  ·  已启用" : "  ·  已停用") + "\n目标 API  " + app.targetSdkVersion));
            Intent open = launchIntent(pkg);
            if (open != null) host.row("打开应用", host.label(pkg), () -> host.launch(open));
            if (BootReceiver.HALOTV.getPackageName().equals(pkg)) {
                HaloSettings halo = new HaloSettings(host);
                if (halo.available()) host.row("HaloTV 桌面设置", "布局、时钟、壁纸与动效", halo::open);
            }
            if (info.requestedPermissions != null && info.requestedPermissions.length > 0)
                host.row("权限明细", "查看应用请求的权限和授权状态", () -> permissions(info));
            Uri data = Uri.fromParts("package", pkg, null);
            host.routeRow("管理权限", "由系统管理此应用的授权", new Intent("android.intent.action.MANAGE_APP_PERMISSIONS")
                    .putExtra(Intent.EXTRA_PACKAGE_NAME, pkg));
            host.routeRow("系统应用详情", "打开设备自带的应用详情页", new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, data));
            if (SystemRoutes.has(host, Manifest.permission.PACKAGE_USAGE_STATS) || host.getPackageName().equals(pkg)) {
                StorageStatsManager storage = host.getSystemService(StorageStatsManager.class);
                if (storage != null) host.row("空间占用", "读取应用、数据与缓存的大小", () -> size(storage, pkg, app));
            }
            if (app.manageSpaceActivityName != null) {
                ComponentName component = new ComponentName(pkg, app.manageSpaceActivityName);
                if (SystemRoutes.available(host, component)) host.row("管理应用空间", "打开应用自身的空间管理页面",
                        () -> host.launch(new Intent().setComponent(component)));
            }
            if (requests(info, Manifest.permission.REQUEST_INSTALL_PACKAGES))
                host.routeRow("安装未知应用", "由系统管理此应用的安装请求", new Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, data));
            UserManager users = host.getSystemService(UserManager.class);
            ComponentName current = SystemRoutes.resolvedHome(host);
            if (!SystemRoutes.system(app) && !pkg.equals(host.getPackageName()) && users != null
                    && (current == null || !pkg.equals(current.getPackageName()))
                    && !users.hasUserRestriction(UserManager.DISALLOW_UNINSTALL_APPS)) {
                Intent remove = SystemRoutes.external(host, new Intent(Intent.ACTION_DELETE, data));
                if (remove != null) host.row("卸载应用", "在系统卸载页面确认", true, () -> host.launch(remove));
            }
        });
    }

    private static boolean requests(PackageInfo info, String permission) {
        if (info.requestedPermissions != null) for (String name : info.requestedPermissions) if (name.equals(permission)) return true;
        return false;
    }

    private Intent launchIntent(String pkg) {
        if (pkg.equals(host.getPackageName())) return null;
        for (String category : new String[]{Intent.CATEGORY_LEANBACK_LAUNCHER, Intent.CATEGORY_LAUNCHER}) {
            Intent intent = new Intent(Intent.ACTION_MAIN).addCategory(category).setPackage(pkg);
            for (ResolveInfo match : pm.queryIntentActivities(intent, 0)) {
                ActivityInfo a = match.activityInfo;
                if (SystemRoutes.allowed(host, a)) return intent.setClassName(pkg, a.name).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            }
        }
        return null;
    }

    private void permissions(PackageInfo info) {
        host.push("权限明细", () -> {
            for (String name : info.requestedPermissions) {
                String label = name;
                try {
                    PermissionInfo permission = pm.getPermissionInfo(name, 0);
                    label = permission.loadLabel(pm).toString();
                } catch (PackageManager.NameNotFoundException ignored) { }
                boolean granted = pm.checkPermission(name, info.packageName) == PackageManager.PERMISSION_GRANTED;
                host.row(label, (granted ? "已授予" : "未授予") + "  ·  " + name, null);
            }
        });
    }

    private void size(StorageStatsManager storage, String pkg, ApplicationInfo app) {
        host.tip("正在读取空间占用");
        io.execute(() -> {
            try {
                StorageStats stats = storage.queryStatsForPackage(app.storageUuid == null ? StorageManager.UUID_DEFAULT : app.storageUuid, pkg, Process.myUserHandle());
                String message = "应用  " + bytes(stats.getAppBytes()) + "\n用户数据（含缓存）  " + bytes(stats.getDataBytes()) + "\n其中缓存  " + bytes(stats.getCacheBytes());
                host.runOnUiThread(() -> { if (host.hasWindowFocus()) host.info("空间占用", message); });
            } catch (Exception e) {
                host.runOnUiThread(() -> { if (host.hasWindowFocus()) host.tip("无法读取此应用的空间占用"); });
            }
        });
    }

    private String bytes(long count) { return Formatter.formatShortFileSize(host, count); }
}
