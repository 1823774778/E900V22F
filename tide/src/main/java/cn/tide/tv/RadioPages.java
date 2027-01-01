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
    private final WifiManager wifi;
    private final BluetoothAdapter adapter = BluetoothAdapter.getDefaultAdapter();

    RadioPages(HarborActivity host) {
        this.host = host;
        wifi = host.getApplicationContext().getSystemService(WifiManager.class);
    }

    private final BroadcastReceiver changes = new BroadcastReceiver() {
        @Override public void onReceive(Context context, Intent intent) { host.refreshSoon(); }
    };

    void resume() {
        IntentFilter filter = new IntentFilter(ConnectivityManager.CONNECTIVITY_ACTION);
        filter.addAction(BluetoothAdapter.ACTION_STATE_CHANGED);
        filter.addAction(BluetoothDevice.ACTION_BOND_STATE_CHANGED);
        filter.addAction(WifiManager.WIFI_STATE_CHANGED_ACTION);
        host.registerReceiver(changes, filter);
    }

    void pause() { host.unregisterReceiver(changes); }

    void network() {
        host.menu("潮汐设置", "网络连接", () -> {
            List<Entry> result = new ArrayList<>();
            result.add(new Entry(R.drawable.ic_signal, Device.connection(host), Device.address(host), host::redraw));
            if (wifi != null) {
                boolean enabled = wifi.isWifiEnabled();
                result.add(new Entry(R.drawable.ic_network, "无线网络", enabled ? "已开启" : "已关闭", enabled, () -> {
                    try {
                        if (wifi.setWifiEnabled(!enabled)) return;
                    } catch (SecurityException unavailable) {
                        // Newer systems manage this from the system panel.
                    }
                    Device.panel(host, Settings.ACTION_WIFI_SETTINGS);
                }));
                result.add(new Entry(R.drawable.ic_tune, "选择无线网络", "连接或管理已保存的网络",
                        () -> Device.panel(host, Settings.ACTION_WIFI_SETTINGS)));
            }
            result.add(new Entry(R.drawable.ic_lan, "有线网络", "网络参数", () ->
                    Device.panel(host, "android.settings.ETHERNET_SETTINGS")));
            result.add(new Entry(R.drawable.ic_globe, "更多连接设置", "打开原厂设置", () -> Device.original(host)));
            return result;
        });
    }

    void bluetooth() {
        host.menu("遥控与按键", "蓝牙与配件", () -> {
            List<Entry> entries = new ArrayList<>();
            boolean on = Device.bluetoothOn();
            if (adapter != null) entries.add(new Entry(R.drawable.ic_bt, "蓝牙", on ? "已开启" : "已关闭", on, () -> {
                if (on) host.confirm("关闭蓝牙", "蓝牙遥控器也会断开，请准备其他输入设备。", "关闭", () -> setBluetooth(false));
                else setBluetooth(true);
            }));
            entries.add(new Entry(R.drawable.ic_plus, "添加或管理设备", "进入系统配对页",
                    () -> Device.panel(host, Settings.ACTION_BLUETOOTH_SETTINGS)));
            if (on) {
                try {
                    for (BluetoothDevice device : adapter.getBondedDevices()) {
                        String name = device.getName();
                        entries.add(new Entry(R.drawable.ic_bt, name == null ? "蓝牙设备" : name,
                                "已配对", () -> Device.panel(host, Settings.ACTION_BLUETOOTH_SETTINGS)));
                    }
                } catch (SecurityException unavailable) {
                    host.tip("请使用系统蓝牙设置管理配件");
                }
            }
            return entries;
        });
    }

    private void setBluetooth(boolean enable) {
        try {
            if (enable ? adapter.enable() : adapter.disable()) return;
        } catch (SecurityException denied) {
            // Fall through to the vendor panel.
        }
        Device.panel(host, Settings.ACTION_BLUETOOTH_SETTINGS);
    }
}
