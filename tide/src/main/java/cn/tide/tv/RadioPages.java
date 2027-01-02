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
import android.net.NetworkRequest;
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
    private ConnectivityManager watching;
    private final ConnectivityManager.NetworkCallback ethernetChanges = new ConnectivityManager.NetworkCallback() {
        @Override public void onLinkPropertiesChanged(Network network, LinkProperties properties) { refreshNetwork(); }
        @Override public void onLost(Network network) { refreshNetwork(); }
    };

    private void refreshNetwork() {
        host.page.post(() -> {
            if (watching != null && (host.showing("网络连接") || host.showing("有线网络"))) host.refreshSoon();
        });
    }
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
        filter.addAction(BluetoothDevice.ACTION_BOND_STATE_CHANGED);
        filter.addAction(android.hardware.usb.UsbManager.ACTION_USB_DEVICE_ATTACHED);
        filter.addAction(android.hardware.usb.UsbManager.ACTION_USB_DEVICE_DETACHED);
        host.registerReceiver(changes, filter);
        ConnectivityManager manager = host.getSystemService(ConnectivityManager.class);
        if (manager != null) try {
            manager.registerNetworkCallback(new NetworkRequest.Builder()
                    .addTransportType(NetworkCapabilities.TRANSPORT_ETHERNET).build(), ethernetChanges);
            watching = manager;
        } catch (RuntimeException unavailable) {
            // The connectivity broadcast and manual refresh still work on vendor builds.
        }
    }

    void pause() {
        host.page.removeCallbacks(leaveUnavailable);
        stopScan();
        host.unregisterReceiver(changes);
        if (watching != null) {
            try { watching.unregisterNetworkCallback(ethernetChanges); }
            catch (RuntimeException ignored) { }
            watching = null;
        }
    }

    private void leaveIfMissing() {
        if (Device.bluetooth(host) == null && host.showing("蓝牙与配件")) host.onBackPressed();
    }

    private List<WiredNetwork> interfaces() {
        List<WiredNetwork> result = new ArrayList<>();
        ConnectivityManager manager = host.getSystemService(ConnectivityManager.class);
        if (manager == null) return result;
        for (Network network : manager.getAllNetworks()) {
            NetworkCapabilities caps = manager.getNetworkCapabilities(network);
            if (caps == null || !caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)
                    || caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN)) continue;
            LinkProperties links = manager.getLinkProperties(network);
            if (links == null) continue;
            WiredNetwork wired = new WiredNetwork(links.getInterfaceName());
            for (android.net.LinkAddress item : links.getLinkAddresses())
                wired.addresses.add(item.getAddress(), item.getPrefixLength());
            for (android.net.RouteInfo route : links.getRoutes())
                if (route.isDefaultRoute()) wired.gateways.add(route.getGateway(), -1);
            for (java.net.InetAddress server : links.getDnsServers()) wired.dns.add(server, -1);
            result.add(wired);
        }
        return result;
    }

    void network() {
        host.menu("潮汐设置", "网络连接", () -> {
            List<Entry> result = new ArrayList<>();
            List<WiredNetwork> networks = interfaces();
            if (networks.isEmpty()) {
                result.add(new Entry(R.drawable.ic_lan, "有线网络", "未连接 · 查看详情", this::ethernet));
            }
            for (WiredNetwork wired : networks) {
                String title = networks.size() == 1 ? "有线网络" : "有线网络 · " + wired.name;
                result.add(new Entry(R.drawable.ic_lan, title, wired.addresses.text(0), this::ethernet));
            }
            return result;
        });
    }

    private void ethernet() {
        host.menu("网络连接", "有线网络", () -> {
            List<Entry> rows = new ArrayList<>();
            for (WiredNetwork wired : interfaces()) {
                rows.add(new Entry(R.drawable.ic_lan, "网络接口", wired.name + " · 确定刷新", host::redraw));
                addPairs(rows, "IP 地址", wired.addresses);
                addPairs(rows, "网关", wired.gateways);
                addPairs(rows, "DNS", wired.dns);
            }
            if (rows.isEmpty()) rows.add(new Entry(R.drawable.ic_lan, "未连接网线", "重新检查", host::redraw));
            return rows;
        });
    }

    private void addPairs(List<Entry> rows, String name, WiredNetwork.Pair values) {
        for (int i = 0; i < values.rows(); i++) {
            String title = values.rows() > 1 ? name + " " + (i + 1) : name;
            String text = values.text(i);
            rows.add(new Entry(R.drawable.ic_dot, title, text,
                    () -> host.confirm(title, text, "知道了", () -> { })));
        }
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
                android.location.LocationManager locations = host.getSystemService(android.location.LocationManager.class);
                if (locations != null) {
                    boolean location = locations.isLocationEnabled();
                    entries.add(new Entry(R.drawable.ic_globe, "位置服务", "搜索附近蓝牙设备", location, () ->
                            host.confirm("位置服务", location ? "关闭后可能无法搜索蓝牙设备。" : "允许系统定位以便搜索蓝牙设备。",
                                    location ? "关闭" : "开启", () -> {
                                        try {
                                            Settings.Secure.putInt(host.getContentResolver(), "location_mode", location ? 0 : 3);
                                            host.refreshSoon();
                                        } catch (SecurityException denied) { host.tip("无法修改位置服务"); }
                                    })));
                }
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
