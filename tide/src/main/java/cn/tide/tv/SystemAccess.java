package cn.tide.tv;

import android.app.AppOpsManager;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.content.pm.PermissionInfo;
import android.content.pm.ResolveInfo;
import android.os.IBinder;
import android.os.Process;
import android.os.UserHandle;
import android.provider.Settings;
import android.text.TextUtils;

import org.json.JSONObject;
import java.util.ArrayList;
import cn.tide.tv.AccessPolicy.Special;
import java.util.List;

/** Invoked only by the immutable root provisioning service, never an exported component. */
public final class SystemAccess {
    static final String SNAPSHOT = "tide_access_snapshot";
    static final String READY = "cn.tide.tv.action.SYSTEM_READY";
    private static final String PACKAGE = "cn.tide.tv";

    public static void main(String[] args) {
        try {
            if (Process.myUid() != 0) throw new SecurityException("System worker required");
            android.os.Looper.prepareMainLooper();
            Class<?> activityThread = Class.forName("android.app.ActivityThread");
            Object thread = activityThread.getMethod("systemMain").invoke(null);
            Context context = (Context) activityThread.getMethod("getSystemContext").invoke(thread);
            int user = (Integer) Class.forName("android.app.ActivityManager")
                    .getMethod("getCurrentUser").invoke(null);
            if (user != 0) throw new SecurityException("Owner only");
            if (args.length == 1 && "provision".equals(args[0])) {
                provision(context);
            } else {
                if (args.length != 5 || !args[4].matches("[0-9a-f-]{36}") || !("allow".equals(args[3]) || "ignore".equals(args[3])))
                    throw new IllegalArgumentException("Invalid operation");
                PackageManager pm = context.getPackageManager();
                String pkg = args[1];
                PackageInfo app = pm.getPackageInfo(pkg, PackageManager.GET_PERMISSIONS | PackageManager.GET_SERVICES
                        | ("PICTURE_IN_PICTURE".equals(args[2]) ? PackageManager.GET_ACTIVITIES : 0));
                if (app.applicationInfo.uid != Integer.parseInt(args[0])
                        || !AccessPolicy.target(app.applicationInfo.uid, app.sharedUserId)
                        || !Device.unlocked(context)) throw new SecurityException("Invalid target");
                boolean allow = "allow".equals(args[3]);
                if (!"INSPECT".equals(args[2])) {
                    android.os.UserManager users = context.getSystemService(android.os.UserManager.class);
                    if (users.hasUserRestriction(android.os.UserManager.DISALLOW_APPS_CONTROL))
                        throw new SecurityException("App controls restricted");
                    if (PACKAGE.equals(pkg) && !"LISTENER/cn.tide.tv.Alerts".equals(args[2]))
                        throw new SecurityException("Cannot change system settings privileges");
                    apply(context, app, args[2], allow);
                }
                if (!PACKAGE.equals(pkg)) snapshot(context, app, args[4]);
            }
            System.exit(0);
        } catch (Throwable failed) {
            android.util.Log.e("TideAccess", "System operation rejected", failed);
            System.exit(1);
        }
    }

    private static Object call(String service, String type, String method, Class<?>[] types, Object... values)
            throws ReflectiveOperationException {
        IBinder binder = (IBinder) Class.forName("android.os.ServiceManager")
                .getMethod("getService", String.class).invoke(null, service);
        if (binder == null) throw new IllegalStateException("Missing " + service);
        Object api = Class.forName(type + "$Stub").getMethod("asInterface", IBinder.class).invoke(null, binder);
        return Class.forName(type).getMethod(method, types).invoke(api, values);
    }

    private static Object notifyCall(String method, Class<?>[] types, Object... values) throws ReflectiveOperationException {
        return call("notification", "android.app.INotificationManager", method, types, values);
    }

    private static boolean notifications(PackageInfo app) throws ReflectiveOperationException {
        return (Boolean) notifyCall("areNotificationsEnabledForPackage", new Class<?>[]{String.class, int.class},
                app.packageName, app.applicationInfo.uid);
    }

    private static boolean policy(String pkg) throws ReflectiveOperationException {
        return (Boolean) notifyCall("isNotificationPolicyAccessGrantedForPackage", new Class<?>[]{String.class}, pkg);
    }

    private static void apply(Context c, PackageInfo app, String op, boolean allow) throws Exception {
        String pkg = app.packageName;
        int uid = app.applicationInfo.uid;
        if (op.startsWith("PERMISSION/") || op.startsWith("LEGACY/")) {
            runtime(c, app, op, allow);
            return;
        }
        if (op.startsWith("LISTENER/") || op.startsWith("ACCESSIBILITY/")) {
            service(c, app, op, allow);
            return;
        }
        Special special = Special.valueOf(op);
        if (!special.applies(app, c.getPackageManager())) throw new SecurityException("Access not requested");
        boolean actual;
        switch (special) {
            case NOTIFICATIONS:
                notifyCall("setNotificationsEnabledForPackage", new Class<?>[]{String.class, int.class, boolean.class},
                        pkg, uid, allow);
                actual = notifications(app);
                break;
            case POLICY:
                notifyCall("setNotificationPolicyAccessGrantedForUser", new Class<?>[]{String.class, int.class, boolean.class},
                        pkg, 0, allow);
                actual = policy(pkg);
                break;
            case BATTERY:
                String type = "android.os.IDeviceIdleController";
                call("deviceidle", type, allow ? "addPowerSaveWhitelistApp" : "removePowerSaveWhitelistApp",
                        new Class<?>[]{String.class}, pkg);
                actual = (Boolean) call("deviceidle", type, "isPowerSaveWhitelistApp", new Class<?>[]{String.class}, pkg);
                break;
            default:
                if (special.appOp == null) throw new SecurityException("Missing operation");
                if (special == Special.REQUEST_INSTALL_PACKAGES && allow
                        && c.getSystemService(android.os.UserManager.class).hasUserRestriction(
                        android.os.UserManager.DISALLOW_INSTALL_UNKNOWN_SOURCES))
                    throw new SecurityException("Package installation restricted");
                setMode(c, app, special.appOp, allow);
                return;
        }
        if (actual != allow) throw new IllegalStateException("Access unchanged");
    }

    private static void setMode(Context c, PackageInfo app, String op, boolean allow) throws ReflectiveOperationException {
        AppOpsManager manager = c.getSystemService(AppOpsManager.class);
        int uid = app.applicationInfo.uid;
        int mode = allow ? AppOpsManager.MODE_ALLOWED : AppOpsManager.MODE_IGNORED;
        AppOpsManager.class.getMethod("setMode", String.class, int.class, String.class, int.class)
                .invoke(manager, op, uid, app.packageName, mode);
        if (manager.checkOpNoThrow(op, uid, app.packageName) != mode) throw new IllegalStateException("App op unchanged");
    }

    private static boolean fixed(PackageManager pm, String permission, String pkg) throws ReflectiveOperationException {
        int flags = (Integer) PackageManager.class.getMethod("getPermissionFlags", String.class, String.class, UserHandle.class)
                .invoke(pm, permission, pkg, Process.myUserHandle());
        return AccessPolicy.fixed(flags);
    }

    private static void runtime(Context c, PackageInfo app, String op, boolean allow) throws Exception {
        String pkg = app.packageName;
        String permission = op.substring(op.indexOf('/') + 1);
        PackageManager pm = c.getPackageManager();
        if (!AccessPolicy.requested(app, permission)
                || !AccessPolicy.permission(pm.getPermissionInfo(permission, 0).protectionLevel)
                || fixed(pm, permission, pkg)) throw new SecurityException("Protected or unrequested permission");
        boolean legacy = app.applicationInfo.targetSdkVersion < 23;
        if (legacy != op.startsWith("LEGACY/")) throw new SecurityException("Wrong permission model");
        if (legacy) {
            String appOp = AppOpsManager.permissionToOp(permission);
            if (appOp == null) throw new SecurityException("Missing legacy app op");
            setMode(c, app, appOp, allow);
            return;
        }
        PackageManager.class.getMethod(allow ? "grantRuntimePermission" : "revokeRuntimePermission",
                String.class, String.class, UserHandle.class).invoke(pm, pkg, permission, Process.myUserHandle());
        if ((pm.checkPermission(permission, pkg) == PackageManager.PERMISSION_GRANTED) != allow)
            throw new IllegalStateException("Permission unchanged");
        // Mark a user decision and clear an earlier "don't ask again" flag on an explicit grant.
        PackageManager.class.getMethod("updatePermissionFlags", String.class, String.class,
                int.class, int.class, UserHandle.class).invoke(pm, permission, pkg, allow ? 3 : 1, 1, Process.myUserHandle());
    }

    private static void service(Context c, PackageInfo app, String op, boolean allow) throws Exception {
        boolean listener = op.startsWith("LISTENER/");
        ComponentName component = new ComponentName(app.packageName, op.substring(op.indexOf('/') + 1));
        String action = listener ? "android.service.notification.NotificationListenerService"
                : "android.accessibilityservice.AccessibilityService";
        Special special = listener ? Special.LISTENER : Special.ACCESSIBILITY;
        boolean found = false;
        for (ResolveInfo item : c.getPackageManager().queryIntentServices(new Intent(action).setPackage(app.packageName), 0)) {
            if (item.serviceInfo != null && component.getClassName().equals(item.serviceInfo.name)
                    && special.accepts(item.serviceInfo)) found = true;
        }
        if (!found) throw new SecurityException("Unrecognized service");
        if (listener) {
            notifyCall("setNotificationListenerAccessGrantedForUser",
                    new Class<?>[]{ComponentName.class, int.class, boolean.class}, component, 0, allow);
            if ((Boolean) notifyCall("isNotificationListenerAccessGrantedForUser",
                    new Class<?>[]{ComponentName.class, int.class}, component, 0) != allow)
                throw new IllegalStateException("Listener unchanged");
            return;
        }
        String key = Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES;
        String raw = Settings.Secure.getString(c.getContentResolver(), key);
        List<String> active = new ArrayList<>();
        if (raw != null) for (String part : raw.split(":"))
            if (!part.isEmpty() && !component.equals(ComponentName.unflattenFromString(part))) active.add(part);
        if (allow) active.add(component.flattenToString());
        String value = TextUtils.join(":", active);
        if (!Settings.Secure.putString(c.getContentResolver(), key, value)
                || !value.equals(Settings.Secure.getString(c.getContentResolver(), key)))
            throw new IllegalStateException("Service unchanged");
        if (allow && !Settings.Secure.putInt(c.getContentResolver(), Settings.Secure.ACCESSIBILITY_ENABLED, 1)) {
            Settings.Secure.putString(c.getContentResolver(), key, raw);
            throw new IllegalStateException("Accessibility disabled");
        }
    }

    // Never put package names, permission names or notification content into global settings.
    private static void snapshot(Context c, PackageInfo app, String token) throws Exception {
        JSONObject value = new JSONObject().put("token", token);
        try {
            value.put("notifications", notifications(app));
            if (Special.POLICY.applies(app, c.getPackageManager())) value.put("policy", policy(app.packageName));
        } catch (ReflectiveOperationException | RuntimeException missing) {
            android.util.Log.w("TideAccess", "Notification service unavailable", missing);
        }
        org.json.JSONArray locked = new org.json.JSONArray();
        PackageManager pm = c.getPackageManager();
        if (app.requestedPermissions != null) for (int i = 0; i < app.requestedPermissions.length; i++) {
            String permission = app.requestedPermissions[i];
            PermissionInfo info;
            try { info = pm.getPermissionInfo(permission, 0); }
            catch (PackageManager.NameNotFoundException missing) { continue; }
            if (AccessPolicy.permission(info.protectionLevel) && fixed(pm, permission, app.packageName)) locked.put(i);
        }
        value.put("fixed", locked);
        if (!Settings.Global.putString(c.getContentResolver(), SNAPSHOT, value.toString()))
            throw new IllegalStateException("Snapshot not saved");
    }

    private static void provision(Context c) throws Exception {
        PackageManager pm = c.getPackageManager();
        PackageInfo own = pm.getPackageInfo(PACKAGE, PackageManager.GET_PERMISSIONS);
        if ((own.applicationInfo.flags & android.content.pm.ApplicationInfo.FLAG_SYSTEM) == 0
                || !own.applicationInfo.sourceDir.startsWith("/system/priv-app/Tide/"))
            throw new SecurityException("Not the preinstalled Tide");
        for (String name : new String[]{"WRITE_SECURE_SETTINGS", "GET_APP_OPS_STATS", "PACKAGE_USAGE_STATS"}) {
            String permission = "android.permission." + name;
            if (pm.checkPermission(permission, PACKAGE) == PackageManager.PERMISSION_GRANTED) continue;
            try {
                PackageManager.class.getMethod("grantRuntimePermission", String.class, String.class, UserHandle.class)
                        .invoke(pm, PACKAGE, permission, Process.myUserHandle());
                if (pm.checkPermission(permission, PACKAGE) != PackageManager.PERMISSION_GRANTED)
                    throw new IllegalStateException("Permission unchanged");
            } catch (ReflectiveOperationException | RuntimeException failed) {
                android.util.Log.e("TideAccess", "Cannot provision " + name, failed);
            }
        }
        for (Special access : new Special[]{Special.WRITE_SETTINGS, Special.SYSTEM_ALERT_WINDOW, Special.GET_USAGE_STATS}) {
            try { setMode(c, own, access.appOp, true); }
            catch (ReflectiveOperationException | RuntimeException failed) {
                android.util.Log.e("TideAccess", "Cannot provision " + access, failed);
            }
        }
        for (String action : SettingsRoutes.GENERAL) preferred(pm, action, false);
        for (String action : SettingsRoutes.APPLICATION) preferred(pm, action, true);
        c.sendBroadcast(new Intent(READY).setComponent(new ComponentName(PACKAGE, PACKAGE + ".FirstBoot")));
    }

    private static void preferred(PackageManager pm, String action, boolean data) {
        try {
            Intent intent = new Intent(action).addCategory(Intent.CATEGORY_DEFAULT);
            IntentFilter filter = new IntentFilter(action);
            filter.addCategory(Intent.CATEGORY_DEFAULT);
            if (data) {
                filter.addDataScheme("package");
                intent.setData(android.net.Uri.parse("package:" + PACKAGE));
            }
            List<ResolveInfo> matches = pm.queryIntentActivities(intent, PackageManager.MATCH_DEFAULT_ONLY);
            ComponentName chosen = new ComponentName(PACKAGE, PACKAGE + ".HarborActivity");
            ComponentName[] candidates = new ComponentName[matches.size()];
            int match = 0;
            boolean found = false;
            for (int i = 0; i < matches.size(); i++) {
                ResolveInfo entry = matches.get(i);
                candidates[i] = new ComponentName(entry.activityInfo.packageName, entry.activityInfo.name);
                match = Math.max(match, entry.match);
                found |= chosen.equals(candidates[i]);
            }
            if (!found) throw new IllegalStateException("Settings route missing: " + action);
            PackageManager.class.getMethod("replacePreferredActivity", IntentFilter.class, int.class,
                    ComponentName[].class, ComponentName.class).invoke(pm, filter, match, candidates, chosen);
            ResolveInfo resolved = pm.resolveActivity(intent, PackageManager.MATCH_DEFAULT_ONLY);
            if (resolved == null || !PACKAGE.equals(resolved.activityInfo.packageName))
                throw new IllegalStateException("Settings route not selected: " + action);
        } catch (ReflectiveOperationException | RuntimeException failed) {
            android.util.Log.e("TideAccess", "Settings route failed: " + action, failed);
        }
    }
}
