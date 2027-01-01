package cn.tide.tv;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import android.speech.tts.TextToSpeech;

import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** Each visible assistant surface owns one conversation and its audio/network lifetime. */
final class AssistantSession implements Microphone.Listener {
    interface Surface {
        void display(String prompt, String text, String credit, String action);
        void listening(String device);
        void partial(String text, float intensity);
        void answerText(String text);
        void confirmAction(String title, String message, String action, Runnable accepted);
        void missingVoice();
        void depart();
    }

    private static final String LOCAL = "本机回答";
    private final Context context;
    private final Surface view;
    private final Shortcuts buttons;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final TideLanguage model = new TideLanguage();
    private final ExecutorService requests = Executors.newSingleThreadExecutor();
    private final ExecutorService applications = Executors.newSingleThreadExecutor();
    private Microphone mic;
    private Forecast task;
    private LocalAnswer answer;
    private TextToSpeech speaker;
    private boolean voiceReady, speechChecked, preparing, closed, resolving;
    private int turn;
    private String transcript = "";
    private String previousCity = "";
    private String pendingSpeech;

    AssistantSession(Context context, Surface view, Shortcuts buttons) {
        this.context = context;
        this.view = view;
        this.buttons = buttons;
    }

    boolean busy() { return mic != null || task != null || answer != null || resolving; }

    void stopWork() {
        turn++;
        resolving = false;
        preparing = false;
        transcript = "";
        pendingSpeech = null;
        if (speaker != null) speaker.stop();
        if (mic != null) mic.cancel();
        if (task != null) task.stop();
        if (answer != null) answer.cancel();
        answer = null;
        mic = null;
        task = null;
    }

    void close() {
        if (closed) return;
        closed = true;
        stopWork();
        main.removeCallbacksAndMessages(null);
        requests.shutdownNow();
        applications.shutdownNow();
        if (speaker != null) speaker.shutdown();
        speaker = null;
    }

    void downloadPrompt() {
        view.confirmAction("下载语音模型", "请到「语音与模型 → 本地模型」下载中文识别。Qwen 0.5B 可选。", "前往下载", () -> {
            Device.start(context, new android.content.Intent(context, HarborActivity.class)
                    .setAction(HarborActivity.ROUTE + "models")
                    .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK | android.content.Intent.FLAG_ACTIVITY_CLEAR_TOP));
            view.depart();
        });
    }

    void toggle() {
        if (closed || !Device.unlocked(context)) return;
        if (mic != null) {
            if (preparing) {
                stopWork();
                view.display("收音已取消", "点按语音键再试一次", LOCAL, "开始说话");
            } else mic.end();
            return;
        }
        stopWork();
        preparing = true;
        mic = new Microphone(context, this);
        mic.begin();
        view.display("连接麦克风", "···", "语音在本机识别", "结束收音");
    }

    @Override public void listening(String device) {
        preparing = false;
        view.listening(device);
    }

    @Override public void partial(String text, float intensity) {
        if (!text.isEmpty()) transcript = text;
        view.partial(text, intensity);
    }

    @Override public void finished(String words, String error, boolean interrupted) {
        mic = null;
        preparing = false;
        if (closed || !Device.unlocked(context)) return;
        if (!error.isEmpty() || TideLanguage.fragment(TideLanguage.clean(words))) {
            String heard = words.isEmpty() ? transcript : words;
            view.display(heard.isEmpty() ? "收音提示" : "听到「" + heard + "」",
                    error.isEmpty() ? "没有听完整，请再说一遍" : error,
                    "可在「语音与模型」切换输入设备", "再试一次");
            return;
        }
        respond(words, interrupted);
    }

    private void speak(String text) {
        if (closed || !AssistantPrefs.spoken(context)) return;
        if (speaker == null) {
            pendingSpeech = text;
            speaker = new TextToSpeech(context.getApplicationContext(), code -> main.post(() -> {
                if (closed || speaker == null) return;
                speechChecked = true;
                voiceReady = code == TextToSpeech.SUCCESS && speaker.setLanguage(Locale.CHINA) >= 0;
                if (pendingSpeech != null) speak(pendingSpeech);
            }));
            return;
        }
        if (!speechChecked) {
            pendingSpeech = text;
            return;
        }
        pendingSpeech = null;
        if (!voiceReady || speaker.speak(text, TextToSpeech.QUEUE_FLUSH, null, "tide") == TextToSpeech.ERROR)
            view.missingVoice();
    }

    private void reply(String prompt, String text, String credit) {
        view.display(prompt, text, credit, "继续提问");
        speak(text);
    }

    void respond(String prompt) {
        respond(prompt, false);
    }

    private void respond(String prompt, boolean interrupted) {
        if (closed || !Device.unlocked(context)) return;
        stopWork();
        String query = TideLanguage.clean(prompt);
        if (query.isEmpty()) { view.display("小潮助手", "试试「打开设置」", LOCAL, "开始说话"); return; }
        String destination = TideLanguage.destination(query);
        TideLanguage.Topic topic = model.infer(query);
        if (interrupted && (destination != null || topic == TideLanguage.Topic.LOUDER || topic == TideLanguage.Topic.SOFTER)) {
            view.display(prompt, "收音有中断", LOCAL, "再试一次");
            view.confirmAction("收音有中断", "执行「" + prompt + "」吗？", "执行", () -> respond(prompt));
            return;
        }
        if (destination != null) {
            previousCity = "";
            openNamed(prompt, destination);
            return;
        }
        if (!previousCity.isEmpty() && query.matches("(那)?(今天|明天|后天)(呢|怎么样)?")) {
            lookup(prompt, query, previousCity);
            return;
        }
        previousCity = "";
        switch (topic) {
            case TIME:
                reply(prompt, new SimpleDateFormat("M月d日 EEEE，HH:mm", Locale.CHINA).format(new Date()), LOCAL);
                break;
            case NETWORK:
                reply(prompt, Device.connection(context) + "   ·   " + Device.address(context), LOCAL);
                break;
            case SPACE:
                reply(prompt, "本机还有 " + Device.free(context) + " 可用空间。", LOCAL);
                break;
            case SOFTER:
            case LOUDER:
                int change = topic == TideLanguage.Topic.LOUDER ? 10 : -10;
                int level = Math.max(0, Math.min(100, Device.percent(context) + change));
                reply(prompt, "当前媒体音量 " + Device.volume(context, level) + "%。", LOCAL);
                break;
            case WEATHER:
                String city = Forecast.place(query, AssistantPrefs.city(context));
                if (city.isEmpty()) reply(prompt, "试试「杭州今天天气怎么样」，或在「语音与模型」设置天气城市。", LOCAL);
                else lookup(prompt, query, city);
                break;
            case KNOWLEDGE:
                if (SpeechFiles.QWEN.ready(context)) localAnswer(prompt, query);
                else lookup(prompt, query, "");
                break;
            default:
                reply(prompt, "我可以打开应用、调整音量、查天气和查百科。", LOCAL);
        }
    }

    private void localAnswer(String prompt, String query) {
        LocalAnswer request = new LocalAnswer();
        answer = request;
        view.display(prompt, "···", "Qwen2.5 0.5B · 本机回答", "重新提问");
        requests.execute(() -> {
            try {
                String text = request.run(context, query, part -> main.post(() -> {
                    if (answer == request && !closed) view.answerText(part);
                }));
                main.post(() -> {
                    if (answer != request || closed) return;
                    answer = null;
                    reply(prompt, text, "Qwen2.5 0.5B · 本机生成");
                });
            } catch (Exception failure) {
                main.post(() -> {
                    if (answer != request || closed) return;
                    answer = null;
                    if (AssistantPrefs.online(context)) lookup(prompt, query, "");
                    else reply(prompt, "本地问答未完成，请检查可用内存或缩短问题。", LOCAL);
                });
            }
        });
    }

    private void openNamed(String prompt, String name) {
        switch (name) {
            case "桌面": case "主页": case "首页": case "主界面": case "halotv":
                buttons.perform(Shortcuts.HOME);
                break;
            case "潮汐设置": case "系统设置": case "原厂设置": case "设置":
                buttons.perform(Shortcuts.PANEL);
                break;
            case "网络设置": case "无线网络设置": case "网络连接":
                buttons.perform(Shortcuts.NETWORK);
                break;
            case "声音设置": case "音量设置": case "画面与声音":
                buttons.perform(Shortcuts.AUDIO);
                break;
            case "小白": case "小白文件管理器": case "小白文件夹管理器": case "文件管理器":
                if (Device.open(context, Device.FILES)) break;
                // A different file manager may be the only one installed.
                findApp(prompt, name);
                return;
            default:
                findApp(prompt, name);
                return;
        }
        view.depart();
    }

    private void findApp(String prompt, String name) {
        resolving = true;
        int request = turn;
        view.display(prompt, "查找应用", LOCAL, "重新提问");
        applications.execute(() -> {
            List<Device.App> matches;
            try {
                matches = TideLanguage.matchingApps(name, Device.apps(context));
            } catch (RuntimeException unavailable) {
                main.post(() -> {
                    if (closed || request != turn) return;
                    resolving = false;
                    view.display(prompt, "暂时无法读取应用列表", LOCAL, "重试");
                });
                return;
            }
            main.post(() -> {
                if (closed || request != turn) return;
                resolving = false;
                if (!Device.unlocked(context)) return;
                if (matches.size() > 1) reply(prompt, "找到多个应用，请说完整名称。", LOCAL);
                else if (matches.isEmpty()) reply(prompt, "没有匹配到应用，请说出应用的完整名称。", LOCAL);
                else if (Device.open(context, matches.get(0).packageName)) view.depart();
                else view.display(prompt, "应用暂时无法打开", LOCAL, "重试");
            });
        });
    }

    private void lookup(String prompt, String query, String city) {
        if (!AssistantPrefs.online(context)) {
            view.display(prompt, "需要联网查询", "可在语音与模型中管理联网权限", "继续提问");
            view.confirmAction("开启联网问答", AssistantPrefs.ONLINE_NOTICE, "开启", () -> {
                AssistantPrefs.online(context, true);
                lookup(prompt, query, city);
            });
            return;
        }
        boolean weather = !city.isEmpty();
        int day = Forecast.day(query);
        String credit = weather ? "天气预报   ·   Open-Meteo" : "维基百科贡献者   ·   CC BY-SA 4.0";
        Forecast request = new Forecast();
        task = request;
        view.display(prompt, "正在查询…", credit, "重新提问");
        requests.execute(() -> {
            try {
                String result = weather ? request.weather(city, day) : request.encyclopedia(query);
                main.post(() -> {
                    if (request != task || closed) return;
                    task = null;
                    previousCity = city;
                    reply(prompt, result, credit);
                });
            } catch (Exception unavailable) {
                main.post(() -> {
                    if (request != task || closed) return;
                    task = null;
                    view.display(prompt, "暂时无法获取结果，请检查网络或稍后再试", credit, "重新提问");
                });
            }
        });
    }
}
