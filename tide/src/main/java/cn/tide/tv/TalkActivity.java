package cn.tide.tv;

import android.Manifest;
import android.content.Context;
import android.content.Intent;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.os.Bundle;
import android.view.KeyEvent;
import android.view.View;
import android.widget.TextView;

public final class TalkActivity extends SeaActivity implements KeyRelay.Window, AssistantSession.Surface {
    private static final String LISTEN = "cn.tide.tv.LISTEN";
    private boolean foreground, autoStart;
    private AssistantSession session;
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
        session = new AssistantSession(this, this, buttons);
        idle();
    }

    private void idle() {
        display("你好，我是小潮", "试试说「现在几点了」或「杭州明天会下雨吗」", "语音在本机识别", "开始说话");
    }

    @Override public void display(String prompt, String text, String credit, String action) {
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
        if (!autoStart && !SpeechFiles.SPEECH.ready(this)) session.downloadPrompt();
        if (autoStart) {
            autoStart = false;
            microphone();
        }
    }

    @Override protected void onPause() {
        foreground = false;
        KeyRelay.detach(this);
        boolean busy = session.busy();
        session.stopWork();
        if (busy) idle();
        super.onPause();
    }

    @Override protected void onDestroy() {
        session.close();
        super.onDestroy();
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
        if (!SpeechFiles.SPEECH.ready(this)) {
            session.downloadPrompt();
            return true;
        }
        permission(Manifest.permission.RECORD_AUDIO, () -> {
            if (!foreground) {
                autoStart = true;
                return;
            }
            session.toggle();
        });
        return true;
    }

    @Override public void listening(String device) {
        question.setText("正在聆听");
        source.setText(device + "   ·   最长 12 秒");
    }

    @Override public void partial(String text, float intensity) {
        ripple.height = intensity;
        ripple.invalidate();
        if (!text.isEmpty()) answerText(text);
    }

    @Override public void answerText(String text) {
        answer.setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX, text.length() > 35 ? 33 : 44);
        answer.setText(text);
    }

    @Override public void confirmAction(String title, String message, String action, Runnable accepted) {
        confirm(title, message, action, accepted);
    }

    @Override public void missingVoice() { source.append("   ·   本机暂无中文朗读引擎"); }
    @Override public void depart() { finish(); }

    private void type() {
        session.stopWork();
        idle();
        textEntry("输入问题或指令", "", session::respond);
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
