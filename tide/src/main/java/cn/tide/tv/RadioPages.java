package cn.tide.tv;

import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothDevice;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.net.ConnectivityManager;
import android.net.Network;
import android.net.LinkProperties;
import android.net.NetworkCapabilities;
import android.net.wifi.ScanResult;
import android.net.wifi.WifiConfiguration;
import android.net.wifi.WifiManager;
import android.provider.Settings;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import cn.tide.tv.HarborActivity.Entry;

final class RadioPages {
    private final HarborActivity host;
    private final Map<String, BluetoothDevice> discovered = new LinkedHashMap<>();
    private boolean scanning;
    private final Runnable leaveUnavailable = this::leaveIfMissing;

    RadioPages(HarborActivity host) {
        this.host = host;
    }

    private final BroadcastReceiver changes = new BroadcastReceiver() {
        @Override public void onReceive(Context context, Intent intent) {
            if (BluetoothDevice.ACTION_FOUND.equals(intent.getAction()) && scanning) {
                BluetoothDevice found = intent.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE);
                if (found != null) discovered.put(found.getAddress(), found);
            }
            if (BluetoothAdapter.ACTION_DISCOVERY_FINISHED.equals(intent.getAction())) scanning = false;
            host.refreshSoon();
        }
    };

    void resume() {
        IntentFilter filter = new IntentFilter(ConnectivityManager.CONNECTIVITY_ACTION);
        filter.addAction(BluetoothAdapter.ACTION_STATE_CHANGED);
        filter.addAction(BluetoothAdapter.ACTION_DISCOVERY_FINISHED);
        filter.addAction(BluetoothDevice.ACTION_FOUND);
        filter.addAction(WifiManager.SCAN_RESULTS_AVAILABLE_ACTION);
        filter.addAction(BluetoothDevice.ACTION_BOND_STATE_CHANGED);
        filter.addAction(WifiManager.WIFI_STATE_CHANGED_ACTION);
        filter.addAction(android.hardware.usb.UsbManager.ACTION_USB_DEVICE_ATTACHED);
        filter.addAction(android.hardware.usb.UsbManager.ACTION_USB_DEVICE_DETACHED);
        host.registerReceiver(changes, filter);
    }

    void pause() {
        host.page.removeCallbacks(leaveUnavailable);
        stopScan();
        host.unregisterReceiver(changes);
    }

    private void leaveIfMissing() {
        if (Device.bluetooth(host) == null && host.showing("蓝牙与配件")) host.onBackPressed();
    }

    void network() {
        host.menu("潮汐设置", "网络连接", () -> {
            List<Entry> result = new ArrayList<>();
            result.add(new Entry(R.drawable.ic_signal, Device.connection(host), Device.address(host), host::redraw));
            WifiManager wifi = Device.wifi(host);
            if (wifi != null) {
                boolean enabled;
                try {
                    enabled = wifi.isWifiEnabled();
                } catch (RuntimeException lost) {
                    return wiredEntries(result);
                }
                result.add(new Entry(R.drawable.ic_network, "无线网络", enabled ? "已开启" : "已关闭", enabled, () -> {
                    WifiManager current = Device.wifi(host);
                    if (current == null) { host.redraw(); return; }
                    try {
                        if (current.setWifiEnabled(!enabled)) return;
                    } catch (RuntimeException unavailable) {
                        // Newer systems manage this from the system panel.
                    }
                    if (Device.wifi(host) == null) host.redraw();
                    else host.tip("无线网络开关不可用");
                }));
                result.add(new Entry(R.drawable.ic_tune, "选择无线网络", "连接或管理已保存的网络",
                        () -> {
                            if (Device.wifi(host) != null) scanWifi();
                            else host.redraw();
                        }));
            }
            return wiredEntries(result);
        });
    }

    private List<Entry> wiredEntries(List<Entry> result) {
        if (host.getSystemService(ConnectivityManager.class) != null
                && (host.getPackageManager().hasSystemFeature("android.hardware.ethernet")
                || Device.hasTransport(host, NetworkCapabilities.TRANSPORT_ETHERNET)
                || new java.io.File("/sys/class/net/eth0").exists()))
            result.add(new Entry(R.drawable.ic_lan, "有线网络", "IP 地址、网关与 DNS", this::ethernet));
        android.location.LocationManager locations = host.getSystemService(android.location.LocationManager.class);
        if (locations != null && (Device.wifi(host) != null || Device.bluetooth(host) != null)) {
            boolean location = locations.isLocationEnabled();
            result.add(new Entry(R.drawable.ic_globe, "位置服务", "搜索附近无线设备", location, () ->
                    host.confirm("位置服务", location ? "关闭后可能无法扫描无线设备。" : "允许系统定位以便扫描无线设备。",
                            location ? "关闭" : "开启", () -> {
                                try {
                                    Settings.Secure.putInt(host.getContentResolver(), "location_mode", location ? 0 : 3);
                                    host.refreshSoon();
                                } catch (SecurityException denied) { host.tip("无法修改位置服务"); }
                            })));
        }
        return result;
    }

    private void ethernet() {
        host.menu("网络连接", "有线网络", () -> {
            List<Entry> rows = new ArrayList<>();
            ConnectivityManager manager = host.getSystemService(ConnectivityManager.class);
            for (Network network : manager.getAllNetworks()) {
                NetworkCapabilities caps = manager.getNetworkCapabilities(network);
                if (caps == null || !caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)) continue;
                LinkProperties links = manager.getLinkProperties(network);
                if (links == null) continue;
                rows.add(new Entry(R.drawable.ic_lan, "网络接口", links.getInterfaceName(), host::redraw));
                for (android.net.LinkAddress address : links.getLinkAddresses())
                    rows.add(new Entry(R.drawable.ic_dot, "IP 地址", address.toString(), host::redraw));
                for (android.net.RouteInfo route : links.getRoutes())
                    if (route.isDefaultRoute() && route.getGateway() != null)
                        rows.add(new Entry(R.drawable.ic_dot, "网关", route.getGateway().getHostAddress(), host::redraw));
                for (java.net.InetAddress server : links.getDnsServers())
                    rows.add(new Entry(R.drawable.ic_globe, "DNS", server.getHostAddress(), host::redraw));
            }
            if (rows.isEmpty()) rows.add(new Entry(R.drawable.ic_lan, "未连接网线", "重新检查", host::redraw));
            return rows;
        });
    }

    private void scanWifi() {
        WifiManager wifi = Device.wifi(host);
        if (wifi == null || !wifi.isWifiEnabled()) { host.tip("请先开启无线网络"); return; }
        host.permission(android.Manifest.permission.ACCESS_FINE_LOCATION, () -> {
            if (!host.showing("选择无线网络")) host.menu("网络连接", "选择无线网络", this::networks);
            try {
                if (!wifi.startScan()) host.tip("暂时无法扫描，显示已有结果");
            } catch (RuntimeException failed) { host.tip("请检查位置服务和无线网络"); }
        });
    }

    private List<Entry> networks() {
        List<Entry> rows = new ArrayList<>();
        rows.add(new Entry(R.drawable.ic_network, "重新扫描", "搜索附近的无线网络", this::scanWifi));
        WifiManager wifi = Device.wifi(host);
        if (wifi == null) return rows;
        try {
            List<WifiConfiguration> known = wifi.getConfiguredNetworks();
            java.util.Set<String> saved = new java.util.HashSet<>();
            int current = wifi.getConnectionInfo().getNetworkId();
            if (known != null) for (WifiConfiguration profile : known) {
                if (profile.SSID == null) continue;
                saved.add(profile.SSID);
                String label = profile.SSID.replaceAll("^\"|\"$", "");
                rows.add(new Entry(R.drawable.ic_network, label, profile.networkId == current ? "已连接" : "已保存",
                        () -> host.menu("无线网络", label, () -> {
                            List<Entry> choices = new ArrayList<>();
                            choices.add(new Entry(R.drawable.ic_network, "连接", label, () -> connect(wifi, profile.networkId)));
                            choices.add(new Entry(R.drawable.ic_remove, "忘记网络", label, () ->
                                    host.confirm("忘记网络", label, "移除", () -> {
                                        try {
                                            if (wifi.removeNetwork(profile.networkId)) host.onBackPressed();
                                            else host.tip("无法移除此网络");
                                        } catch (RuntimeException unavailable) { host.tip("无线网络不可用"); }
                                    })));
                            return choices;
                        })));
            }
            for (ScanResult ap : wifi.getScanResults()) {
                if (ap.SSID.isEmpty() || !saved.add(quote(ap.SSID))) continue;
                boolean personal = ap.capabilities.contains("PSK");
                boolean unsupported = !personal && ap.capabilities.matches(".*(WEP|EAP|SAE|OWE|WAPI|RSN|WPA).*");
                rows.add(new Entry(R.drawable.ic_network, ap.SSID, ap.level + " dBm", () -> {
                    if (unsupported) host.tip("此网络的认证方式暂不支持");
                    else if (personal) host.password("连接 " + ap.SSID, pass -> join(wifi, ap.SSID, pass));
                    else host.confirm("开放网络", "连接 " + ap.SSID + "？", "连接", () -> join(wifi, ap.SSID, null));
                }));
            }
        } catch (RuntimeException unavailable) { host.tip("无法读取无线网络，请检查位置服务"); }
        return rows;
    }

    private static String quote(String value) {
        return "\"" + value.replace("\\", "\\\\").replace("\"", "\\\"") + "\"";
    }

    private void join(WifiManager wifi, String name, String password) {
        WifiConfiguration profile = new WifiConfiguration();
        profile.SSID = quote(name);
        if (password == null) profile.allowedKeyManagement.set(WifiConfiguration.KeyMgmt.NONE);
        else {
            boolean raw = password.matches("[0-9a-fA-F]{64}");
            if (!raw && (password.length() < 8 || password.length() > 63)) {
                host.tip("无线密码长度不正确");
                return;
            }
            profile.allowedKeyManagement.set(WifiConfiguration.KeyMgmt.WPA_PSK);
            profile.preSharedKey = raw ? password : quote(password);
        }
        try { connect(wifi, wifi.addNetwork(profile)); }
        catch (RuntimeException failed) { host.tip("保存网络失败"); }
    }

    private void connect(WifiManager wifi, int id) {
        try {
            host.tip(id >= 0 && wifi.enableNetwork(id, true) ? "正在连接" : "连接请求失败");
            host.refreshSoon();
        } catch (RuntimeException unavailable) { host.tip("无线网络不可用"); }
    }

    String buttonSummary() {
        if (Device.bluetooth(host) == null) return "遥控器   ·   按键绑定";
        return (Device.bluetoothOn(host) ? "蓝牙已开启" : "蓝牙已关闭") + "   ·   按键绑定";
    }

    void bluetooth() {
        if (Device.bluetooth(host) == null) { host.redraw(); return; }
        host.menu("遥控与按键", "蓝牙与配件", () -> {
            List<Entry> entries = new ArrayList<>();
            BluetoothAdapter adapter = Device.bluetooth(host);
            if (adapter == null) {
                host.page.removeCallbacks(leaveUnavailable);
                host.page.post(leaveUnavailable);
                return entries;
            }
            boolean on = Device.bluetoothOn(host);
            entries.add(new Entry(R.drawable.ic_bt, "蓝牙", on ? "已开启" : "已关闭", on, () -> {
                if (on) host.confirm("关闭蓝牙", "蓝牙遥控器也会断开，请准备其他输入设备。", "关闭", () -> setBluetooth(false));
                else setBluetooth(true);
            }));

            if (on) {
                entries.add(new Entry(R.drawable.ic_plus, "添加设备", scanning ? "正在搜索…" : "搜索附近的设备", this::pairing));
                try {
                    for (BluetoothDevice nearby : discovered.values()) {
                        if (nearby.getBondState() == BluetoothDevice.BOND_BONDED) continue;
                        String label = nearby.getName() == null ? nearby.getAddress() : nearby.getName();
                        entries.add(new Entry(R.drawable.ic_bt, label, "配对", () ->
                                host.confirm("配对设备", label, "配对", () -> {
                                    stopScan();
                                    try {
                                        if (!nearby.createBond()) host.tip("无法开始配对");
                                    } catch (RuntimeException unavailable) { host.tip("配对失败"); }
                                })));
                    }
                    for (BluetoothDevice device : adapter.getBondedDevices()) {
                        String name = device.getName();
                        entries.add(new Entry(R.drawable.ic_bt, name == null ? "蓝牙设备" : name,
                                "已配对", () -> forget(device)));
                    }
                } catch (RuntimeException unavailable) {
                    if (Device.bluetooth(host) != null) host.tip("无法读取蓝牙配件");
                    else host.refreshSoon();
                }
            }
            return entries;
        });
    }

    void stopScan() {
        BluetoothAdapter adapter = Device.bluetooth(host);
        try { if (scanning && adapter != null) adapter.cancelDiscovery(); }
        catch (RuntimeException ignored) { /* Adapter disconnected. */ }
        scanning = false;
    }

    private void forget(BluetoothDevice device) {
        host.confirm("取消配对", "取消后蓝牙遥控器可能失去连接，请准备备用输入设备。", "取消配对", () -> {
            try {
                if (!Boolean.TRUE.equals(BluetoothDevice.class.getMethod("removeBond").invoke(device)))
                    host.tip("取消配对失败");
            } catch (ReflectiveOperationException | RuntimeException unavailable) { host.tip("无法取消配对"); }
        });
    }

    private void pairing() {
        if (scanning) return;
        host.permission(android.Manifest.permission.ACCESS_FINE_LOCATION, () -> {
            BluetoothAdapter adapter = Device.bluetooth(host);
            discovered.clear();
            try {
                scanning = adapter != null && adapter.startDiscovery();
                if (!scanning) host.tip("无法搜索，请检查蓝牙和位置服务");
            } catch (RuntimeException failed) { host.tip("蓝牙搜索失败"); }
            host.refreshSoon();
        });
    }

    private void setBluetooth(boolean enable) {
        BluetoothAdapter adapter = Device.bluetooth(host);
        if (adapter == null) { host.onBackPressed(); return; }
        try {
            if (enable ? adapter.enable() : adapter.disable()) return;
        } catch (RuntimeException denied) {
            // The radio can disappear while the menu is visible.
        }
        host.tip("蓝牙开关不可用");
    }
}
