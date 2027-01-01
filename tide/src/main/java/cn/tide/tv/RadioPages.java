package cn.tide.tv;

import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothDevice;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.net.ConnectivityManager;
import android.net.wifi.WifiManager;
import android.provider.Settings;

import java.util.ArrayList;
import java.util.List;

import cn.tide.tv.HarborActivity.Entry;

final class RadioPages {
    private final HarborActivity host;
    private final Runnable leaveUnavailable = this::leaveIfMissing;

    RadioPages(HarborActivity host) {
        this.host = host;
    }

    private final BroadcastReceiver changes = new BroadcastReceiver() {
        @Override public void onReceive(Context context, Intent intent) {
            host.refreshSoon();
        }
    };

    void resume() {
        IntentFilter filter = new IntentFilter(ConnectivityManager.CONNECTIVITY_ACTION);
        filter.addAction(BluetoothAdapter.ACTION_STATE_CHANGED);
        filter.addAction(BluetoothDevice.ACTION_BOND_STATE_CHANGED);
        filter.addAction(WifiManager.WIFI_STATE_CHANGED_ACTION);
        filter.addAction(android.hardware.usb.UsbManager.ACTION_USB_DEVICE_ATTACHED);
        filter.addAction(android.hardware.usb.UsbManager.ACTION_USB_DEVICE_DETACHED);
        host.registerReceiver(changes, filter);
    }

    void pause() {
        host.page.removeCallbacks(leaveUnavailable);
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
                    else Device.panel(host, Settings.ACTION_WIFI_SETTINGS);
                }));
                result.add(new Entry(R.drawable.ic_tune, "选择无线网络", "连接或管理已保存的网络",
                        () -> {
                            if (Device.wifi(host) != null) Device.panel(host, Settings.ACTION_WIFI_SETTINGS);
                            else host.redraw();
                        }));
            }
            return wiredEntries(result);
        });
    }

    private List<Entry> wiredEntries(List<Entry> result) {
        result.add(new Entry(R.drawable.ic_lan, "有线网络", "网络参数", () ->
                Device.panel(host, "android.settings.ETHERNET_SETTINGS")));
        result.add(new Entry(R.drawable.ic_globe, "更多连接设置", "打开原厂设置", () -> Device.original(host)));
        return result;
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
            entries.add(new Entry(R.drawable.ic_plus, "添加或管理设备", "进入系统配对页",
                    this::pairing));
            if (on) {
                try {
                    for (BluetoothDevice device : adapter.getBondedDevices()) {
                        String name = device.getName();
                        entries.add(new Entry(R.drawable.ic_bt, name == null ? "蓝牙设备" : name,
                                "已配对", this::pairing));
                    }
                } catch (RuntimeException unavailable) {
                    if (Device.bluetooth(host) != null) host.tip("请使用系统蓝牙设置管理配件");
                    else host.refreshSoon();
                }
            }
            return entries;
        });
    }

    private void pairing() {
        if (Device.bluetooth(host) == null) host.onBackPressed();
        else Device.panel(host, Settings.ACTION_BLUETOOTH_SETTINGS);
    }

    private void setBluetooth(boolean enable) {
        BluetoothAdapter adapter = Device.bluetooth(host);
        if (adapter == null) { host.onBackPressed(); return; }
        try {
            if (enable ? adapter.enable() : adapter.disable()) return;
        } catch (RuntimeException denied) {
            // Fall through to the vendor panel.
        }
        pairing();
    }
}
