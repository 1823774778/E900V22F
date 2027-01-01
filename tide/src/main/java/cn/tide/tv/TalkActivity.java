package cn.tide.tv;

import android.Manifest;
import android.content.Context;
import android.content.Intent;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.os.Bundle;
import android.speech.tts.TextToSpeech;
import android.view.KeyEvent;
import android.view.View;
import android.widget.TextView;

import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public final class TalkActivity extends SeaActivity implements KeyRelay.Window, Microphone.Listener {
    private static final String LISTEN = "cn.tide.tv.LISTEN";
    private static final String LOCAL = "本机回答";
    private final TideLanguage model = new TideLanguage();
    private final ExecutorService requests = Executors.newSingleThreadExecutor();
    private Microphone mic;
    private Forecast task;
    private TextToSpeech speaker;
    private boolean voiceReady, foreground, autoStart, preparing, speechChecked;
    private String previousCity = "";
    private String pendingSpeech;
    private Shortcuts buttons;
    private TextView question, answer, source;
    private Ripple ripple;

    static boolean open(Context context, boolean start) {
        Intent entry = new Intent(context, TalkActivity.class);
        if (start) entry.setAction(LISTEN);
        return Device.start(context, entry);
    }

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        buttons = new Shortcuts(this);
        autoStart = state == null && LISTEN.equals(getIntent().getAction());
        if (AssistantPrefs.spoken(this)) {
            speaker = new TextToSpeech(this, code -> page.post(() -> {
                if (speaker == null) return;
                speechChecked = true;
                voiceReady = code == TextToSpeech.SUCCESS && speaker.setLanguage(Locale.CHINA) >= 0;
                if (foreground && pendingSpeech != null) speak(pendingSpeech);
            }));
        }
        idle();
    }

    private void idle() {
        draw("你好，我是小潮", "试试说「现在几点了」或「杭州明天会下雨吗」", "语音在本机识别", "开始说话");
    }

    private void draw(String prompt, String text, String credit, String action) {
        fresh(0xa013132b);
        masthead("小潮助手", R.drawable.ic_voice);
        ripple = put(page, new Ripple(this), 370, 164, 860, 159);
        question = centered(prompt, 34, 336, 66, ACCENT, false);
        answer = centered(text, text.length() > 35 ? 33 : 44, 413, 153, WHITE, true);
        answer.setSingleLine(false);
        answer.setMaxLines(3);
        answer.setLineSpacing(6, 1);
        source = centered(credit, 23, 578, 49, MUTED, false);
        View primary = pill(532, 682, 252, R.drawable.ic_mic, action, this::microphone);
        pill(810, 682, 258, R.drawable.ic_keyboard, "文字提问", this::type);
        hints("左右键   选择       确定   操作       返回   退出", AssistantPrefs.online(this) ? "联网问答已开启" : "离线模式");
        primary.requestFocus();
        primary.getOnFocusChangeListener().onFocusChange(primary, true);
    }

    @Override protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        if (LISTEN.equals(intent.getAction())) {
            if (foreground) microphone();
            else autoStart = true;
        }
    }

    @Override protected void onResume() {
        super.onResume();
        foreground = true;
        KeyRelay.attach(this);
        if (autoStart) {
            autoStart = false;
            microphone();
        }
    }

    @Override protected void onPause() {
        foreground = false;
        KeyRelay.detach(this);
        boolean busy = mic != null || task != null;
        stopWork();
        if (busy) idle();
        super.onPause();
    }

    @Override protected void onDestroy() {
        stopWork();
        requests.shutdownNow();
        if (speaker != null) speaker.shutdown();
        speaker = null;
        super.onDestroy();
    }

    private void stopWork() {
        preparing = false;
        pendingSpeech = null;
        if (speaker != null) speaker.stop();
        if (mic != null) mic.cancel();
        if (task != null) task.stop();
        mic = null;
        task = null;
    }

    @Override public boolean dispatchKeyEvent(KeyEvent event) {
        if (KeyRelay.route(this, buttons, event)) return true;
        return super.dispatchKeyEvent(event);
    }

    @Override public boolean observing() { return false; }
    @Override public void inspect(Shortcuts.Stroke stroke) {}
    @Override public void connectionChanged() {}

    @Override public boolean microphone() {
        if (!foreground || !Device.unlocked(this)) return true;
        if (mic != null) {
            if (preparing) {
                stopWork();
                idle();
                return true;
            }
            mic.end();
            return true;
        }
        stopWork();
        permission(Manifest.permission.RECORD_AUDIO, () -> {
            if (!foreground) {
                autoStart = true;
                return;
            }
            if (!Device.unlocked(this)) return;
            preparing = true;
            draw("正在准备", "加载本地中文识别模型…", "首次使用需要释放模型文件", "结束收音");
            mic = new Microphone(this, this);
            mic.begin();
        });
        return true;
    }

    @Override public void listening(String device) {
        preparing = false;
        question.setText("正在聆听");
        answer.setText("请说话…");
        source.setText(device + "   ·   最长 12 秒");
    }

    @Override public void partial(String text, float intensity) {
        ripple.height = intensity;
        ripple.invalidate();
        if (!text.isEmpty()) answer.setText(text.replace(" ", ""));
    }

    @Override public void finished(String words, String error) {
        mic = null;
        preparing = false;
        if (error.isEmpty()) respond(words.replace(" ", ""));
        else draw("收音提示", error, "可在「语音与模型」切换输入设备", "再试一次");
    }

    private void type() {
        stopWork();
        idle();
        textEntry("输入问题或指令", "", this::respond);
    }

    private void speak(String text) {
        if (!AssistantPrefs.spoken(this)) return;
        if (speaker == null || (!voiceReady && speechChecked)) {
            pendingSpeech = null;
            source.append("   ·   本机暂无中文朗读引擎");
            return;
        }
        pendingSpeech = voiceReady ? null : text;
        if (voiceReady) speaker.speak(text, TextToSpeech.QUEUE_FLUSH, null, "tide");
    }

    private void reply(String prompt, String text, String credit) {
        draw(prompt, text, credit, "继续提问");
        speak(text);
    }

    private void respond(String prompt) {
        stopWork();
        String query = TideLanguage.clean(prompt);
        if (query.isEmpty()) { idle(); return; }
        if (query.startsWith("打开") || query.startsWith("启动")) {
            previousCity = "";
            openNamed(prompt, query.substring(2));
            return;
        }
        if (!previousCity.isEmpty() && query.matches("(那)?(今天|明天|后天)(呢|怎么样)?")) {
            lookup(prompt, query, previousCity);
            return;
        }
        previousCity = "";
        TideLanguage.Topic topic = model.infer(query);
        switch (topic) {
            case TIME:
                reply(prompt, new SimpleDateFormat("M月d日 EEEE，HH:mm", Locale.CHINA).format(new Date()), LOCAL);
                break;
            case NETWORK:
                reply(prompt, Device.connection(this) + "   ·   " + Device.address(this), LOCAL);
                break;
            case SPACE:
                reply(prompt, "本机还有 " + Device.free(this) + " 可用空间。", LOCAL);
                break;
            case SOFTER:
            case LOUDER:
                int change = topic == TideLanguage.Topic.LOUDER ? 10 : -10;
                int level = Math.max(0, Math.min(100, Device.percent(this) + change));
                draw(prompt, "调整媒体音量", LOCAL, "继续提问");
                confirm("调整媒体音量", "将音量调整到约 " + level + "%？", "调整", () ->
                        reply(prompt, "当前媒体音量 " + Device.volume(this, level) + "%。", LOCAL));
                break;
            case WEATHER:
                String city = Forecast.place(query, AssistantPrefs.city(this));
                if (city.isEmpty()) reply(prompt, "请带上城市名，例如「杭州明天天气怎么样」", LOCAL);
                else lookup(prompt, query, city);
                break;
            case KNOWLEDGE:
                lookup(prompt, query, "");
                break;
            default:
                reply(prompt, "我可以打开应用、调整音量、查天气和查百科。", LOCAL);
        }
    }

    private void openNamed(String prompt, String name) {
        if ("设置".equals(name) || "网络设置".equals(name) || "声音设置".equals(name)) {
            String route = "设置".equals(name) ? Shortcuts.PANEL
                    : "网络设置".equals(name) ? Shortcuts.NETWORK : Shortcuts.AUDIO;
            buttons.perform(route);
            return;
        }
        for (Device.App app : Device.apps(this)) {
            if (TideLanguage.clean(app.name).equals(name) || (app.packageName.equals(Device.FILES)
                    && ("小白".equals(name) || "文件管理器".equals(name)))) {
                draw(prompt, app.name, "等待确认", "继续提问");
                confirm("打开应用", app.name, "打开", () -> {
                    if (!Device.open(this, app.packageName)) tip("应用暂时无法打开");
                });
                return;
            }
        }
        reply(prompt, "没有匹配到应用，请说出应用的完整名称。", LOCAL);
    }

    private void lookup(String prompt, String query, String city) {
        if (!AssistantPrefs.online(this)) {
            draw(prompt, "需要联网查询", "可在语音与模型中管理联网权限", "继续提问");
            AssistantPrefs.askOnline(this, () -> lookup(prompt, query, city));
            return;
        }
        boolean weather = !city.isEmpty();
        int day = Forecast.day(query);
        String credit = weather ? "天气预报   ·   Open-Meteo" : "维基百科贡献者   ·   CC BY-SA 4.0";
        Forecast request = new Forecast();
        task = request;
        draw(prompt, "正在查询…", credit, "重新提问");
        requests.execute(() -> {
            try {
                String result = weather ? request.weather(city, day) : request.encyclopedia(query);
                runOnUiThread(() -> {
                    if (request != task || !foreground) return;
                    task = null;
                    previousCity = city;
                    reply(prompt, result, credit);
                });
            } catch (Exception unavailable) {
                runOnUiThread(() -> {
                    if (request != task || !foreground) return;
                    task = null;
                    draw(prompt, "暂时无法获取结果，请检查网络或稍后再试", credit, "重新提问");
                });
            }
        });
    }

    private static final class Ripple extends View {
        private final Paint brush = new Paint(Paint.ANTI_ALIAS_FLAG);
        float height = .55f;
        Ripple(Context context) { super(context); }

        @Override protected void onDraw(Canvas canvas) {
            for (int i = -29; i <= 29; i++) {
                float t = i / 29f;
                float amplitude = (float) Math.pow(Math.cos(t * Math.PI / 2), 2);
                float size = 5 + amplitude * (19 + height * 49) * (.58f + .42f * (float) Math.cos(.9 * i));
                brush.setColor(android.graphics.Color.HSVToColor(new float[]{252f + 84f * t, .59f, 1f}));
                int x = 430 + i * 14;
                canvas.drawRoundRect(x - 4, 79 - size, x + 4, 79 + size, 4, 4, brush);
            }
        }
    }
}
