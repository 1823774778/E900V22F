package cn.tide.tv;


import java.util.ArrayList;
import java.util.List;

import cn.tide.tv.HarborActivity.Entry;

final class Bindings {
    private final HarborActivity host;
    private final Shortcuts store;

    Bindings(HarborActivity activity, Shortcuts shortcuts) {
        host = activity;
        store = shortcuts;
    }

    String status() {
        if (KeyRelay.connected) return "全局服务已连接";
        return store.enabled() ? "等待按键服务连接" : "仅在潮汐设置中生效";
    }

    Entry voiceEntry() {
        if (!Shortcuts.TALK.equals(store.target(Shortcuts.MIC))) {
            return new Entry(R.drawable.ic_voice, "语音键与浮窗", "语音键已另作绑定", () ->
                    options(Shortcuts.MIC, "语音键", "遥控与按键"));
        }
        if (!store.enabled()) {
            return new Entry(R.drawable.ic_voice, "语音键与浮窗", "开启全局按键服务", this::toggle);
        }
        String note = KeyRelay.connected ? "点按语音键展开小潮" : "等待按键服务连接";
        return new Entry(R.drawable.ic_voice, "语音键与浮窗", note, this::show);
    }

    void show() {
        host.menu("遥控与按键", "自定义按键", () -> {
            List<Entry> entries = new ArrayList<>();
            entries.add(new Entry(R.drawable.ic_apps, "按键绑定应用", "选择按键和启动应用", this::appKeys));
            entries.add(shortcut(Shortcuts.TV, R.drawable.ic_media));
            entries.add(new Entry(R.drawable.ic_media, "测试 TV 键绑定", store.describe(store.target(Shortcuts.TV)), () -> {
                String target = store.target(Shortcuts.TV);
                if (target.isEmpty()) host.tip("请先绑定 TV 键");
                else store.perform(target);
            }));
            entries.add(shortcut(Shortcuts.MIC, R.drawable.ic_mic));
            entries.add(new Entry(R.drawable.ic_pad, "主页键", "返回默认桌面 · 点按测试", () -> store.perform(Shortcuts.HOME)));
            entries.add(new Entry(R.drawable.ic_plus, "学习新按键", "按一次遥控器专用键", () -> host.capture(false)));
            entries.add(new Entry(R.drawable.ic_signal, "按键检测", "查看键值、扫描码和设备", () -> host.capture(true)));
            entries.add(new Entry(R.drawable.ic_pad, "TV 键与遥控器检测", "电视学习键说明和输入设备识别", () -> RemoteHelp.show(host, store)));
            entries.add(new Entry(R.drawable.ic_tune, "校准 TV 和主页键", "专用键上报错误时使用", this::calibration));
            entries.add(new Entry(R.drawable.ic_globe, "全局按键服务", status(), store.enabled(), this::toggle));
            for (String id : store.learned()) entries.add(shortcut(id, R.drawable.ic_pad));
            return entries;
        });
    }

    private void calibration() {
        host.menu("自定义按键", "按键校准", () -> {
            List<Entry> choices = new ArrayList<>();
            choices.add(new Entry(R.drawable.ic_media, "校准 TV 键", "沿用 TV 键的应用绑定",
                    () -> host.calibrate(Shortcuts.TV)));
            choices.add(new Entry(R.drawable.ic_pad, "校准主页键", "返回默认桌面",
                    () -> host.calibrate(Shortcuts.HOME)));
            choices.add(new Entry(R.drawable.ic_remove, "恢复默认键码", "保留已绑定的应用", () ->
                    host.confirm("恢复默认键码", "清除 TV 和主页的附加键码？", "恢复", () -> {
                        store.alias(Shortcuts.TV, "");
                        store.alias(Shortcuts.HOME, "");
                        host.tip("已恢复");
                    })));
            return choices;
        });
    }

    private void appKeys() {
        host.menu("自定义按键", "按键绑定应用", () -> {
            List<Entry> keys = new ArrayList<>();
            keys.add(appKey(Shortcuts.TV, R.drawable.ic_media));
            keys.add(appKey(Shortcuts.MIC, R.drawable.ic_mic));
            keys.add(new Entry(R.drawable.ic_plus, "按下其他专用键", "学习后直接选择应用", host::captureAppKey));
            keys.add(new Entry(R.drawable.ic_globe, "全局按键服务", status(), store.enabled(), this::toggle));
            for (String key : store.learned()) keys.add(appKey(key, R.drawable.ic_pad));
            return keys;
        });
    }

    private Entry appKey(String id, int icon) {
        String title = store.title(id);
        return new Entry(icon, title, store.describe(store.target(id)), () -> pickApp(id, title, title));
    }

    void pickApp(String id, String title, String caption) {
        int origin = host.depth();
        host.menu(caption, "选择应用", () -> {
            List<Entry> list = new ArrayList<>();
            String assigned = store.target(id);
            if (assigned.startsWith(Shortcuts.APP)) {
                list.add(new Entry(R.drawable.ic_check, "测试启动", store.describe(assigned), () -> store.perform(assigned)));
                list.add(new Entry(R.drawable.ic_remove, "解除绑定", title, () -> commit(origin, id, title, "")));
            }
            for (Device.App app : Device.apps(host)) {
                String target = Shortcuts.APP + app.packageName;
                list.add(new Entry(R.drawable.ic_apps, app.name, assigned.equals(target) ? "已绑定" : app.packageName,
                        () -> commit(origin, id, title, target)));
            }
            return list;
        });
    }

    private Entry shortcut(String id, int icon) {
        String label = store.title(id);
        return new Entry(icon, label, store.describe(store.target(id)), () -> options(id, label, "自定义按键"));
    }

    private void toggle() {
        boolean next = !store.enabled();
        String title = next ? "开启全局按键服务" : "关闭全局按键服务";
        String body = next ? "允许潮汐在其他应用中响应绑定键。点按绑定小潮的按键会在当前画面左下角展开浮窗并收音，按返回关闭。"
                : "快捷键将仅在潮汐设置和助手内生效，已保存的绑定会保留。";
        host.confirm(title, body, next ? "开启" : "关闭", () -> {
            if (!store.configure(next)) host.tip("全局按键服务切换失败，请检查固件权限");
            host.refreshSoon();
        });
    }

    void options(String id, String title, String details) {
        int origin = host.depth();
        host.menu(details, title + "的功能", () -> {
            List<Entry> entries = new ArrayList<>();
            String assigned = store.target(id);
            entries.add(new Entry(R.drawable.ic_apps, "打开应用", "选择已安装的应用",
                    () -> pickApp(id, title, title)));
            entries.add(new Entry(R.drawable.ic_pad, "返回默认桌面", "主页功能",
                    () -> commit(origin, id, title, Shortcuts.HOME)));
            entries.add(new Entry(R.drawable.ic_voice, "唤醒小潮助手", "点按展开语音浮窗",
                    () -> commit(origin, id, title, Shortcuts.TALK)));
            entries.add(new Entry(R.drawable.ic_tune, "打开设置页", "网络、影音或设置首页", () ->
                    host.menu(title, "选择设置页", () -> {
                        List<Entry> list = new ArrayList<>();
                        for (String target : new String[]{Shortcuts.PANEL, Shortcuts.NETWORK, Shortcuts.AUDIO}) {
                            list.add(new Entry(R.drawable.ic_tune, store.describe(target), "绑定到" + title,
                                    () -> commit(origin, id, title, target)));
                        }
                        return list;
                    })));
            if (!assigned.isEmpty()) {
                entries.add(new Entry(R.drawable.ic_check, "测试当前绑定", store.describe(assigned),
                        () -> store.perform(assigned)));
                entries.add(new Entry(R.drawable.ic_remove, "解除绑定", store.describe(assigned),
                        () -> commit(origin, id, title, "")));
            }
            return entries;
        });
    }

    private void commit(int origin, String id, String title, String destination) {
        String summary = title + "   →   " + store.describe(destination);
        host.confirm(destination.isEmpty() ? "解除绑定" : "保存快捷键", summary, "确定", () -> {
            store.save(id, title, destination);
            host.returnTo(origin);
            if (destination.startsWith(Shortcuts.APP) && !store.enabled()) toggle();
            else host.tip("已保存");
        });
    }
}
