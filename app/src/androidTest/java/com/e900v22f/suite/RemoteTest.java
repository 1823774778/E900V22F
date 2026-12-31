package com.e900v22f.suite;

import android.app.Activity;
import android.app.Instrumentation;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.os.Bundle;
import android.os.SystemClock;
import android.util.Log;
import android.view.InputDevice;
import android.view.KeyEvent;

import java.util.Arrays;

/** Runs only in the test APK, with two Android HID fixtures connected by voice-preview.py. */
public final class RemoteTest extends Instrumentation {
    private boolean brainTest;
    @Override public void onCreate(Bundle arguments) {
        brainTest = arguments != null && "yes".equals(arguments.getString("brain"));
        super.onCreate(arguments);
        start();
    }

    private static void require(boolean ok, String message) {
        if (!ok) throw new AssertionError(message);
    }

    private static KeyEvent key(InputDevice device, int keyCode, int scan) {
        long now = SystemClock.uptimeMillis();
        return new KeyEvent(now, now, KeyEvent.ACTION_DOWN, keyCode, 0, 0,
                device == null ? -1 : device.getId(), scan, 0, InputDevice.SOURCE_KEYBOARD);
    }

    private void verifyTvShortcut() {
        Context context = getTargetContext();
        SharedPreferences prefs = context.getSharedPreferences("remote", Context.MODE_PRIVATE);
        String id = RemoteKeys.SHORTCUT + "TV";
        String previous = prefs.getString(id, null);
        KeyEvent tv = key(null, KeyEvent.KEYCODE_TV, 0);
        try {
            prefs.edit().remove(id).apply();
            require(RemoteKeys.shortcut(context, tv).equals("com.htwmedia.htv"), "default TV binding");
            require(!RemoteKeys.voice(context, tv), "voice intercepted TV");
            require(RemoteKeys.assignable(context, tv), "forwarded TV cannot be learned");
            RemoteKeys.TvPress press = new RemoteKeys.TvPress();
            KeyEvent up = KeyEvent.changeAction(tv, KeyEvent.ACTION_UP);
            require(press.starts(tv), "lost TV press");
            require(!press.starts(KeyEvent.changeTimeRepeat(tv, tv.getEventTime(), 1)), "TV auto-repeat");
            require(!press.starts(up), "TV launched twice");
            require(press.starts(up), "lost release-only TV");
            require(!press.starts(KeyEvent.changeFlags(up, KeyEvent.FLAG_CANCELED)), "canceled TV");
            prefs.edit().putString(id, "com.e900v22f.live").apply();
            require(RemoteKeys.shortcut(context, tv).equals("com.htwmedia.htv"), "legacy TV binding");
            prefs.edit().putString(id, "org.example.tv").apply();
            require(RemoteKeys.shortcut(context, tv).equals("org.example.tv"), "custom TV binding");
        } finally {
            prefs.edit().putString(id, previous).apply();
        }
    }

    private static void tap(Activity activity, int code) {
        KeyEvent down = key(null, code, 0);
        activity.dispatchKeyEvent(down);
        activity.dispatchKeyEvent(KeyEvent.changeAction(down, KeyEvent.ACTION_UP));
    }

    private static byte[] bytes(String hex) {
        byte[] result = new byte[hex.length() / 2];
        for (int i = 0; i < result.length; i++) result[i] = (byte) Integer.parseInt(hex.substring(i * 2, i * 2 + 2), 16);
        return result;
    }

    static byte[][] fragments() {
        // 20 ms of public receiver compatibility data. See 10RemoteHub issue 34, v1/crates/core/src/protocols.rs.
        return new byte[][]{bytes("b04e00003ef5e2471e90aff1858056244d553e54"),
                bytes("b04e01005f272620baed0fd15a8e2d607315fe80"), bytes("b04e0200c6464611c5fa49551d00010000000000")};
    }

    private static final class Take implements VoiceSignal.Source, VoiceSignal.Sink {
        final RemoteAudio audio = new RemoteAudio();
        long time;
        int voice, level;
        boolean closed, damaged;
        public boolean open() {
            audio.start();
            for (byte[] part : fragments()) {
                audio.offer(part);
                Arrays.fill(part, (byte) 0);  // The Bluetooth stack can reuse callback storage.
            }
            return true;
        }
        public String label() { return "CMCC"; }
        public int read(short[] pcm) {
            time += 7;
            return time <= 21 ? audio.read(pcm) : -1;
        }
        public boolean damaged() { return audio.damaged(); }
        public void close() { audio.close(); closed = true; }
        public boolean stopped() { return false; }
        public boolean finished() { return false; }
        public boolean hasAudio() { return voice != 0; }
        public void interrupted() { damaged = true; }
        public void listening(String label) { require("CMCC".equals(label), "wrong mic label"); }
        public void append(short[] pcm, int count) {
            if (count == 3200) return;
            require(count == 320, "wrong PCM block size");
            for (short sample : pcm) if (sample != 0) voice++;
        }
        public void level(float value) { if (value > 0) level++; }
    }

    private void receiver() {
        RemoteFrames frames = new RemoteFrames();
        byte[][] parts = fragments();
        require(frames.offer(parts[0]) == null && frames.offer(parts[1]) == null, "short frame");
        byte[] frame = frames.offer(parts[2]);
        short[] samples = new short[320];
        RemoteDecoder.reset();
        require(RemoteDecoder.decode(new byte[39], samples) == -1, "short payload");
        require(RemoteDecoder.decode(frame, new short[319]) == -1, "short sample buffer");
        require(RemoteDecoder.decode(frame, samples) == 1, "receiver frame did not decode");
        int peak = 0;
        for (short value : samples) peak = Math.max(peak, Math.abs((int) value));
        require(peak > 0, "receiver returned only silence");
        RemoteDecoder.reset();
        Take take = new Take();
        require(VoiceSignal.receive(take, take, 9, true, () -> take.time), "no CMCC audio");
        require(take.closed && take.hasAudio() && take.level == 1 && take.audio.received() == 1,
                "lost samples between Bluetooth and recognition");
        require(take.damaged && !take.audio.damaged(), "short audio may not execute commands");
        take.audio.offer(new byte[20]);
        require(take.audio.read(samples) == 0, "callback accepted after close");
        try (RemoteAudio loss = new RemoteAudio()) {
            loss.start();
            for (int i = 0; i <= 120; ++i) loss.offer(new byte[20]);
            require(loss.damaged(), "overrun not reported");
        }
        Log.i("E900RemoteTest", "G.722.1 receiver produced 320 PCM samples");
    }

    private void verify(SettingsActivity activity, InputDevice remote, InputDevice keyboard) {
        require(remote != null && keyboard != null, "missing physical input fixture");
        require(remote.getKeyboardType() == InputDevice.KEYBOARD_TYPE_ALPHABETIC, "expected full keyboard classification");
        KeyEvent mic = key(remote, KeyEvent.KEYCODE_F12, 63);
        for (int scan : new int[]{377, 378}) {
            KeyEvent raw = key(remote, KeyEvent.KEYCODE_UNKNOWN, scan);
            require(RemoteKeys.assignable(activity, raw) && "TV".equals(RemoteKeys.shortcutId(raw)), "raw TV");
            require(!RemoteKeys.canLearn(raw) && !RemoteKeys.voice(activity, raw), "TV learned as mic");
            require(!RemoteKeys.tv(key(keyboard, KeyEvent.KEYCODE_UNKNOWN, scan)), "keyboard became TV");
            require(!RemoteKeys.assignable(activity, key(remote, KeyEvent.KEYCODE_TV_POWER, scan)), "power became TV");
        }
        require(RemoteKeys.custom(activity).isEmpty(), "start without a learned binding");
        require(RemoteKeys.voice(activity, mic) && RemoteKeys.canLearn(mic), "CMCC F12 / 63");
        for (KeyEvent other : new KeyEvent[]{key(keyboard, KeyEvent.KEYCODE_F12, 63),
                key(keyboard, KeyEvent.KEYCODE_F5, 63), key(null, KeyEvent.KEYCODE_F12, 63),
                key(remote, KeyEvent.KEYCODE_F12, 88), key(remote, KeyEvent.KEYCODE_VOLUME_UP, 63),
                key(remote, KeyEvent.KEYCODE_A, 63), key(remote, KeyEvent.KEYCODE_DPAD_CENTER, 63)}) {
            require(!RemoteKeys.voice(activity, other) && !RemoteKeys.canLearn(other), "misclassified " + other);
        }
        activity.select(SettingsUi.Page.REMOTE);
        activity.focus("学习语音键");
        tap(activity, KeyEvent.KEYCODE_DPAD_CENTER);
        require(RemoteKeys.inspector != null, "learning dialog closed");
        activity.dispatchKeyEvent(key(keyboard, KeyEvent.KEYCODE_F12, 63));
        require(RemoteKeys.inspector != null && RemoteKeys.custom(activity).isEmpty(), "learned desktop F12");
        activity.dispatchKeyEvent(mic);
        activity.dispatchKeyEvent(KeyEvent.changeAction(mic, KeyEvent.ACTION_UP));
        require(RemoteKeys.inspector == null && activity.ui.hasModal(), "missing confirmation");
        require(RemoteKeys.custom(activity).isEmpty(), "bound before confirmation");
        tap(activity, KeyEvent.KEYCODE_DPAD_RIGHT);
        tap(activity, KeyEvent.KEYCODE_DPAD_CENTER);
        require(RemoteKeys.custom(activity).equals(RemoteKeys.signature(mic)), "CMCC binding lost");
        require(RemoteKeys.custom(activity).equals(RemoteKeys.signature(key(remote, KeyEvent.KEYCODE_F5, 63))),
                "binding depends on key layout");
        require(!RemoteKeys.voice(activity, key(keyboard, KeyEvent.KEYCODE_F12, 63)), "binding escaped device");
        RemoteKeys.bind(activity, "");
        require(RemoteKeys.voice(activity, mic), "clearing custom key disabled built-in mic");
    }

    private void verifyAnswer() {
        VoiceOrbActivity orb = (VoiceOrbActivity) startActivitySync(
                new Intent(getTargetContext(), VoiceOrbActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
        waitForIdleSync();
        String caption = "钦州今天多云，现在二十二度，十一到二十二度";
        String headline = "全国多地迎来降温，部分地区有雨雪天气，出行请注意交通安全。";
        java.util.concurrent.CountDownLatch done = new java.util.concurrent.CountDownLatch(1);
        boolean[] played = {false};
        runOnMainSync(() -> {
            VoiceOrb view = (VoiceOrb)((android.view.ViewGroup)orb.findViewById(android.R.id.content)).getChildAt(0);
            view.answer(caption, "Open-Meteo  ·  12月30日 12:00", true);
            Mandarin voice = new Mandarin(orb);
            voice.read(java.util.Collections.singletonList(new VoiceFacts(caption, "今天多云。", "测试")),
                    new Mandarin.Listener() {
                        public void page(int i) { }
                        public void done(boolean success) { played[0] = success; done.countDown(); }
                    });
        });
        try { require(done.await(24, java.util.concurrent.TimeUnit.SECONDS) && played[0], "audio output did not complete"); }
        catch (InterruptedException e) { throw new AssertionError(e); }
        runOnMainSync(() -> {
            VoiceOrb view = (VoiceOrb)((android.view.ViewGroup)orb.findViewById(android.R.id.content)).getChildAt(0);
            view.answer(headline, "中新网  ·  12月30日 11:30  ·  ‹ 1/3 ›", true);
        });
        waitForIdleSync();
        runOnMainSync(() -> {
            VoiceOrb view = (VoiceOrb)((android.view.ViewGroup)orb.findViewById(android.R.id.content)).getChildAt(0);
            android.widget.TextView title = (android.widget.TextView)view.getChildAt(0);
            require(title.getLineCount() >= 2 && title.getLayout().getEllipsisCount(title.getLineCount()-1) == 0,
                    "headline clipped");
            orb.finish();
        });
        waitForIdleSync();
    }

    @Override public void onStart() {
        Bundle result = new Bundle();
        try {
            if (brainTest) {
                long start = SystemClock.elapsedRealtime();
                VoiceFacts answer = new VoiceBrain().answer(getTargetContext(),"中国的首都是哪里？").get(0);
                require(answer.text.contains("北京"), "unexpected answer " + answer.text);
                require(Mandarin.synthesize(Mandarin.model(getTargetContext()), answer.speech).length > 6000,
                        "failed to speak AI answer");
                result.putString("stream","Qwen OK " + answer.text + " " + (SystemClock.elapsedRealtime()-start) + "ms");
                finish(Activity.RESULT_OK,result);
                return;
            }
            require(VoiceSettings.direct("打开屏保")==VoiceSettings.SAVER_ON,"screen saver");
            require(VoiceSettings.direct("使用二十四小时制")==VoiceSettings.CLOCK24,"clock");
            require(VoiceSettings.proposal("把屏保关掉","8。")==VoiceSettings.SAVER_OFF,"model proposal");
            require(VoiceSettings.proposal("把屏保关掉","7")==null && VoiceSettings.proposal("把屏保关掉","8;reboot")==null
                    && VoiceSettings.proposal("不要关闭屏保","8")==null,"unsafe proposal");
            verifyTvShortcut();
            receiver();
            java.nio.ByteBuffer weights = Mandarin.model(getTargetContext());
            short[] spoken = Mandarin.synthesize(weights, "钦州今天晴，现在二十二度。");
            int audible = 0;
            for (short sample : spoken) if (Math.abs((int)sample) > 200) audible++;
            require(spoken.length > 24000 && audible > 2000, "Mandarin speech is silent");
            require(Mandarin.synthesize(weights, "今日新闻。").length > 6000, "second spoken answer failed");
            verifyAnswer();
            require(LegacyHome.shouldHide(true, true, true, false), "FH trampoline still visible");
            require(!LegacyHome.shouldHide(false, true, true, false)
                    && !LegacyHome.shouldHide(true, false, true, false)
                    && !LegacyHome.shouldHide(true, true, false, false)
                    && !LegacyHome.shouldHide(true, true, true, true), "lost alternate HOME route");
            InputDevice other = null;
            for (int id : InputDevice.getDeviceIds()) {
                InputDevice device = InputDevice.getDevice(id);
                if (device != null && "Test Keyboard".equals(device.getName())) other = device;
            }
            InputDevice keyboard = other;
            SettingsActivity activity = (SettingsActivity) startActivitySync(
                    new Intent(getTargetContext(), SettingsActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
            waitForIdleSync();
            HidLinkTest.verify(activity);
            android.content.ComponentName old = new android.content.ComponentName("com.gentv.tv", "com.gentv.tv.MainActivity");
            java.util.List<android.content.ComponentName> homes = new java.util.ArrayList<>();
            homes.add(old);
            LegacyHome.filter(homes);
            require(homes.contains(old), "removed fallback before HaloTV was ready");
            homes.add(BootReceiver.MBOX);
            homes.add(BootReceiver.HALOTV);
            LegacyHome.filter(homes);
            require(!homes.contains(old) && homes.contains(BootReceiver.MBOX) && homes.contains(BootReceiver.HALOTV),
                    "wrong launcher removed");
            final Throwable[] failure = new Throwable[1];
            runOnMainSync(() -> {
                try { verify(activity, RemoteKeys.cmccDevice(), keyboard); }
                catch (Throwable t) { failure[0] = t; }
            });
            if (failure[0] != null) throw failure[0];
            result.putString("stream", "CMCC F12/63 binding passed, GATT handshake and receiver passed");
            finish(Activity.RESULT_OK, result);
        } catch (Throwable failure) {
            Log.e("E900RemoteTest", "Failed", failure);
            result.putString("stream", failure.toString());
            finish(Activity.RESULT_CANCELED, result);
        }
    }
}
