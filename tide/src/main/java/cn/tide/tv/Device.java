package cn.tide.tv;

import android.app.Activity;
import android.app.KeyguardManager;
import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothManager;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.media.AudioManager;
import android.net.ConnectivityManager;
import android.net.LinkProperties;
import android.net.NetworkCapabilities;
import android.net.Uri;
import android.net.wifi.WifiManager;
import android.os.Environment;
import android.os.UserManager;
import android.provider.Settings;
import android.text.format.Formatter;
import android.view.Display;
import android.widget.Toast;

import java.net.Inet4Address;
import java.text.Collator;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

final class Device {
    private Device() {}

    static final String PREFS = "tide";
    static final String FILES = "com.xiaobaifile.tv";
    static final String HOME = "app.halotv.launcher";
    static final String ADVANCED = "com.android.settings/com.android.settings.fh.MainActivity";

    static boolean unlocked(Context context) {
        UserManager users = context.getSystemService(UserManager.class);
        KeyguardManager keys = context.getSystemService(KeyguardManager.class);
        return users != null && users.isUserUnlocked() && keys != null && !keys.isKeyguardLocked();
    }

    static boolean hasTransport(Context c, int transport) {
        ConnectivityManager manager = c.getSystemService(ConnectivityManager.class);
        if (manager == null) return false;
        NetworkCapabilities caps = manager.getNetworkCapabilities(manager.getActiveNetwork());
        return caps != null && caps.hasTransport(transport);
    }

    static String connection(Context c) {
        if (hasTransport(c, NetworkCapabilities.TRANSPORT_ETHERNET)) return "有线网络已连接";
        if (wifiConnected(c)) return "无线网络已连接";
        ConnectivityManager manager = c.getSystemService(ConnectivityManager.class);
        return manager != null && manager.getActiveNetwork() != null ? "网络已连接" : "网络未连接";
    }

    static String address(Context c) {
        ConnectivityManager manager = c.getSystemService(ConnectivityManager.class);
        LinkProperties links = manager == null ? null : manager.getLinkProperties(manager.getActiveNetwork());
        if (links != null) {
            for (android.net.LinkAddress link : links.getLinkAddresses()) {
                if (link.getAddress() instanceof Inet4Address) return link.getAddress().getHostAddress();
            }
        }
        return "暂未获取 IPv4 地址";
    }

    // The vendor may register a manager on every SKU, including Ethernet-only boxes.
    // OFF is still an available radio. UNKNOWN is an unresponsive service.
    static WifiManager wifi(Context c) {
        try {
            boolean declared = c.getPackageManager().hasSystemFeature(PackageManager.FEATURE_WIFI);
            if (!declared && !hasTransport(c, NetworkCapabilities.TRANSPORT_WIFI)) return null;
            WifiManager manager = c.getApplicationContext().getSystemService(WifiManager.class);
            if (manager == null || manager.getWifiState() == WifiManager.WIFI_STATE_UNKNOWN) return null;
            return manager;
        } catch (RuntimeException unavailable) {
            return null;
        }
    }

    static boolean wifiConnected(Context c) {
        return hasTransport(c, NetworkCapabilities.TRANSPORT_WIFI) && wifi(c) != null;
    }

    static BluetoothAdapter bluetooth(Context c) {
        try {
            PackageManager packages = c.getPackageManager();
            if (!packages.hasSystemFeature(PackageManager.FEATURE_BLUETOOTH)
                    && !packages.hasSystemFeature(PackageManager.FEATURE_BLUETOOTH_LE)) return null;
            BluetoothManager manager = c.getSystemService(BluetoothManager.class);
            if (manager == null) return null;
            return manager.getAdapter();
        } catch (RuntimeException unavailable) {
            return null;
        }
    }

    static boolean bluetoothOn(Context c) {
        BluetoothAdapter adapter = bluetooth(c);
        try {
            return adapter != null && adapter.isEnabled();
        } catch (RuntimeException unavailable) {
            return false;
        }
    }

    static String free(Context c) {
        return Formatter.formatFileSize(c, Environment.getDataDirectory().getUsableSpace());
    }

    static String display(Activity activity) {
        Display.Mode mode = activity.getWindowManager().getDefaultDisplay().getMode();
        return mode.getPhysicalWidth() + " × " + mode.getPhysicalHeight();
    }

    static int percent(Context c) {
        AudioManager audio = c.getSystemService(AudioManager.class);
        int max = audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC);
        return Math.round(100f * audio.getStreamVolume(AudioManager.STREAM_MUSIC) / Math.max(1, max));
    }

    static int volume(Context c, int target) {
        AudioManager audio = c.getSystemService(AudioManager.class);
        int stream = AudioManager.STREAM_MUSIC;
        int max = audio.getStreamMaxVolume(stream);
        if (audio.isVolumeFixed()) return percent(c);
        try {
            int level = Math.round(max * Math.max(0, Math.min(100, target)) / 100f);
            audio.setStreamVolume(stream, level, AudioManager.FLAG_SHOW_UI);
        } catch (SecurityException denied) {
            Toast.makeText(c, "当前音频输出由外接设备控制", Toast.LENGTH_SHORT).show();
        }
        return percent(c);
    }

    static boolean start(Context c, Intent intent) {
        if (intent == null) return false;
        if (!(c instanceof Activity)) intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        try {
            c.startActivity(intent);
            return true;
        } catch (RuntimeException unavailable) {
            return false;
        }
    }

    static void original(SeaActivity activity) {
        Intent bridge = new Intent(Intent.ACTION_MAIN).setComponent(ComponentName.unflattenFromString(ADVANCED));
        Intent fh = new Intent(Settings.ACTION_SETTINGS).setPackage("com.fiberhome.settings");
        if (!start(activity, bridge) && !start(activity, fh)) activity.tip("本机缺少原厂设置组件");
    }

    static void panel(SeaActivity activity, String route) {
        panel(activity, new Intent(route));
    }

    static void panel(SeaActivity activity, Intent intent) {
        if (start(activity, intent)) return;
        activity.tip("请在原厂设置中继续");
        original(activity);
    }

    static boolean write(SeaActivity host, String setting, int value, boolean global) {
        try {
            if (!global && !Settings.System.canWrite(host)) {
                panel(host, new Intent(Settings.ACTION_MANAGE_WRITE_SETTINGS,
                        Uri.fromParts("package", host.getPackageName(), null)));
                return false;
            }
            boolean ok = global ? Settings.Global.putInt(host.getContentResolver(), setting, value)
                    : Settings.System.putInt(host.getContentResolver(), setting, value);
            if (ok) return true;
        } catch (SecurityException ignored) {
            // A standalone installation may rely on the native control instead.
        }
        host.tip("请在原厂设置中修改此选项");
        return false;
    }

    static final class App {
        final String name;
        final String packageName;
        final boolean system;

        App(String name, String packageName, boolean system) {
            this.name = name;
            this.packageName = packageName;
            this.system = system;
        }
    }

    static List<App> apps(Context context) {
        Map<String, App> packages = new LinkedHashMap<>();
        PackageManager pm = context.getPackageManager();
        for (String category : new String[]{Intent.CATEGORY_LEANBACK_LAUNCHER, Intent.CATEGORY_LAUNCHER}) {
            for (ResolveInfo info : pm.queryIntentActivities(new Intent(Intent.ACTION_MAIN).addCategory(category), 0)) {
                String id = info.activityInfo.packageName;
                if (id.equals(context.getPackageName()) || !info.activityInfo.exported || packages.containsKey(id)) continue;
                String title = info.loadLabel(pm).toString();
                if (id.equals(FILES)) title = "小白文件管理器";
                if (id.equals(HOME)) title = "HaloTV";
                if (id.equals("com.android.settings")) title = "原厂设置";
                packages.put(id, new App(title, id,
                        (info.activityInfo.applicationInfo.flags & ApplicationInfo.FLAG_SYSTEM) != 0));
            }
        }
        List<App> result = new ArrayList<>(packages.values());
        Collator zh = Collator.getInstance(Locale.CHINA);
        result.sort((a, b) -> zh.compare(a.name, b.name));
        return result;
    }

    static String appName(Context context, String id) {
        try {
            PackageManager pm = context.getPackageManager();
            ApplicationInfo info = pm.getApplicationInfo(id, 0);
            if (id.equals(HOME)) return "HaloTV";
            if (id.equals(FILES)) return "小白文件管理器";
            return pm.getApplicationLabel(info).toString();
        } catch (PackageManager.NameNotFoundException missing) {
            return "应用已移除";
        }
    }

    static boolean open(Context c, String id) {
        if (id.isEmpty() || id.equals(c.getPackageName())) return false;
        PackageManager pm = c.getPackageManager();
        Intent main = pm.getLeanbackLaunchIntentForPackage(id);
        if (main == null) main = pm.getLaunchIntentForPackage(id);
        if (main == null || main.getComponent() == null || !id.equals(main.getComponent().getPackageName())) return false;
        return start(c, main.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED));
    }
}
