package cn.tide.tv;

import android.view.InputDevice;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import cn.tide.tv.HarborActivity.Entry;

final class RemoteHelp {
    static void show(HarborActivity host, Shortcuts store) {
        host.menu("遥控与按键", "TV 键与遥控器检测", () -> {
            List<Entry> rows = new ArrayList<>();
            rows.add(new Entry(R.drawable.ic_signal, "检测实体 TV 键", "对比方向键与 TV 键", host::compareTv));
            rows.add(backup(host, store));
            rows.add(new Entry(R.drawable.ic_dot, "SK-RM9300 · 控制电视电源", "学习电视遥控器的红外码", () ->
                    host.confirm("让 TV 键控制电视", "两只遥控器的红外端近距离相对。长按 SK-RM9300 的 TV 键约 5 秒，"
                            + "看到指示灯进入学习状态后松开，再按原电视遥控器的电源键。学习结束后，对准电视短按 TV 测试。\n\n"
                            + "重新学习会覆盖旧码。请以背面说明为准。控制电视的红外信号通常不会在盒子的按键检测中出现。",
                            "知道了", () -> { })));
            rows.add(new Entry(R.drawable.ic_apps, "SK-RM9300 · 打开盒子应用", "学习盒子能识别的专用键", () ->
                    host.confirm("让 TV 键启动应用", "先用另一只兼容盒子的红外遥控器，在检测页找一个可绑定的闲置专用键。"
                            + "两只遥控器发射端相对，长按 TV 约 5 秒进入学习，再按该专用键。这会覆盖原电视电源码。\n\n"
                            + "对准盒子短按 TV。若显示其他专用键，返回并校准 TV 键，再到「按键绑定应用」选择应用。"
                            + "两个键会共用同一功能。没有合适的红外源时，可改用能被检测到的专用键。",
                            "开始检测", host::compareTv)));
            rows.add(new Entry(R.drawable.ic_tune, "校准 TV 键", "把识别到的专用键设为 TV 键", () -> host.calibrate(Shortcuts.TV)));
            rows.add(new Entry(R.drawable.ic_dot, "设备识别信息", "用于核对输入设备，不代表遥控器型号", () -> devices(host)));
            return rows;
        });
    }

    static Entry backup(HarborActivity host, Shortcuts store) {
        boolean enabled = store.doubleVoice();
        String status = !Shortcuts.TALK.equals(store.target(Shortcuts.MIC)) ? "请先将语音键绑定小潮"
                : store.target(Shortcuts.TV).isEmpty() ? "请先绑定 TV 键"
                : !KeyRelay.connected ? "需连接全局按键服务" : store.describe(store.target(Shortcuts.TV));
        return new Entry(R.drawable.ic_pad, "双击语音键代替 TV", status, enabled, () ->
                host.confirm("双击语音键代替 TV", enabled ? "关闭后，单击语音键会立即启动小潮。"
                        : "适用于 TV 键没有新事件的遥控器。需要全局按键服务，且语音键须绑定小潮。"
                        + "浮窗关闭时，快速按两次语音键执行 TV 绑定，单击会等约 0.3 秒再开始收音。"
                        + "\n\n可在「自定义按键 → 按键绑定应用」选择 TV 键的目标。不改变实体 TV 键的红外码。",
                        enabled ? "关闭" : "开启", () -> {
                            store.doubleVoice(!enabled);
                            host.redraw();
                        }));
    }

    private static void devices(HarborActivity host) {
        host.menu("TV 键与遥控器检测", "输入设备", () -> {
            List<Entry> rows = new ArrayList<>();
            for (int id : InputDevice.getDeviceIds()) {
                InputDevice device = InputDevice.getDevice(id);
                if (device == null || device.isVirtual()) continue;
                String details = String.format(Locale.ROOT, "VID %04x · PID %04x · sources 0x%x",
                        device.getVendorId(), device.getProductId(), device.getSources());
                rows.add(new Entry(R.drawable.ic_pad, device.getName(), details,
                        () -> host.confirm(device.getName(), details + "\n键盘类型 " + device.getKeyboardType(), "知道了", () -> { })));
            }
            if (rows.isEmpty()) rows.add(new Entry(R.drawable.ic_dot, "没有检测到实体输入设备", "请检查遥控器配对", () -> { }));
            return rows;
        });
    }

    private RemoteHelp() { }
}
