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
        long now = LocalDateTime.parse("2026-12-30T12:00").toEpochSecond(VoiceFacts.ZONE);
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
        System.out.println("Passed signed voice data, freshness, news and weather checks");
    }
}
