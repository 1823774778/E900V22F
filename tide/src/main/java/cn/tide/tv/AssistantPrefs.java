package cn.tide.tv;

import android.content.Context;
import android.content.SharedPreferences;

final class AssistantPrefs {
    static final String ONLINE_NOTICE = "查询天气会向 Open-Meteo 发送城市名和城市坐标，百科问答会向维基百科发送问题文字。语音在本机识别。可随时在「语音与模型」关闭。";
    private AssistantPrefs() {}
    private static SharedPreferences store(Context c) {
        return c.getSharedPreferences(Device.PREFS, Context.MODE_PRIVATE);
    }

    static boolean online(Context c) { return store(c).getBoolean("networkAnswers", false); }
    static void online(Context c, boolean on) { store(c).edit().putBoolean("networkAnswers", on).apply(); }
    static boolean spoken(Context c) { return store(c).getBoolean("readAnswers", true); }
    static void spoken(Context c, boolean on) { store(c).edit().putBoolean("readAnswers", on).apply(); }
    static String city(Context c) { return store(c).getString("forecastPlace", ""); }
    static void city(Context c, String name) { store(c).edit().putString("forecastPlace", name).apply(); }
    static void askOnline(SeaActivity activity, Runnable accepted) {
        activity.confirm("开启联网问答", ONLINE_NOTICE, "开启", () -> {
            online(activity, true);
            accepted.run();
        });
    }
}
