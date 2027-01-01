package cn.tide.tv;

import android.content.Context;
import android.content.pm.PackageManager;
import android.net.ConnectivityManager;
import android.net.NetworkCapabilities;
import android.os.PowerManager;
import android.provider.Settings;

import java.io.File;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;
import cn.tide.tv.HarborActivity.Entry;

/** Android 9 classic ADB. No pairing service, key import or persistent TCP port. */
final class NetworkDebug {
    private static final String REQUEST = "tide_adb_once";
    private static final String RESULT = "tide_adb_result";

    private static String property(String name) {
        try {
            Method get = Class.forName("android.os.SystemProperties").getMethod("get", String.class);
            return (String) get.invoke(null, name);
        } catch (ReflectiveOperationException | RuntimeException denied) { return ""; }
    }

    static boolean usbSupported(Context c) {
        return android.os.Process.myUid() < 100000 && (TidePackage.southBuild() > 0
                || new File("/system/bin/adbd").exists() || new File("/sbin/adbd").exists()
                || !property("init.svc.adbd").isEmpty())
                && c.checkSelfPermission("android.permission.WRITE_SECURE_SETTINGS") == PackageManager.PERMISSION_GRANTED;
    }

    static boolean available(Context c) {
        return usbSupported(c) && c.getSystemService(ConnectivityManager.class) != null
                && ("1".equals(property("ro.adb.secure")) || port() > 0);
    }

    private static int port() {
        return DebugPolicy.port(property("service.adb.tcp.port"), property("persist.adb.tcp.port"));
    }

    private static boolean pending(Context c) {
        String requested = Settings.Global.getString(c.getContentResolver(), REQUEST);
        return requested != null && DebugPolicy.local(requested);
    }

    static void cancel(HarborActivity host) {
        if (pending(host)) Device.write(host, REQUEST, 0, true);
    }

    private static void schedule(HarborActivity host, String ip) {
        try {
            if (ip.equals(address(host)) && !ip.isEmpty()
                    && Settings.Global.putString(host.getContentResolver(), REQUEST, ip)) {
                host.redraw();
                return;
            }
        } catch (SecurityException denied) { /* Refresh the actual state below. */ }
        host.tip("网络已变化或未获授权，请检查后重试");
        host.refreshSoon();
    }

    private static String address(Context c) {
        if (!Device.hasTransport(c, NetworkCapabilities.TRANSPORT_ETHERNET)
                && !Device.hasTransport(c, NetworkCapabilities.TRANSPORT_WIFI)) return "";
        String address = Device.address(c);
        return DebugPolicy.local(address) ? address : "";
    }

    static String summary(Context c) {
        if (pending(c)) return "等待重启 · 仅一次";
        if (port() > 0) {
            if (!"running".equals(property("init.svc.adbd"))) return "端口已配置 · 服务未确认";
            return address(c).isEmpty() ? "无局域网地址" : address(c) + ":" + port() + " · 待电脑验证";
        }
        return "failed".equals(Settings.Global.getString(c.getContentResolver(), RESULT))
                ? "启动失败 · 可用 USB 切换" : "未检测到调试端口";
    }

    private static void restart(HarborActivity host) {
        try {
            host.getSystemService(PowerManager.class).reboot(null);
        } catch (RuntimeException denied) { host.tip("请手动重启盒子"); }
    }

    static void show(HarborActivity host) {
        host.menu("设备与系统", "网络调试", () -> {
            List<Entry> rows = new ArrayList<>();
            int port = port();
            String ip = address(host);
            boolean usb = Settings.Global.getInt(host.getContentResolver(), Settings.Global.ADB_ENABLED, 0) == 1;
            boolean queued = pending(host);
            rows.add(new Entry(R.drawable.ic_lan, "ADB 服务", summary(host), host::redraw));
            if (queued) {
                rows.add(new Entry(R.drawable.ic_time, "取消下次启动", "撤销开启请求", () -> {
                    cancel(host);
                    host.redraw();
                }));
                if (host.checkSelfPermission("android.permission.REBOOT") == PackageManager.PERMISSION_GRANTED)
                    rows.add(new Entry(R.drawable.ic_system, "立即重启", "中断当前应用", () ->
                        host.confirm("重启盒子", "保存好正在进行的操作后再重启。", "重启", () -> restart(host))));
            } else if (port > 0) {
                if (!ip.isEmpty()) {
                    String connect = "adb connect " + ip + ":" + port;
                    rows.add(new Entry(R.drawable.ic_network, "电脑连接命令", connect, () ->
                            host.confirm("连接盒子", connect + "\n核对电脑的授权指纹。以电脑显示的连接结果为准。", "知道了", () -> {})));
                }
                if (DebugPolicy.port("", property("persist.adb.tcp.port")) < 1
                        && host.checkSelfPermission("android.permission.REBOOT") == PackageManager.PERMISSION_GRANTED)
                    rows.add(new Entry(R.drawable.ic_system, "结束临时调试", "重启后恢复", () ->
                            host.confirm("结束网络调试", "将重启盒子以清除临时端口。也可在已连接电脑执行 adb usb。", "重启", () -> restart(host))));
            } else if (usb && !ip.isEmpty() && "1".equals(property("ro.adb.secure"))) {
                rows.add(new Entry(R.drawable.ic_lan, "下次开机启用", "仅一次 · TCP 5555", () ->
                        host.confirm("网络调试", "仅在可信局域网使用。重启后须取得相同的局域网地址。ADB 将监听所有网络接口，连接仍需系统授权。传输未加密，再次重启结束。",
                                "安排开启", () -> schedule(host, ip))));
            } else {
                String why = !usb ? "请先开启 USB 调试" : "请连接可信局域网并获取 IPv4 地址";
                rows.add(new Entry(R.drawable.ic_lan, "开启条件", why, host::redraw));
            }
            rows.add(new Entry(R.drawable.ic_tune, "通过 USB 切换", "在已授权电脑上操作", () ->
                    host.confirm("Android 9 网络调试", "连接 USB 并核对授权，在电脑上执行 adb tcpip 5555。拔下 USB，在同一可信局域网执行 adb connect "
                            + (ip.isEmpty() ? "盒子IP" : ip) + ":5555。结束时执行 adb usb。", "知道了", () -> {})));
            return rows;
        });
    }
}
