package cn.tide.tv;

import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;

import java.util.ArrayList;
import java.util.List;
import cn.tide.tv.HarborActivity.Entry;

final class HaloAccess {
    private final HarborActivity host;

    HaloAccess(HarborActivity host) { this.host = host; }

    void show() {
        host.access.invalidate();
        host.menu("应用管理", "HaloTV 权限", () -> {
            List<Entry> rows = new ArrayList<>();
            PackageManager pm = host.getPackageManager();
            try {
                PackageInfo app = pm.getPackageInfo(Device.HOME, PackageManager.GET_PERMISSIONS |
                        PackageManager.GET_SERVICES | PackageManager.GET_ACTIVITIES);
                WriteAccess.add(host, rows, app, null);
                boolean startup = pm.checkPermission("android.permission.RECEIVE_BOOT_COMPLETED", Device.HOME)
                        == PackageManager.PERMISSION_GRANTED;
                rows.add(status("接收开机广播", startup ? "已授权" : "未授权"));
                boolean secure = pm.checkPermission("android.permission.WRITE_SECURE_SETTINGS", Device.HOME)
                        == PackageManager.PERMISSION_GRANTED;
                rows.add(status("写入安全设置", secure ? "已授权" : "未授权"));
            } catch (PackageManager.NameNotFoundException missing) {
                rows.add(status("HaloTV", "未安装"));
            }
            return rows;
        });
    }

    private Entry status(String title, String state) {
        return new Entry(R.drawable.ic_dot, title, state + " · 只读",
                () -> host.tip("此权限由 Android 管理，潮汐仅可查看状态"));
    }

}
