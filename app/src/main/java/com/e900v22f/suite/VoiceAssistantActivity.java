package com.e900v22f.suite;

import android.Manifest;
import android.app.Activity;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Intent;
import android.media.AudioManager;
import android.os.Bundle;
import android.os.SystemClock;
import android.speech.RecognizerIntent;
import android.provider.Settings;
import android.view.WindowManager;
import android.view.KeyEvent;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import static com.e900v22f.suite.VoiceText.Mode;

/** One explicit press authorizes one utterance. No recording while in the background. */
public class VoiceAssistantActivity extends Activity implements VoiceInput.Listener {
    public static final String EXTRA_AUTO_START = "com.e900v22f.suite.AUTO_START";
    private static final int MIC_PERMISSION = 41;
    static boolean visible;
    private VoiceSurface stage;
    boolean compact() { return false; }
    private VoiceInput input;
    private final Dictation draft = new Dictation();
    private final ExecutorService apps = Executors.newSingleThreadExecutor();
    private Mode mode;
    private int lookup;
    private final ExecutorService questions = Executors.newSingleThreadExecutor();
    private java.util.concurrent.Future<?> pending;
    private VoiceNetwork network;
    private VoiceBrain brain;
    private Mandarin speaker;
    private List<VoiceFacts> answers;
    private int answerIndex;
    private final android.os.Handler handler = new android.os.Handler(android.os.Looper.getMainLooper());
    private final Runnable advance = () -> {
        if (answers != null && answerIndex + 1 < answers.size()) displayAnswer(answerIndex+1, false, true);
    };
    private boolean active, speaking, processing, asking, grantedOnReturn, resumed, permissionSettings, autoStartPending, panel;

    boolean dictationOnly() { return false; }
    boolean hasCaller() { return dictationOnly() && getCallingPackage() != null; }
    String destination() {
        return hasCaller() ? "确认后返回给  " + getCallingPackage() : "上键切换模式     右键编辑或复制     返回退出";
    }

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        input = new VoiceInput(this, this);
        if (!compact() && !dictationOnly()) input.prepareChinese();
        if (compact()) {
            VoiceOrb orb = new VoiceOrb(this);
            stage = orb;
            orb.attach();
        } else {
            getWindow().setStatusBarColor(VoiceStage.BG);
            getWindow().setNavigationBarColor(VoiceStage.BG);
            VoiceStage full = new VoiceStage(this);
            stage = full;
            setContentView(full);
        }
        select(dictationOnly() ? Mode.MIXED : Mode.CONTROL);
        readLaunch(getIntent());
        if (state != null) autoStartPending = false;
    }

    private void readLaunch(Intent intent) {
        // An external speech request may only show the empty dictation UI.
        if (dictationOnly()) return;
        autoStartPending = intent.getBooleanExtra(EXTRA_AUTO_START, false);
        intent.removeExtra(EXTRA_AUTO_START);
        if (intent.getBooleanExtra("dictate", false)) {
            intent.removeExtra("dictate");
            select(Mode.MIXED);
        }
    }

    @Override protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        readLaunch(intent);
        if (resumed) beginAuto();
    }

    private boolean permitted() { return SystemRoutes.has(this, Manifest.permission.RECORD_AUDIO); }

    void select(Mode next) {
        if (active || asking || (dictationOnly() && next == Mode.CONTROL)) return;
        stopAnswer();
        lookup++;
        panel = false;
        mode = next;
        stage.mode(mode, draft);
        if (permissionSettings && !permitted()) stage.permissionButton();
    }

    void toggle() {
        if (!resumed || asking) return;
        autoStartPending = false;
        if (active) {
            if (speaking) {
                input.finishUtterance();
                onProcessing();
            } else cancel();
            return;
        }
        stopAnswer();
        lookup++;
        if (panel) closePanel();
        if (permitted()) {
            active = true;
            permissionSettings = false;
            stage.prepare();
            getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
            input.start(mode);
        } else if (permissionSettings) {
            Intent page = SystemRoutes.permissionPage(this);
            if (page != null) {
                try { startActivity(page); return; } catch (RuntimeException ignored) { }
            }
            stage.show("未获得麦克风权限", "系统没有权限管理页，请在设备的应用管理中允许录音", true);
        } else {
            asking = true;
            try { requestPermissions(new String[]{Manifest.permission.RECORD_AUDIO}, MIC_PERMISSION); }
            catch (RuntimeException e) {
                asking = false;
                stage.show("无法请求录音权限", "请检查系统权限管理组件", true);
            }
        }
    }

    @Override public void onRequestPermissionsResult(int code, String[] permissions, int[] results) {
        super.onRequestPermissionsResult(code, permissions, results);
        if (code != MIC_PERMISSION || !asking) return;
        asking = false;
        if (results.length > 0 && permitted()) {
            if (resumed) toggle(); else grantedOnReturn = true;
        } else {
            permissionSettings = !shouldShowRequestPermissionRationale(Manifest.permission.RECORD_AUDIO);
            stage.show("需要麦克风权限", "允许录音后才可在本机识别语音", true);
            if (permissionSettings) stage.permissionButton();
        }
    }

    @Override protected void onResume() {
        super.onResume();
        resumed = visible = true;
        if (permissionSettings && permitted()) {
            permissionSettings = false;
            select(mode);
        }
        if (grantedOnReturn) {
            grantedOnReturn = false;
            toggle();
        }
        beginAuto();
    }

    private void beginAuto() {
        if (!autoStartPending || !resumed || asking) return;
        autoStartPending = false;
        if (!active) toggle();
    }

    private void stop() {
        active = speaking = processing = false;
        input.cancel();
        getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        stage.idle();
    }

    private void cancel() {
        stop();
        if (mode == Mode.CONTROL) stage.show("已停止收音", "按确定可以重新说话", false);
        else stage.draft(draft, "本次听写已取消，之前的内容已保留", false);
    }

    @Override protected void onPause() {
        resumed = visible = false;
        stopAnswer();
        lookup++;
        grantedOnReturn = autoStartPending = false;
        if (active) cancel();
        input.release();
        if (compact() && !asking && !grantedOnReturn && !isFinishing()) finish();
        super.onPause();
    }

    @Override protected void onDestroy() {
        stopAnswer();
        questions.shutdownNow();
        apps.shutdownNow();
        super.onDestroy();
    }

    @Override public boolean dispatchKeyEvent(KeyEvent e) {
        if (RemoteKeys.voice(this, e)) {
            if (e.getAction() == KeyEvent.ACTION_DOWN && e.getRepeatCount() == 0 && !active && !asking
                    && !e.isCanceled() && RemoteKeys.allowed(this)) toggle();
            return true;
        }
        int key = e.getKeyCode();
        if (answers != null && answers.size() > 1
                && (key == KeyEvent.KEYCODE_DPAD_LEFT || key == KeyEvent.KEYCODE_DPAD_RIGHT)) {
            if (e.getAction() == KeyEvent.ACTION_DOWN && e.getRepeatCount() == 0) {
                if (speaker != null) speaker.stop();
                speaker = null;
                displayAnswer(Math.floorMod(answerIndex + (key == KeyEvent.KEYCODE_DPAD_RIGHT ? 1 : -1),
                        answers.size()), false, false);
            }
            return true;
        }
        return super.dispatchKeyEvent(e);
    }

    @Override public void onBackPressed() {
        if (compact()) {
            if (active) stop();
            finish();
            return;
        }
        if (active) cancel();
        else if (panel) closePanel();
        else finish();
    }

    void closePanel() { select(mode); }

    @Override public void onSource(String label) {
        if (!active || processing) return;
        stage.listening(label);
    }
    @Override public void onLevel(float level) {
        if (!active || processing) return;
        speaking = true;
        stage.level(level);
    }
    @Override public void onPartial(String text) { if (active && !processing) stage.transcript(text); }
    @Override public void onProcessing() {
        if (!active || processing) return;
        speaking = false;
        processing = true;
        stage.processing();
    }
    @Override public void onResult(VoiceText.Result result) {
        stop();
        if (!resumed || isFinishing()) return;
        if (result.text.isEmpty()) {
            if (mode == Mode.CONTROL) stage.show("没有听清", "靠近麦克风再试一次", true);
            else stage.draft(draft, "没有听清，请分段再说一次。本段未追加", true);
        } else if (mode == Mode.CONTROL) {
            if (result.interrupted && VoiceCommand.parse(result.text).action != VoiceCommand.Action.UNKNOWN) {
                panel = true;
                stage.show(result.text, "收音中断或超时，尚未执行。请核对指令", true);
                stage.suggestions("确认指令", Collections.singletonList(result.text), i -> {
                    closePanel(); execute(result);
                });
            } else execute(result);
        } else if (draft.append(result)) {
            stage.draft(draft, result.interrupted ? "收音中断或超时，请核对本段，右键可撤销" : "按确定继续追加，右键编辑或确认", result.interrupted);
        } else stage.draft(draft, "内容已满，请先复制或返回文字", true);
    }
    @Override public void onError(String hint) {
        stop();
        if (mode == Mode.CONTROL) stage.show("暂时无法收音", hint, true);
        else stage.draft(draft, hint, true);
    }

    void edit(Runnable edit) {
        if (!resumed || active || mode == Mode.CONTROL) return;
        edit.run();
        stage.draft(draft, "下一段字母将使用" + (draft.lower() ? "小写" : "大写") + "，按确定继续追加", false);
        stage.focusTalk();
    }

    void preview() {
        if (!resumed || active || mode == Mode.CONTROL) return;
        panel = true;
        stage.preview(draft.text());
    }

    void deliver() {
        if (!resumed || !hasWindowFocus() || active || mode == Mode.CONTROL || draft.text().isEmpty()) return;
        if (hasCaller()) {
            ArrayList<String> results = new ArrayList<>();
            results.add(draft.text());
            setResult(RESULT_OK, new Intent().putStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS, results));
            finish();
            return;
        }
        try {
            getSystemService(ClipboardManager.class).setPrimaryClip(ClipData.newPlainText("听写", draft.text()));
            stage.draft(draft, "已复制到系统剪贴板，可在其他应用中粘贴", false);
        } catch (RuntimeException unavailable) { stage.draft(draft, "系统剪贴板不可用", true); }
        stage.focusTalk();
    }

    void example(String text) {
        if (!resumed || asking || active || mode != Mode.CONTROL) return;
        execute(new VoiceText.Result(text, ""));
    }

    private void confirmSetting(VoiceSettings setting,int id) {
        if (!current(id)) return;
        stopAnswer();
        panel=true;
        stage.show(setting.title,"请确认系统设置变更",false);
        stage.suggestions("确认系统设置",java.util.Arrays.asList("取消更改","确认"+setting.title),index->{
            if (!current(id) || !panel || !hasWindowFocus()) return;
            closePanel();
            if (index!=1 || !RemoteKeys.allowed(this)) {stage.show("已取消","未修改系统设置",false);return;}
            boolean ok=setting.apply(this);
            stage.show(setting.title,ok?"已保存":"系统未允许修改，请在设置中检查权限",!ok);
        });
    }

    private void execute(VoiceText.Result result) {
        if (!resumed || isFinishing() || mode != Mode.CONTROL || dictationOnly()) return;
        stopAnswer();
        lookup++;
        String phrase = result.text;
        VoiceCommand command = VoiceCommand.parse(phrase);
        String q=VoiceSettings.clean(phrase);
        if (!result.interrupted && VoiceSettings.eligible(q)) {
            VoiceSettings setting=VoiceSettings.direct(q);
            if(setting!=null){confirmSetting(setting,lookup);return;}
            if(command.action == VoiceCommand.Action.UNKNOWN && VoiceBrain.installed(this)){ask(command,phrase);return;}
        }
        try {
            if(!result.interrupted && q.matches("打开电视直播|打开直播|看电视|看直播|打开晴空直播|打开(?i:HTV)")){
                if(RemoteKeys.open(this,RemoteKeys.LIVE)) finish(); else stage.show("直播不可用","请检查 HTV 是否已安装",true);
                return;
            }
            switch (command.action) {
                case SUN: case NEWS: case WEATHER:
                    ask(command, phrase);
                    return;
                case DICTATE:
                    if (compact()) launch(new Intent(this, VoiceAssistantActivity.class).putExtra("dictate", true));
                    else select(Mode.MIXED);
                    return;
                case STORAGE: settings(Settings.ACTION_INTERNAL_STORAGE_SETTINGS); return;
                case DATE: settings(Settings.ACTION_DATE_SETTINGS); return;
                case LOCATION: settings(Settings.ACTION_LOCATION_SOURCE_SETTINGS); return;
                case ACCESS: settings(Settings.ACTION_ACCESSIBILITY_SETTINGS); return;
                case HOMES: settings(Settings.ACTION_HOME_SETTINGS); return;
                case PLAY: media(KeyEvent.KEYCODE_MEDIA_PLAY, phrase); return;
                case PAUSE: media(KeyEvent.KEYCODE_MEDIA_PAUSE, phrase); return;
                case NEXT: media(KeyEvent.KEYCODE_MEDIA_NEXT, phrase); return;
                case PREVIOUS: media(KeyEvent.KEYCODE_MEDIA_PREVIOUS, phrase); return;
                case EXIT: finish(); return;
                case HOME:
                    if (BootReceiver.openHome(this)) finish();
                    else stage.show(phrase, "桌面暂时无法打开", true);
                    return;
                case HALO_SETTINGS: settings(HaloSettings.ACTION); return;
                case HALOTV:
                    if (BootReceiver.launch(this, BootReceiver.HALOTV)) finish();
                    else stage.show(phrase, "HaloTV 暂时无法打开", true);
                    return;
                case SETTINGS: settings(Settings.ACTION_SETTINGS); return;
                case WIFI: settings(Settings.ACTION_WIFI_SETTINGS); return;
                case BLUETOOTH:
                    if (SystemRoutes.bluetooth(this) != null) settings(Settings.ACTION_BLUETOOTH_SETTINGS);
                    else stage.show(phrase, "未检测到可用的蓝牙适配器", true);
                    return;
                case DISPLAY: settings(Settings.ACTION_DISPLAY_SETTINGS); return;
                case SOUND: settings(Settings.ACTION_SOUND_SETTINGS); return;
                case APPS: settings(Settings.ACTION_MANAGE_APPLICATIONS_SETTINGS); return;
                case INFO: settings(Settings.ACTION_DEVICE_INFO_SETTINGS); return;
                case OPEN: openApp(command.argument, result); return;
                case UNKNOWN:
                    if (VoiceText.retryAudio(phrase) && VoiceCommand.parse(result.alternative).action == VoiceCommand.Action.UNMUTE) {
                        panel = true;
                        stage.show(phrase, "没有自动执行，请确认候选", true);
                        stage.suggestions("你想说的是", Collections.singletonList(result.alternative), i -> {
                            closePanel(); example(result.alternative);
                        });
                    } else if (!result.interrupted && VoiceKnowledge.canAsk(phrase)) {
                        ask(command, phrase);
                    } else stage.show(phrase, "未识别为指令，请重新说话", true);
                    return;
                default: volume(command, phrase);
            }
        } catch (RuntimeException e) {
            stage.show(phrase, "操作未完成，请检查应用或系统权限", true);
        }
    }

    private void stopAnswer() {
        handler.removeCallbacks(advance);
        if (pending != null) pending.cancel(true);
        if (network != null) network.cancel();
        if (brain != null) brain.cancel();
        brain = null;
        if (speaker != null) speaker.stop();
        pending = null;
        network = null;
        speaker = null;
        answers = null;
        getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
    }

    private boolean current(int id) {
        return id == lookup && resumed && !isFinishing() && !isDestroyed() && !active && mode == Mode.CONTROL;
    }

    private void ask(VoiceCommand command, String phrase) {
        VoiceOptions options = new VoiceOptions(this);
        boolean general = command.action == VoiceCommand.Action.UNKNOWN;
        if (!general && !options.online()) {
            stage.show("联网问答已关闭", "请在语音助手的联网与播报中开启", true);
            return;
        }
        int id = lookup;
        stage.show(phrase, general ? "正在查找答案…" : command.action == VoiceCommand.Action.NEWS ? "正在获取新闻…" : "正在查询天气…", false);
        if (stage instanceof VoiceOrb) ((VoiceOrb)stage).hold();
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        byte[] key;
        try {
            key = UpdateTransfer.read(getAssets().open("ota/release-public.der"), 1024);
        } catch (java.io.IOException missing) {
            stopAnswer();
            stage.show("无法核验内容", "请更新设置应用", true);
            return;
        }
        VoiceNetwork task = new VoiceNetwork(key, options.proxy(), null);
        network = task;
        VoiceBrain worker = new VoiceBrain();
        brain = worker;
        pending = questions.submit(() -> {
            try {
                long now = System.currentTimeMillis()/1000;
                String intent=VoiceSettings.clean(phrase);
                if(general && VoiceSettings.eligible(intent) && VoiceBrain.installed(this)){
                    String reply=worker.answer(this,VoiceSettings.prompt(intent)).get(0).text;
                    VoiceSettings choice=VoiceSettings.proposal(intent,reply);
                    runOnUiThread(()->{
                        if(!current(id)||task!=network)return;
                        if(choice!=null)confirmSetting(choice,id);
                        else {stopAnswer();stage.show("未修改设置","请明确说出选项和开关状态",true);}
                    });
                    return;
                }
                List<VoiceFacts> items = general ? answerQuestion(phrase, options, now, task, worker, id)
                        : task.query(command, options.city(), now);
                runOnUiThread(() -> {
                    if (!current(id) || task != network) return;
                    answers = items;
                    boolean read = options.speak();
                    displayAnswer(0, read, !read);
                    if (!read) return;
                    speaker = new Mandarin(this);
                    speaker.read(items, new Mandarin.Listener() {
                        public void page(int index) {
                            if (current(id) && task == network) displayAnswer(index, true, false);
                        }
                        public void done(boolean success) {
                            if (!current(id) || task != network) return;
                            speaker = null;
                            displayAnswer(answerIndex, false, !success);
                            if (!success) android.widget.Toast.makeText(VoiceAssistantActivity.this,
                                    "播报不可用，已切换为文字", android.widget.Toast.LENGTH_SHORT).show();
                        }
                    });
                });
            } catch (Exception problem) {
                runOnUiThread(() -> {
                    if (!current(id) || task != network) return;
                    stopAnswer();
                    if (general) {
                        if (VoiceBrain.installed(this)) stage.show("暂时无法回答", "请简短提问，或释放内存后重试", true);
                        else stage.show("没有匹配的答案", "可到联网与播报下载本地小模型", true);
                    } else if (problem instanceof VoiceNetwork.UnknownCity) stage.show("未找到这个城市", "请说城市名，例如“南宁明天天气”", true);
                    else stage.show("暂时查不到最新内容", "请检查网络和系统时间，按确定重试", true);
                });
            }
        });
    }

    private List<VoiceFacts> answerQuestion(String phrase, VoiceOptions options, long now, VoiceNetwork task,
                                             VoiceBrain worker, int id) throws Exception {
        String q = VoiceCommand.normalize(phrase).replaceFirst("[?？啊呢呀]+$","")
                .replaceFirst("^(?:你好|小助手|语音助手)?(?:请问|请你|请)?(?:帮我|给我|我想听|我想知道|告诉我)?","").replaceFirst("吧$","");
        List<VoiceFacts> answer = VoiceKnowledge.local(q,now);
        if (answer != null) return answer;
        org.json.JSONObject cards = options.online() ? task.cards(now) : null;
        if (cards != null) answer = VoiceKnowledge.find(cards,q,now,"GitHub");
        if (answer == null) {
            String local = new String(UpdateTransfer.read(getAssets().open("voice/cards.json"),16384),
                    java.nio.charset.StandardCharsets.UTF_8);
            answer = VoiceKnowledge.find(new org.json.JSONObject(local),q,now,"内置");
        }
        if (answer != null) return answer;
        if (q.isEmpty() || q.matches(".*(?:新闻|天气|气温|日出|日落|下雨|实时|最新|股价|比分|汇率).*"))
            return VoiceKnowledge.say("暂时没有这项实时信息。可以问明天天气怎么样，或者最近有什么新闻。","语音助手");
        if (!VoiceBrain.installed(this)) throw new java.io.IOException();
        runOnUiThread(() -> {
            if (current(id) && task == network) {
                stage.show(phrase,"本机 AI 正在思考，按返回停止",false);
                if (stage instanceof VoiceOrb) ((VoiceOrb)stage).hold();
            }
        });
        return worker.answer(this,q);
    }

    private void displayAnswer(int index, boolean reading, boolean rotate) {
        handler.removeCallbacks(advance);
        answerIndex = index;
        VoiceFacts item = answers.get(index);
        String paging = answers.size() > 1 ? "  ·  ‹ " + (index+1) + "/" + answers.size() + " ›" : "";
        boolean more = rotate && index + 1 < answers.size();
        stage.answer(item.text, item.source + paging, reading || more);
        if (more) handler.postDelayed(advance, 8000);
        if (!reading && !more) getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
    }

    private void media(int key, String phrase) {
        AudioManager audio = getSystemService(AudioManager.class);
        long down = SystemClock.uptimeMillis();
        audio.dispatchMediaKeyEvent(new KeyEvent(down, down, KeyEvent.ACTION_DOWN, key, 0));
        audio.dispatchMediaKeyEvent(new KeyEvent(down, SystemClock.uptimeMillis(), KeyEvent.ACTION_UP, key, 0));
        stage.show(phrase, "已发送媒体按键，需要播放器支持", false);
    }

    private void launch(Intent intent) {
        startActivity(intent);
        finish();
    }

    private void settings(String action) {
        launch(new Intent(action).setClass(this, SettingsActivity.class).addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP));
    }

    private void openApp(String name, VoiceText.Result result) {
        int id = ++lookup;
        stage.show(result.text, "正在查找已安装的应用", false);
        if (stage instanceof VoiceOrb) ((VoiceOrb) stage).hold();
        apps.execute(() -> {
            List<VoiceApps.Match> matches = VoiceApps.find(this, name, result.alternative);
            runOnUiThread(() -> {
                if (lookup != id || !resumed || isFinishing() || mode != Mode.CONTROL) return;
                if (matches.isEmpty()) {
                    stage.show(result.text, "没有找到应用，请说“打开”加完整应用名", true);
                } else if (matches.get(0).score == VoiceAppMatch.EXACT
                        && (matches.size() == 1 || matches.get(1).score != VoiceAppMatch.EXACT)) {
                    open(matches.get(0));
                } else {
                    List<String> labels = new ArrayList<>();
                    for (VoiceApps.Match match : matches) labels.add(match.label + "\n" + match.component.getPackageName());
                    panel = true;
                    stage.show(result.text, "找到 " + labels.size() + " 个可能的应用，请选择", false);
                    stage.suggestions("选择应用", labels, index -> open(matches.get(index)));
                }
            });
        });
    }

    private void open(VoiceApps.Match match) {
        if (!resumed || mode != Mode.CONTROL || active) return;
        if (SystemRoutes.available(this, match.component)) {
            try { launch(match.intent); return; } catch (RuntimeException ignored) { }
        }
        closePanel();
        stage.show(match.label, "应用已不可用，请检查是否已停用或卸载", true);
    }

    private void volume(VoiceCommand command, String phrase) {
        AudioManager audio = getSystemService(AudioManager.class);
        if (audio == null || audio.isVolumeFixed()) {
            stage.show(phrase, "当前输出设备音量固定，请使用电视遥控器", true);
            return;
        }
        int stream = AudioManager.STREAM_MUSIC;
        int max = audio.getStreamMaxVolume(stream);
        switch (command.action) {
            case MUTE: audio.adjustStreamVolume(stream, AudioManager.ADJUST_MUTE, 0); break;
            case UNMUTE:
                audio.adjustStreamVolume(stream, AudioManager.ADJUST_UNMUTE, 0);
                if (audio.getStreamVolume(stream) == 0) audio.setStreamVolume(stream, Math.max(1, max / 5), 0);
                break;
            case RAISE: audio.adjustStreamVolume(stream, AudioManager.ADJUST_RAISE, 0); break;
            case LOWER: audio.adjustStreamVolume(stream, AudioManager.ADJUST_LOWER, 0); break;
            case LEVEL:
                int percent = Integer.parseInt(command.argument);
                int index = percent == 0 ? 0 : Math.max(1, Math.round(percent * max / 100f));
                audio.setStreamVolume(stream, index, 0);
                break;
            default: return;
        }
        int actual = audio.getStreamVolume(stream);
        stage.show(phrase, audio.isStreamMute(stream) || actual == 0 ? "媒体已静音" :
                "媒体音量  " + Math.round(actual * 100f / Math.max(1, max)) + "%", false);
    }
}
