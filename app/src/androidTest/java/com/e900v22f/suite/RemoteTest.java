package com.e900v22f.suite;

import android.app.Activity;
import android.app.Instrumentation;
import android.content.Intent;
import android.os.Bundle;
import android.os.SystemClock;
import android.util.Log;
import android.view.InputDevice;
import android.view.KeyEvent;

/** Runs only in the test APK, with two Android HID fixtures connected by voice-preview.py. */
public final class RemoteTest extends Instrumentation {
    @Override public void onCreate(Bundle arguments) {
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

    private void receiver() {
        // One public 20 ms receiver compatibility vector from 10RemoteHub issue 34,
        // v1/crates/core/src/protocols.rs. Only the frame data is used here.
        RemoteFrames frames = new RemoteFrames();
        require(frames.offer(bytes("b04e00003ef5e2471e90aff1858056244d553e54")) == null, "short frame");
        require(frames.offer(bytes("b04e01005f272620baed0fd15a8e2d607315fe80")) == null, "short frame");
        byte[] frame = frames.offer(bytes("b04e0200c6464611c5fa49551d00010000000000"));
        short[] samples = new short[320];
        RemoteDecoder.reset();
        require(RemoteDecoder.decode(new byte[39], samples) == -1, "short payload");
        require(RemoteDecoder.decode(frame, new short[319]) == -1, "short sample buffer");
        require(RemoteDecoder.decode(frame, samples) == 1, "receiver frame did not decode");
        int peak = 0;
        for (short value : samples) peak = Math.max(peak, Math.abs((int) value));
        require(peak > 0, "receiver returned only silence");
        RemoteDecoder.reset();
        Log.i("E900RemoteTest", "G.722.1 receiver produced 320 PCM samples");
    }

    private void verify(SettingsActivity activity, InputDevice remote, InputDevice keyboard) {
        require(remote != null && keyboard != null, "missing physical input fixture");
        require(remote.getKeyboardType() == InputDevice.KEYBOARD_TYPE_ALPHABETIC, "expected full keyboard classification");
        KeyEvent mic = key(remote, KeyEvent.KEYCODE_F12, 63);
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

    @Override public void onStart() {
        Bundle result = new Bundle();
        try {
            receiver();
            InputDevice other = null;
            for (int id : InputDevice.getDeviceIds()) {
                InputDevice device = InputDevice.getDevice(id);
                if (device != null && "Test Keyboard".equals(device.getName())) other = device;
            }
            InputDevice keyboard = other;
            SettingsActivity activity = (SettingsActivity) startActivitySync(
                    new Intent(getTargetContext(), SettingsActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
            waitForIdleSync();
            final Throwable[] failure = new Throwable[1];
            runOnMainSync(() -> {
                try { verify(activity, RemoteKeys.cmccDevice(), keyboard); }
                catch (Throwable t) { failure[0] = t; }
            });
            if (failure[0] != null) throw failure[0];
            result.putString("stream", "CMCC F12/63 binding passed");
            finish(Activity.RESULT_OK, result);
        } catch (Throwable failure) {
            Log.e("E900RemoteTest", "Failed", failure);
            result.putString("stream", failure.toString());
            finish(Activity.RESULT_CANCELED, result);
        }
    }
}
