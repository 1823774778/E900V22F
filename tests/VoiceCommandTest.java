package com.e900v22f.suite;

import static com.e900v22f.suite.VoiceCommand.Action.*;

/** Plain JVM regression coverage without a microphone, Android or network. */
final class VoiceCommandTest {
    private static int checks;

    public static void main(String[] args) {
        expect("明天几点日出", SUN, "1");
        expect("南宁今天日落是几点", SUN, "0南宁");
        expect("今天天气怎么样？", WEATHER, "0");
        expect("请帮我查一下明天钦州的天气", WEATHER, "1钦州");
        expect("南宁后天会下雨吗", WEATHER, "2南宁");
        expect("今天会不会下雨", WEATHER, "0");
        expect("最近的新闻是什么？", NEWS, "");
        expect("给我播报一下最新新闻", NEWS, "");
        expect("今天有什么新闻", NEWS, "");
        expect("别播报新闻", UNKNOWN, "");
        expect("明天天气怎么样然后重启", UNKNOWN, "");
        expect("打开天气", OPEN, "天气");
        expect("打开新闻", OPEN, "新闻");
        expect("昨天的天气", UNKNOWN, "");
        expect("返回。", EXIT, "");
        expect("请帮我打开桌面", HOME, "");
        expect("打开 Wi-Fi 设置", WIFI, "");
        expect("进入蓝牙设置", BLUETOOTH, "");
        expect("声音调到百分之三十", LEVEL, "30");
        expect("媒体音量设置为一百", LEVEL, "100");
        expect("音量调到 0%", LEVEL, "0");
        expect("音量调到百分之二十三", LEVEL, "23");
        expect("音量大一点", RAISE, "");
        expect("取消静音", UNMUTE, "");
        expect("打开应用管理", APPS, "");
        expect("打开显示设置", DISPLAY, "");
        expect("打开Netflix", OPEN, "netflix");
        expect("打开播放器", OPEN, "播放器");
        expect("打开新闻联播", OPEN, "新闻联播");
        expect("打开𠮷祥", OPEN, "𠮷祥");
        expect("打开😀😀", UNKNOWN, "");
        expect("打开 MX 播放器", OPEN, "mx播放器");
        expect("音量调百分之三十", LEVEL, "30");
        expect("音量调到百分之百", LEVEL, "100");
        expect("请你帮我把声音调小一点", LOWER, "");
        expect("麻烦帮我调大音量", RAISE, "");
        expect("我想打开一下系统设置", SETTINGS, "");
        expect("打开位置信息", LOCATION, "");
        expect("打开媒体音量", SOUND, "");
        expect("将电视音量调至百分之九十九", LEVEL, "99");
        expect("帮我把音量调到百分之三十五", LEVEL, "35");
        expect("音量调到１００％", LEVEL, "100");
        expect("打开 Ｂ 站", OPEN, "b站");
        expect("启动 C C T V 5", OPEN, "cctv5");
        expect("麻烦打开爱奇艺吧", OPEN, "爱奇艺");
        expect("切换到腾讯视频", OPEN, "腾讯视频");
        expect("开始听写", DICTATE, "");
        expect("听写", DICTATE, "");
        expect("打开日期与时间", DATE, "");
        expect("打开无障碍服务", ACCESS, "");
        expect("打开默认桌面", HOMES, "");
        expect("打开存储空间", STORAGE, "");
        expect("暂停播放", PAUSE, "");
        expect("继续播放", PLAY, "");
        expect("下一集", NEXT, "");
        expect("上一首", PREVIOUS, "");
        expect("打开电视桌面", HALOTV, "");
        expect("帮我打开 Halo TV", HALOTV, "");
        expect("打开哈喽电视", HALOTV, "");
        expect("打开桌面设置", HALO_SETTINGS, "");
        expect("打开 HaloTV 桌面设置", HALO_SETTINGS, "");
        expect("不要打开 HaloTV", UNKNOWN, "");
        expect("你好，帮我返回首页", HOME, "");
        for (String text : new String[]{"音量调到一百零五", "音量101%", "打开重启", "安装某应用",
                "打开固件更新然后重启", "打开恢复出厂设置", "不要静音", "", "  ", null,
                "打开系统更新", "检查更新", "固件更新", "打开系统升级", "请不要打开系统更新", "打开设置然后静音", "打开应用并且删除", "打开设置，开始安装", "打开设置再打开电视",
                "打开系统更新安装", "帮我刷机", "关闭电视", "取消请请缨", "打开[unk]", "打开../设置", "我要重启", "不要暂停",
                "打开市场&关机", "打开应用商店卸载", "打开系统更新/安装", "打开电视再重启", "打开设置。暂停", "调到百分之十",
                "音量调到百", "打开视频并播放", "打开播放器然后暂停"}) {
            expect(text, UNKNOWN, "");
        }
        System.out.println("VoiceCommand checks passed: " + checks);
    }

    private static void expect(String input, VoiceCommand.Action action, String argument) {
        VoiceCommand actual = VoiceCommand.parse(input);
        if (actual.action != action || !argument.equals(actual.argument)) {
            throw new AssertionError(input + " -> " + actual.action + "/" + actual.argument);
        }
        checks++;
    }
}
