package com.e900v22f.suite;

import android.Manifest;
import android.content.Context;
import android.media.AudioDeviceInfo;
import android.media.AudioFormat;
import android.media.AudioManager;
import android.media.AudioRecord;
import android.media.MediaRecorder;
import android.os.SystemClock;
import android.util.Log;
import android.view.InputDevice;

import java.util.Arrays;
import java.util.Locale;

/** Run only on the serial audio worker after an explicit foreground request. */
@SuppressWarnings("deprecation")
final class VoiceCapture {
    private static final String TAG = "E900Voice";
    private static final int VOICE = MediaRecorder.AudioSource.VOICE_RECOGNITION;
    private static final int MIC = MediaRecorder.AudioSource.MIC;
    // In-memory diagnostics only. No addresses, audio, transcripts or app names.
    private static volatile String last = "尚未尝试收音";
    private final Context context;
    private final AudioManager audio;
    private final VoiceSignal.Sink sink;
    private final boolean control;
    private final int seconds;
    private String remote = "";

    VoiceCapture(Context context, VoiceSignal.Sink sink, int seconds, boolean control) {
        this.context = context;
        audio = context.getSystemService(AudioManager.class);
        this.sink = sink;
        this.control = control;
        this.seconds = seconds;
    }

    static String summary(Context context) {
        if (RemoteKeys.cmccDevice() == null) return "查看系统麦克风和上次收音结果";
        return CmccMicrophone.supported(context) ? "已识别移动遥控器  ·  查看收音状态" : "已识别移动遥控器  ·  仅系统音频";
    }

    static String details(Context context) {
        InputDevice d = RemoteKeys.cmccDevice();
        String keys = d == null ? "未检测到移动语音遥控器" : String.format(Locale.ROOT,
                "CMCC_Voice_Remote   %04X:%04X", d.getVendorId(), d.getProductId());
        String access = !SystemRoutes.has(context, Manifest.permission.RECORD_AUDIO) ? "未授权麦克风" : "已允许录音";
        String ble = CmccMicrophone.supported(context) ? "蓝牙直连已授权" : "蓝牙直连未授权";
        StringBuilder devices = new StringBuilder();
        for (AudioDeviceInfo input : inputs(context.getSystemService(AudioManager.class))) {
            String name = describe(input);
            if (devices.indexOf(name) >= 0) continue;
            if (devices.length() > 0) devices.append("、");
            devices.append(name);
        }
        return keys + "\n" + access + "   ·   " + ble + "\n系统输入   " + (devices.length() == 0 ? "未列出" : devices)
                + "\n\n上次收音\n" + last;
    }

    private static String describe(AudioDeviceInfo device) {
        if (device == null) return "系统默认输入";
        if (RemoteKeys.cmcc(String.valueOf(device.getProductName()))) return "遥控器麦克风";
        switch (device.getType()) {
            case AudioDeviceInfo.TYPE_BLUETOOTH_SCO: return "蓝牙通话麦克风";
            case AudioDeviceInfo.TYPE_USB_DEVICE: case AudioDeviceInfo.TYPE_USB_HEADSET:
            case AudioDeviceInfo.TYPE_USB_ACCESSORY: return "USB 麦克风";
            case AudioDeviceInfo.TYPE_BUILTIN_MIC: return "内置输入";
            case AudioDeviceInfo.TYPE_WIRED_HEADSET: return "有线耳机";
            default: return "系统输入 " + device.getType();
        }
    }

    private static AudioDeviceInfo[] inputs(AudioManager audio) {
        try { if (audio != null) return audio.getDevices(AudioManager.GET_DEVICES_INPUTS); }
        catch (RuntimeException ignored) { }
        return new AudioDeviceInfo[0];
    }

    private AudioDeviceInfo remoteInput() {
        for (AudioDeviceInfo input : inputs(audio)) {
            if (input.isSource() && RemoteKeys.cmcc(String.valueOf(input.getProductName()))) return input;
        }
        return null;
    }

    private void checkAccess() {
        if (!SystemRoutes.has(context, Manifest.permission.RECORD_AUDIO) || audio == null
                || audio.isMicrophoneMute() || !RemoteKeys.allowed(context)) throw new SecurityException();
    }

    private boolean receive(VoiceSignal.Source source) {
        return VoiceSignal.receive(source, sink, seconds, control, SystemClock::elapsedRealtime);
    }

    private boolean direct() {
        CmccMicrophone mic = new CmccMicrophone(context, sink::stopped);
        try {
            boolean captured = receive(mic);
            remote = !captured && mic.hasFrames() ? "遥控器传回的音频为静音" : mic.status();
            return captured;
        } catch (LinkageError missing) {
            if (sink.hasAudio()) throw missing;
            remote = "遥控器解码器不可用";
        } catch (RuntimeException unavailable) {
            if (sink.hasAudio()) throw unavailable;
            checkAccess();
            remote = unavailable instanceof SecurityException ? "系统拒绝蓝牙语音访问" : "蓝牙语音服务不可用";
        }
        return false;
    }

    private boolean system(int source, int rate, AudioDeviceInfo input) {
        SystemMic mic = new SystemMic(source, rate, input);
        try {
            boolean captured = receive(mic);
            String route = mic.label() + "  ·  " + (rate / 1000) + " kHz";
            last = remote + (remote.isEmpty() ? "" : "\n") + route + (captured ? "  ·  已收到音频" : "  ·  无有效音频");
            return captured;
        } catch (SecurityException denied) {
            throw denied;
        } catch (RuntimeException unavailable) {
            if (sink.hasAudio()) throw unavailable;
            last = remote + (remote.isEmpty() ? "" : "\n") + "系统录音接口不可用";
            Log.w(TAG, "Audio input unavailable for source " + source);
            return false;
        }
    }

    private boolean routed(AudioDeviceInfo input) {
        boolean sco = input.getType() == AudioDeviceInfo.TYPE_BLUETOOTH_SCO;
        boolean owned = false;
        try {
            // Never start headset audio for a BLE HID remote or an unrelated paired headset.
            if (sco && !audio.isBluetoothScoOn() && audio.isBluetoothScoAvailableOffCall()
                    && audio.getMode() == AudioManager.MODE_NORMAL) {
                audio.startBluetoothSco();
                owned = true;
                long end = SystemClock.elapsedRealtime() + 900;
                while (!sink.stopped() && !audio.isBluetoothScoOn() && SystemClock.elapsedRealtime() < end)
                    SystemClock.sleep(25);
            }
            return system(VOICE, VoiceSignal.RATE, input) || (sco && !sink.stopped() && system(MIC, 8000, input));
        } catch (SecurityException denied) {
            throw denied;
        } catch (RuntimeException unavailable) {
            if (sink.hasAudio()) throw unavailable;
            return false;
        } finally {
            if (owned) try { audio.stopBluetoothSco(); } catch (RuntimeException ignored) { }
        }
    }

    String run() {
        if (sink.stopped()) return null;
        last = "正在连接麦克风";
        try {
            checkAccess();
            boolean cmcc = RemoteKeys.cmccDevice() != null;
            if (cmcc) {
                if (direct()) { last = "遥控器直连  ·  " + remote; return null; }
                if (sink.stopped()) return null;
                last = remote;
            }
            AudioDeviceInfo named = remoteInput();
            if (!sink.stopped() && named != null && routed(named)) return null;
            if (sink.stopped() || system(VOICE, VoiceSignal.RATE, null)) return null;
            // The vendor audio policy may register the input only after the first record request.
            AudioDeviceInfo late = remoteInput();
            if (late != null && (named == null || late.getId() != named.getId()) && !sink.stopped() && routed(late)) return null;
            if (sink.stopped() || system(MIC, VoiceSignal.RATE, null)) return null;
            if (cmcc) return remote + "。请查看设置中的“语音助手 → 音频输入”";
            return "系统未收到声音，请检查麦克风或在设置中查看“音频输入”";
        } catch (SecurityException denied) {
            last = audio != null && audio.isMicrophoneMute() ? "系统已静音麦克风" : "麦克风不可用，请解锁并检查录音权限";
            return last;
        } finally {
            if (sink.stopped() && !sink.finished()) last = "已取消收音";
        }
    }

    private final class SystemMic implements VoiceSignal.Source {
        private final int source, rate;
        private final AudioDeviceInfo requested;
        private final short[] narrow;
        private AudioRecord record;
        private AudioDeviceInfo actual;
        private long checkAt;
        private boolean lost;

        SystemMic(int source, int rate, AudioDeviceInfo requested) {
            this.source = source;
            this.rate = rate;
            this.requested = requested;
            narrow = rate == 8000 ? new short[VoiceSignal.BLOCK / 2] : null;
        }

        @Override public boolean open() {
            checkAccess();
            int channel = AudioFormat.CHANNEL_IN_MONO, format = AudioFormat.ENCODING_PCM_16BIT;
            int min = AudioRecord.getMinBufferSize(rate, channel, format);
            if (min <= 0) return false;
            record = new AudioRecord(source, rate, channel, format, Math.max(min, rate * 2));
            if (record.getState() != AudioRecord.STATE_INITIALIZED || sink.stopped()) return false;
            if (requested != null && !record.setPreferredDevice(requested)) return false;
            record.startRecording();
            if (record.getRecordingState() != AudioRecord.RECORDSTATE_RECORDING) return false;
            actual = route();
            if (requested != null) {
                long end = SystemClock.elapsedRealtime() + 250;
                while (actual == null || actual.getId() != requested.getId()) {
                    if (sink.stopped() || SystemClock.elapsedRealtime() >= end) return false;
                    SystemClock.sleep(20);
                    actual = route();
                }
            }
            Log.i(TAG, "capture source=" + source + " routed=" + (actual == null ? "none" : actual.getType()) + " rate=" + rate);
            return true;
        }

        private AudioDeviceInfo route() {
            try { return record.getRoutedDevice(); }
            catch (RuntimeException unavailable) { return null; }
        }

        @Override public String label() { return describe(actual); }
        @Override public boolean damaged() { return lost; }

        @Override public int read(short[] pcm) {
            long now = SystemClock.elapsedRealtime();
            if (now >= checkAt) {
                checkAccess();
                checkAt = now + 200;
                AudioDeviceInfo current = route();
                if (actual != null && (current == null || actual.getId() != current.getId())) { lost = true; return -1; }
            }
            short[] buffer = narrow == null ? pcm : narrow;
            int n = record.read(buffer, 0, buffer.length, AudioRecord.READ_NON_BLOCKING);
            if (n == 0) SystemClock.sleep(10);
            if (n < 0) lost = true;
            return n > 0 && narrow != null ? VoiceSignal.expand8k(narrow, n, pcm) : n;
        }

        @Override public void close() {
            if (record != null) {
                try { if (record.getRecordingState() == AudioRecord.RECORDSTATE_RECORDING) record.stop(); }
                catch (RuntimeException ignored) { }
                try { record.release(); } catch (RuntimeException ignored) { }
                Log.i(TAG, "capture closed");
            }
            if (narrow != null) Arrays.fill(narrow, (short) 0);
        }
    }
}
