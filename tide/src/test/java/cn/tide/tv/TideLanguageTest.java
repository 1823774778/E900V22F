package cn.tide.tv;

import org.json.JSONObject;
import org.junit.Test;

import java.time.Instant;
import java.util.Arrays;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

public final class TideLanguageTest {
    private final TideLanguage model = new TideLanguage();

    @Test public void speechSpacingAndLocalQuestions() {
        assertEquals("打开小白文件管理器", TideLanguage.clean("小潮 帮我 打开 小白 文件管理器。"));
        assertEquals(TideLanguage.Topic.TIME, model.infer("现在 几点 了？"));
        assertEquals(TideLanguage.Topic.NETWORK, model.infer("检查网络"));
        assertEquals(TideLanguage.Topic.SPACE, model.infer("还剩多少空间"));
        assertEquals(TideLanguage.Topic.SOFTER, model.infer("调小音量"));
        assertEquals(TideLanguage.Topic.LOUDER, model.infer("声音大一点"));
        assertEquals(TideLanguage.Topic.HELP, model.infer("不要调大音量"));
        assertEquals(TideLanguage.Topic.KNOWLEDGE, model.infer("什么是恒星"));
    }

    @Test public void cityAndDayAreIndependent() {
        assertEquals(TideLanguage.Topic.WEATHER, model.infer("杭州明天要不要带伞"));
        assertEquals("杭州", Forecast.place("杭州明天会下雨吗", "北京"));
        assertEquals("昆明", Forecast.place("昆明今天的天气", ""));
        assertEquals(0, Forecast.day("昆明今天天气"));
        assertEquals(1, Forecast.day("那明天呢"));
        assertEquals(2, Forecast.day("后天呢"));
        assertEquals("杭州", Forecast.place("明天呢", "杭州"));
        assertEquals("", Forecast.place("天气怎么样", ""));
    }

    @Test public void brokenAudioDoesNotBecomeAQuestion() {
        for (String fragment : Arrays.asList("", " 真 ", "嗯啊", "小潮", "请 帮我 打开", "怎么样"))
            assertTrue(fragment, TideLanguage.fragment(TideLanguage.clean(fragment)));
        String question = TideLanguage.clean("今天 天气 怎么样？");
        assertFalse(TideLanguage.fragment(question));
        assertEquals(TideLanguage.Topic.WEATHER, model.infer(question));
        assertEquals("钦州", Forecast.place(question, "钦州"));
        assertEquals("钦州", Forecast.place("今天气怎么样", "钦州"));
        assertEquals("杭州", Forecast.place("杭州明天气如何", "钦州"));
        assertEquals("", Forecast.place(question, ""));
        assertEquals(TideLanguage.Topic.WEATHER, model.infer("请帮我查一查明天天气"));
        assertEquals("苏州", Forecast.place("查一查苏州明天天气", "杭州"));
        assertEquals(TideLanguage.Topic.KNOWLEDGE, model.infer("什么是天气预报"));
    }

    @Test public void onlyExplicitDeviceCommandsPerformActions() {
        assertEquals("小白", TideLanguage.destination(TideLanguage.clean("小潮，请帮我打开一下小白吧")));
        assertEquals("桌面", TideLanguage.destination("返回主页"));
        assertEquals("桌面", TideLanguage.destination("主页"));
        assertEquals("潮汐设置", TideLanguage.destination("潮汐设置"));
        assertEquals("设置", TideLanguage.destination("把设置打开"));
        assertEquals("网络设置", TideLanguage.destination("进入网络设置"));
        assertNull(TideLanguage.destination("如何打开小白"));
        assertNull(TideLanguage.destination("别打开设置"));
        assertEquals(TideLanguage.Topic.SOFTER, model.infer("请把声音调小一点"));
        assertEquals(TideLanguage.Topic.LOUDER, model.infer("把音量调高一点吧"));
        assertEquals(TideLanguage.Topic.LOUDER, model.infer("大声一点"));
        assertEquals(TideLanguage.Topic.SOFTER, model.infer("调低一点音量"));
        assertEquals(TideLanguage.Topic.SOFTER, model.infer("声音太大了"));
        assertEquals(TideLanguage.Topic.LOUDER, model.infer("声音太小了"));
        assertEquals(TideLanguage.Topic.HELP, model.infer("请你不要把音量调高"));
        assertEquals(TideLanguage.Topic.KNOWLEDGE, model.infer("教我怎么调大音量"));
        assertEquals(TideLanguage.Topic.KNOWLEDGE, model.infer("为什么声音小"));
    }

    @Test public void ambiguousAppNamesNeverSelectTheFirstInstalledPackage() {
        Device.App one = new Device.App("影视", "tv.one", false);
        Device.App two = new Device.App("影视 TV", "tv.two", false);
        Device.App duplicate = new Device.App("影视", "tv.three", false);
        List<Device.App> apps = Arrays.asList(two, one);
        assertEquals(Arrays.asList(one), TideLanguage.matchingApps("影视", apps));
        assertEquals(Arrays.asList(two), TideLanguage.matchingApps("影视tv", apps));
        assertEquals(Arrays.asList(two), TideLanguage.matchingApps("tv", apps));
        assertEquals(2, TideLanguage.matchingApps("影视", Arrays.asList(one, two, duplicate)).size());
        assertEquals(2, TideLanguage.matchingApps("影视", Arrays.asList(two,
                new Device.App("家庭影视", "tv.home", false))).size());
        assertTrue(TideLanguage.matchingApps("影", apps).isEmpty());
        assertTrue(TideLanguage.matchingApps("", apps).isEmpty());
    }

    @Test public void cachedWeatherStaysWithTheSameCityAndLocalDate() throws Exception {
        JSONObject data = new JSONObject("{\"timezone\":\"Asia/Shanghai\",\"daily\":{"
                + "\"weather_code\":[0,63,1],\"temperature_2m_min\":[10,6,3],"
                + "\"temperature_2m_max\":[16,11,10],\"precipitation_probability_max\":[10,75,15]}}");
        long now = Instant.parse("2026-12-31T15:58:00Z").toEpochMilli();
        Forecast.Recent recent = new Forecast.Recent("杭州", "杭州市", data, now);
        assertTrue(recent.get("杭州", 1, now + 1000).contains("杭州市明天有雨"));
        assertTrue(recent.get("杭州", 2, now + 2000).contains("后天多云"));
        assertNull(recent.get("杭州", 0, now + 120_000));
        assertNull(recent.get("苏州", 0, now));
        assertNull(recent.get("杭州", 0, now - 1));
        long noon = now - 12 * 3600_000L;
        assertNull(new Forecast.Recent("杭州", "杭州", data, noon).get("杭州", 0, noon + 600_000));
    }

    @Test public void forecastUsesTheRequestedDay() throws Exception {
        JSONObject data = new JSONObject("{\"weather_code\":[0,63],\"temperature_2m_min\":[10,6],"
                + "\"temperature_2m_max\":[16,11],\"precipitation_probability_max\":[10,75]}");
        String text = Forecast.describe("杭州", 1, data);
        assertTrue(text.contains("杭州明天有雨"));
        assertTrue(text.contains("6 至 11°C"));
        assertTrue(text.contains("75%"));
        assertTrue(text.contains("带伞"));
    }
}
