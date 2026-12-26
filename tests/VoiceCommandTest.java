package com.e900v22f.suite;

import static com.e900v22f.suite.VoiceCommand.Action.*;

/** Plain JVM regression coverage without a microphone, Android or network. */
final class VoiceCommandTest {
    private static int checks;

    public static void main(String[] args) {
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
        expect("打开系统更新", UPDATE, "");
        expect("打开Netflix", OPEN, "netflix");
        for (String text : new String[]{"音量调到一百零五", "音量101%", "打开重启", "安装某应用",
                "打开固件更新然后重启", "打开恢复出厂设置", "不要静音", "", "  "}) {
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
