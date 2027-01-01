package cn.tide.tv;

import org.json.JSONObject;
import org.junit.Test;

import static org.junit.Assert.assertEquals;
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
