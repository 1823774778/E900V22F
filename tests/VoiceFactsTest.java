package com.e900v22f.suite;

import org.json.JSONObject;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.Signature;
import java.util.Base64;
import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;

final class VoiceFactsTest {
    static void check(boolean value) { if (!value) throw new AssertionError(); }
    static byte[] sign(KeyPair pair, String payload) throws Exception {
        byte[] body = payload.getBytes(StandardCharsets.UTF_8);
        Signature signer = Signature.getInstance("SHA256withRSA");
        signer.initSign(pair.getPrivate());
        signer.update(body);
        return new JSONObject().put("data", Base64.getEncoder().encodeToString(body))
                .put("signature", Base64.getEncoder().encodeToString(signer.sign())).toString().getBytes(StandardCharsets.UTF_8);
    }
    public static void main(String[] args) throws Exception {
        if (args.length > 0) {
            byte[] pub = java.nio.file.Files.readAllBytes(java.nio.file.Paths.get("app/src/main/assets/ota/release-public.der"));
            long clock = System.currentTimeMillis()/1000;
            JSONObject live = VoiceFacts.verify(java.nio.file.Files.readAllBytes(java.nio.file.Paths.get(args[0])),pub,clock);
            boolean weather = live.has("钦州"), news = live.has("news");
            check(weather || news);
            check(VoiceKnowledge.find(live.getJSONObject("cards"),"每日百科",clock,"GitHub") != null);
            if (weather) VoiceFacts.sunlight(live.getJSONObject("钦州"),"钦州",0,clock);
            if (weather) for (int day=0; day<3; day++) VoiceFacts.weather(live.getJSONObject("钦州"), "钦州", day, clock);
            if (news) VoiceFacts.news(live.getJSONArray("news"),clock,"中新网");
            System.out.println("Voice feed verified with production code, weather=" + weather + ", news=" + news);
            return;
        }
        long now = LocalDateTime.parse("2026-12-30T12:00").toEpochSecond(VoiceFacts.ZONE);
        check(!VoiceKnowledge.canAsk("删除文件") && !VoiceKnowledge.canAsk("打开设置然后关机"));
        check(VoiceKnowledge.canAsk("中国的首都是哪里？") && VoiceKnowledge.canAsk("怎么安装小模型？"));
        check(VoiceKnowledge.local("明天星期几",now).get(0).text.contains("星期四"));
        check(VoiceKnowledge.local("十二乘以三等于多少",now).get(0).text.equals("结果是36"));
        check(VoiceKnowledge.local("一百零二除以零",now).get(0).text.contains("不能"));
        check(VoiceKnowledge.local("3除以7",now).get(0).text.contains("约为"));
        JSONObject cards = new JSONObject(new String(java.nio.file.Files.readAllBytes(
                java.nio.file.Paths.get("app/src/main/assets/voice/cards.json")),StandardCharsets.UTF_8));
        for (String q : new String[]{"讲一个成语","静夜思","天空为什么是蓝色的","亡羊补牢是什么意思","生活小技巧","怎么更新系统"})
            check(VoiceKnowledge.find(cards,q,now,"本机") != null);
        check(VoiceKnowledge.find(cards,"打开静夜思",now,"本机") == null);
        JSONObject sample = new JSONObject("{\"current\":{\"time\":\"2026-12-30T11:45\",\"temperature_2m\":-3,\"weather_code\":2},"
                + "\"daily\":{\"time\":[\"2026-12-30\",\"2026-12-31\",\"2027-01-01\"],\"temperature_2m_min\":[-4,4,6],"
                + "\"temperature_2m_max\":[2,9,10],\"weather_code\":[2,61,95]}}");
        check(VoiceFacts.weather(sample, "钦州", 0, now).get(0).speech.contains("零下3"));
        check(VoiceFacts.weather(sample, "南宁", 1, now).get(0).text.equals("南宁明天小雨，4到9度"));
        check(VoiceFacts.weather(sample, "桂林", 2, now).get(0).text.startsWith("桂林后天雷阵雨"));
        String news = "news({\"data\":{\"list\":[{\"title\":\"今日新闻标题\",\"focus_date\":\"2026-12-30 11:30:00\"}]}});";
        check(VoiceFacts.directNews(news, now).get(0).text.equals("今日新闻标题"));
        UpdateTransferTest.reject(() -> VoiceFacts.directNews(news, now+100000));
        UpdateTransferTest.reject(() -> VoiceFacts.directNews("alert(1)", now));
        UpdateTransferTest.reject(() -> VoiceFacts.weather(sample, "钦州", 0, now+6000));
        KeyPairGenerator gen = KeyPairGenerator.getInstance("RSA");
        gen.initialize(3072);
        KeyPair pair = gen.generateKeyPair();
        byte[] key = pair.getPublic().getEncoded();
        String message = new JSONObject().put("generated", now).toString();
        byte[] envelope = sign(pair, VoiceFacts.DOMAIN + message);
        check(VoiceFacts.verify(envelope,key,now).getLong("generated") == now);
        UpdateTransferTest.reject(() -> VoiceFacts.verify(envelope,key,now+3601));
        UpdateTransferTest.reject(() -> VoiceFacts.verify(envelope,key,now-301));
        UpdateTransferTest.reject(() -> VoiceFacts.verify(sign(pair,message),key,now));
        JSONObject payload = new JSONObject(message).put("钦州",sample)
                .put("news",new org.json.JSONArray().put(new JSONObject().put("title","今天的新闻").put("at",now)));
        payload.put("cards",cards);
        byte[] feed = sign(pair, VoiceFacts.DOMAIN + payload);
        VoiceNetwork knowledge = new VoiceNetwork(key,true,(url,max) -> {
            if (VoiceNetwork.FAST.equals(url)) return sign(pair,"tampered");
            check(VoiceNetwork.RAW.equals(url));
            return feed;
        });
        check(VoiceKnowledge.find(knowledge.cards(now),"每日成语",now,"GitHub").get(0).source.endsWith("GitHub"));
        VoiceCommand weather = VoiceCommand.parse("今天天气怎么样");
        VoiceCommand headlines = VoiceCommand.parse("最近的新闻是什么");
        VoiceNetwork accelerated = new VoiceNetwork(key, true, (url,max) -> {
            check(VoiceNetwork.FAST.equals(url));
            return feed;
        });
        check(accelerated.query(weather, "钦州",now).get(0).text.startsWith("钦州今天"));
        VoiceNetwork direct = new VoiceNetwork(key,false,(url,max) -> {
            check(VoiceNetwork.RAW.equals(url));
            return feed;
        });
        check(direct.query(headlines, "钦州",now).get(0).source.startsWith("中新网"));
        VoiceNetwork fallback = new VoiceNetwork(key,true,(url,max) -> {
            if (VoiceNetwork.FAST.equals(url)) return sign(pair, "wrong");
            if (VoiceNetwork.RAW.equals(url)) throw new java.io.IOException();
            check(url.equals(VoiceNetwork.NEWS));
            return news.getBytes(StandardCharsets.UTF_8);
        });
        check(fallback.query(headlines,"钦州",now).get(0).source.startsWith("央视网"));
        VoiceNetwork slow = new VoiceNetwork(key,true,(url,max) -> {
            if (url.equals(VoiceNetwork.FAST)) Thread.sleep(20000);
            check(url.equals(VoiceNetwork.RAW));
            return feed;
        });
        check(slow.query(headlines,"钦州",now).get(0).text.equals("今天的新闻"));
        VoiceNetwork away = new VoiceNetwork(key,true,(url,max) -> {
            check(url.startsWith("https://api.open-meteo.com/v1/forecast?latitude=22.82&longitude=108.37&"));
            return sample.toString().getBytes(StandardCharsets.UTF_8);
        });
        check(away.query(VoiceCommand.parse("南宁市明天天气"),"钦州",now).get(0).text.startsWith("南宁明天"));
        VoiceNetwork cancelled = new VoiceNetwork(key,true,(url,max) -> {throw new AssertionError();});
        cancelled.cancel();
        UpdateTransferTest.reject(() -> cancelled.query(weather,"钦州",now));
        System.out.println("Passed signed voice data, freshness, news and weather checks");
    }
}
