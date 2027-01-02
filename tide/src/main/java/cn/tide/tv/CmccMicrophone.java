package cn.tide.tv;

import android.Manifest;
import android.app.AppOpsManager;
import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothDevice;
import android.bluetooth.BluetoothGatt;
import android.bluetooth.BluetoothGattCallback;
import android.bluetooth.BluetoothGattCharacteristic;
import android.bluetooth.BluetoothGattDescriptor;
import android.bluetooth.BluetoothGattService;
import android.bluetooth.BluetoothManager;
import android.bluetooth.BluetoothProfile;
import android.content.Context;
import android.media.AudioManager;
import android.os.Process;
import android.os.SystemClock;
import android.view.InputDevice;

import java.util.Arrays;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;

/** A short-lived, foreground-only client of an already paired CMCC HID device. */
@SuppressWarnings("deprecation")
final class CmccMicrophone extends BluetoothGattCallback implements AutoCloseable {
    private static final String PRIVILEGE = "android.permission.BLUETOOTH_PRIVILEGED";
    private static final UUID HID = uuid("1812"), REPORT = uuid("2a4d"),
            REFERENCE = uuid("2908"), CCC = uuid("2902");
    private static final int WRITE = BluetoothGattCharacteristic.PROPERTY_WRITE;
    private static final int WRITE_FAST = BluetoothGattCharacteristic.PROPERTY_WRITE_NO_RESPONSE;
    private static final int NOTIFY = BluetoothGattCharacteristic.PROPERTY_NOTIFY;
    private static final int CONNECT = 1, DISCOVER = 2, READ = 3, SUBSCRIBE = 4, COMMAND = 5;
    private static final int OK = BluetoothGatt.GATT_SUCCESS;
    // Capture is serialized. Keep only metadata from a fully checked profile, never a live GATT client.
    private static BluetoothDevice lastPeer;
    private static RemoteProfile lastProfile;
    private static String lastLayout;
    private final ArrayBlockingQueue<Reply> responses = new ArrayBlockingQueue<>(8);
    private final RemoteAudio receiver = new RemoteAudio();
    private final Context context;
    private final BooleanSupplier cancelled;
    private final AppOpsManager ops;
    private final AudioManager audio;
    private BluetoothDevice device;
    private HidLink connection;
    private BluetoothGattCharacteristic command;
    private volatile BluetoothGattCharacteristic stream;
    private BluetoothGattDescriptor audioCcc;
    private boolean localNotifications, restoreAudio;
    private int inputId = -1;
    private volatile boolean receiving, disconnected, commandPending;
    private boolean requested, recording, priorityRaised;
    private volatile long lastPacket;
    private boolean stopFailed;

    private long deadline, nextPermissionCheck;
    private String problem = "蓝牙语音连接未建立";

    CmccMicrophone(Context context, BooleanSupplier cancelled) {
        this.context = context;
        this.cancelled = cancelled;
        ops = context.getSystemService(AppOpsManager.class);
        audio = context.getSystemService(AudioManager.class);
    }

    private static boolean has(Context context, String name) {
        return context.checkSelfPermission(name) == android.content.pm.PackageManager.PERMISSION_GRANTED;
    }

    static boolean cmcc(String name) {
        return name != null && name.replaceAll("[ _-]", "").equalsIgnoreCase("CMCCVoiceRemote");
    }

    static InputDevice cmccDevice() {
        for (int id : InputDevice.getDeviceIds()) {
            InputDevice input = InputDevice.getDevice(id);
            if (input != null && !input.isVirtual() && cmcc(input.getName())) return input;
        }
        return null;
    }

    static boolean supported(Context context) { return has(context, PRIVILEGE); }

    private static UUID uuid(String value) {
        return UUID.fromString("0000" + value + "-0000-1000-8000-00805f9b34fb");
    }

    /** No discovery, pairing or connection to a guessed MAC address. */
    private BluetoothDevice peer() {
        BluetoothAdapter adapter = Device.bluetooth(context);
        BluetoothManager manager = context.getSystemService(BluetoothManager.class);
        if (adapter == null || !adapter.isEnabled() || manager == null) return null;
        InputDevice input = cmccDevice();
        if (input == null) return null;
        inputId = input.getId();
        List<BluetoothDevice> connected = manager.getConnectedDevices(BluetoothProfile.GATT);
        BluetoothDevice active = null, only = null;
        int paired = 0;
        for (BluetoothDevice item : adapter.getBondedDevices()) {
            if (item.getType() == BluetoothDevice.DEVICE_TYPE_CLASSIC || !cmcc(item.getName())) continue;
            paired++;
            only = item;
            if (connected.contains(item)) {
                if (active != null) return null;
                active = item;
            }
        }
        // On some P stacks the system HID connection is not listed as an app GATT client.
        return active != null ? active : paired == 1 ? only : null;
    }

    public String label() { return "遥控器麦克风"; }
    int inputId() { return inputId; }

    public boolean open() {
        if (!supported(context)) { problem = "当前系统未授权蓝牙语音直连"; return false; }
        device = peer();
        if (device == null) { problem = "没有唯一匹配的已配对语音遥控器"; return false; }
        if (cancelled.getAsBoolean() || !allowed()) return false;
        BluetoothGatt gatt = device.connectGatt(context, false, this, BluetoothDevice.TRANSPORT_LE);
        return gatt != null && startProtocol(HidLink.of(gatt));
    }

    boolean startProtocol(HidLink link) {
        connection = link;
        deadline = SystemClock.elapsedRealtime() + 4500;
        if (!await(CONNECT, null, 2000)) return false;
        problem = "蓝牙语音服务未响应";
        // Three notifications every 20 ms. A power-saving keyboard interval can lose syllables.
        try { priorityRaised = connection.priority(BluetoothGatt.CONNECTION_PRIORITY_HIGH); }
        catch (RuntimeException ignored) { }
        if (!connection.discover() || !await(DISCOVER, null, 1800)) return false;
        BluetoothGattService hid = connection.service(HID);
        problem = "未匹配遥控器语音协议";
        if (hid == null) { problem = "未找到蓝牙 HID 服务"; return false; }
        if (!selectReports(hid)) return false;
        if (cancelled.getAsBoolean() || !allowed()) return false;
        problem = "无法订阅遥控器语音";
        if (!subscribeAudio()) return false;
        // Android handles AppOps for AudioRecord. This transport must do the same itself.
        if (cancelled.getAsBoolean() || !allowed()) return false;
        if (ops == null || ops.startOpNoThrow(AppOpsManager.OPSTR_RECORD_AUDIO, Process.myUid(), context.getPackageName())
                != AppOpsManager.MODE_ALLOWED) throw new SecurityException("recording denied");
        recording = true;
        if (cancelled.getAsBoolean() || !allowed()) return false;
        receiver.start();
        receiving = true;
        problem = "遥控器未响应开麦指令";
        // An exception after the write reached the stack still needs mic-off.
        requested = true;
        if (!writeCommand(true)) { requested = false; return false; }
        if (!await(COMMAND, command, 850)) return false;
        problem = "遥控器已连接，未收到语音帧";
        return true;
    }

    private boolean subscribeAudio() {
        // The peripheral's CCCD survives closing an Android GATT client. Snapshot
        // only FC (audio), and never change a subscription owned by the HID host.
        audioCcc = stream.getDescriptor(CCC);
        if (audioCcc == null || !connection.read(audioCcc) || !await(READ, audioCcc, 650)) return false;
        boolean enabled = Arrays.equals(audioCcc.getValue(), BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE);
        if (!enabled && !Arrays.equals(audioCcc.getValue(), BluetoothGattDescriptor.DISABLE_NOTIFICATION_VALUE))
            return false;
        if (cancelled.getAsBoolean() || !connection.notifyAudio(stream, true)) return false;
        localNotifications = true;
        if (enabled) return true;
        if (!audioCcc.setValue(BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE)) return false;
        restoreAudio = true;
        if (!connection.subscribe(audioCcc)) { restoreAudio = false; return false; }
        // Once submitted, complete the write even if Back arrives in this interval.
        return settle(SUBSCRIBE, 800);
    }

    private boolean settle(int type, int millis) {
        long until = SystemClock.elapsedRealtime() + millis;
        while (!disconnected && SystemClock.elapsedRealtime() < until) {
            try {
                Reply reply = responses.poll(20, TimeUnit.MILLISECONDS);
                if (reply != null && reply.type == type && reply.attribute == audioCcc)
                    return reply.status == OK;
            } catch (InterruptedException stopped) {
                Thread.currentThread().interrupt();
                return false;
            }
        }
        return false;
    }

    private boolean restoreSubscription() {
        if (!restoreAudio) return true;
        boolean interrupted = Thread.interrupted();
        try {
            for (int attempt = 0; attempt < 2 && !disconnected; attempt++) {
                responses.clear();
                if (audioCcc.setValue(BluetoothGattDescriptor.DISABLE_NOTIFICATION_VALUE)
                        && connection.subscribe(audioCcc) && settle(SUBSCRIBE, 350)
                        && connection.read(audioCcc) && settle(READ, 350)
                        && Arrays.equals(audioCcc.getValue(), BluetoothGattDescriptor.DISABLE_NOTIFICATION_VALUE))
                    return true;
                SystemClock.sleep(30);
            }
            return false;
        } catch (RuntimeException unavailable) {
            return false;
        } finally {
            if (interrupted) Thread.currentThread().interrupt();
        }
    }

    private boolean allowed() {
        if (!has(context, Manifest.permission.RECORD_AUDIO) || audio == null || audio.isMicrophoneMute()
                || !Device.unlocked(context)) throw new SecurityException("microphone unavailable");
        if (recording && ops.checkOpNoThrow(AppOpsManager.OPSTR_RECORD_AUDIO, Process.myUid(), context.getPackageName())
                != AppOpsManager.MODE_ALLOWED) throw new SecurityException("recording denied");
        return !disconnected;
    }

    private boolean selectReports(BluetoothGattService hid) {
        List<BluetoothGattCharacteristic> all = hid.getCharacteristics();
        StringBuilder signature = new StringBuilder();
        for (BluetoothGattCharacteristic c : all) {
            signature.append(c.getUuid()).append('/').append(c.getInstanceId()).append('/')
                    .append(c.getProperties()).append('/').append(c.getDescriptor(REFERENCE) != null)
                    .append('/').append(c.getDescriptor(CCC) != null).append(';');
        }
        String layout = signature.toString();
        RemoteProfile hint = device != null && device.equals(lastPeer) && layout.equals(lastLayout)
                ? lastProfile : null;
        lastProfile = null;
        RemoteProfile profile = new RemoteProfile();
        if (!readReports(all, profile, hint)) return false;
        if (hint != null && !profile.matches()) {
            profile = new RemoteProfile();
            if (!readReports(all, profile, null)) return false;
        }
        if (!profile.matches()) {
            problem = "语音协议不匹配  ·  " + profile.summary();
            return false;
        }
        command = all.get(profile.command);
        stream = all.get(profile.audio);
        lastPeer = device;
        lastLayout = layout;
        lastProfile = profile;
        return true;
    }

    private boolean readReports(List<BluetoothGattCharacteristic> all, RemoteProfile profile, RemoteProfile hint) {
        // Never subscribe to keys. Use only the HID report metadata to find this audio profile.
        for (int i = 0; i < all.size(); i++) {
            if (hint != null && !hint.includes(i)) continue;
            BluetoothGattCharacteristic c = all.get(i);
            if (!REPORT.equals(c.getUuid())) continue;
            BluetoothGattDescriptor ref = c.getDescriptor(REFERENCE);
            if (ref == null) continue;
            if (cancelled.getAsBoolean()) return false;
            if (!connection.read(ref) || !await(READ, ref, 750)) {
                problem = "无法读取遥控器语音接口";
                return false;
            }
            int flags = c.getProperties();
            profile.add(i, ref.getValue(), (flags & NOTIFY) != 0 && c.getDescriptor(CCC) != null,
                    (flags & (WRITE | WRITE_FAST)) != 0);
        }
        return true;
    }

    private boolean writeCommand(boolean on) {
        // Prefer a write with response when available, especially for the last mic-off.
        command.setWriteType((command.getProperties() & WRITE) != 0 ? BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT
                : BluetoothGattCharacteristic.WRITE_TYPE_NO_RESPONSE);
        if (!command.setValue(new byte[]{(byte) (on ? 1 : 0)})) return false;
        commandPending = true;
        boolean sent = false;
        try {
            sent = connection.write(command);
            return sent;
        } finally {
            if (!sent) commandPending = false;
        }
    }

    private boolean await(int type, Object attribute, int maxMillis) {
        long until = Math.min(deadline, SystemClock.elapsedRealtime() + maxMillis);
        while (!disconnected && !cancelled.getAsBoolean() && SystemClock.elapsedRealtime() < until) {
            try {
                Reply result = responses.poll(25, TimeUnit.MILLISECONDS);
                if (result != null) return result.type == type && result.attribute == attribute && result.status == OK;
            } catch (InterruptedException e) { Thread.currentThread().interrupt(); return false; }
        }
        return false;
    }

    /** 320 samples, zero while waiting for the next fragment, or -1 on disconnect. */
    public int read(short[] pcm) {
        if (!receiving || disconnected) return -1;
        long now = SystemClock.elapsedRealtime();
        if (now >= nextPermissionCheck) {
            if (!allowed()) return -1;
            nextPermissionCheck = now + 200;
        }
        return receiver.read(pcm);
    }

    public boolean damaged() { return receiver.damaged() || disconnected; }
    boolean stopFailed() { return stopFailed; }
    boolean hasFrames() { return receiver.received() > 0; }
    String status() {
        if (hasFrames()) return "已解码 " + receiver.received() + " 帧" + (damaged() ? "，传输有中断" : "");
        if (disconnected) return "蓝牙语音连接已断开";
        return receiver.damaged() ? "语音帧不完整或格式不匹配" : problem;
    }

    private boolean stopRemote() {
        return RemoteMicStop.release(new RemoteMicStop.Link() {
            @Override public boolean connected() { return !disconnected; }

            @Override public boolean idle() {
                // A cancelled start or a late retry may still own the write callback.
                long end = SystemClock.elapsedRealtime() + 320;
                while (commandPending && !disconnected && SystemClock.elapsedRealtime() < end)
                    SystemClock.sleep(10);
                if (commandPending || disconnected) return false;
                responses.clear();
                return true;
            }

            @Override public boolean sendOff() {
                if (writeCommand(false)) return true;
                SystemClock.sleep(40);
                return false;
            }

            @Override public boolean acknowledged() throws InterruptedException {
                Reply result = responses.poll(320, TimeUnit.MILLISECONDS);
                return result != null && result.type == COMMAND && result.attribute == command && result.status == OK;
            }

            @Override public boolean quiet() {
                // A no-response write callback can mean only "queued". Allow the final
                // packets to drain and retry if audio is still flowing.
                long start = SystemClock.elapsedRealtime();
                do {
                    SystemClock.sleep(20);
                    long now = SystemClock.elapsedRealtime();
                    if (now - Math.max(start, lastPacket) >= 120) return true;
                } while (!disconnected && SystemClock.elapsedRealtime() - start < 320);
                return false;
            }
        });
    }

    @Override public void close() {
        receiving = false;
        try {
            if (connection == null) return;
            try {
                boolean stopped = !requested || stopRemote();
                boolean restored = restoreSubscription();
                stopFailed = !stopped || !restored;
            } finally {
                if (localNotifications) {
                    try { connection.notifyAudio(stream, false); }
                    catch (RuntimeException ignored) { }
                }
                if (priorityRaised && !disconnected) {
                    try { connection.priority(BluetoothGatt.CONNECTION_PRIORITY_BALANCED); }
                    catch (RuntimeException ignored) { }
                }
                // Only unregister this client. The HID keyboard stays connected.
                try { connection.close(); } catch (RuntimeException ignored) { }
                connection = null;
            }
            if (stopFailed) {
                if (context.getSharedPreferences(Device.PREFS, 0).getString("source", "").isEmpty())
                    Microphone.systemOnly(context);
                android.util.Log.w("TideVoice", "Remote mic or audio subscription did not return to idle");
            }
        } finally {
            if (recording) {
                recording = false;
                try { ops.finishOp(AppOpsManager.OPSTR_RECORD_AUDIO, Process.myUid(), context.getPackageName()); }
                catch (RuntimeException ignored) { }
            }
            receiver.close();
        }
    }

    private static final class Reply {
        final int type, status;
        final Object attribute;
        Reply(int type, Object attribute, int status) {
            this.type = type; this.attribute = attribute; this.status = status;
        }
    }

    @Override public void onConnectionStateChange(BluetoothGatt g, int status, int state) {
        if (state == BluetoothProfile.STATE_CONNECTED && status == OK) responses.offer(new Reply(CONNECT, null, OK));
        else if (state == BluetoothProfile.STATE_DISCONNECTED || status != OK) disconnected = true;
    }
    @Override public void onServicesDiscovered(BluetoothGatt g, int status) {
        responses.offer(new Reply(DISCOVER, null, status));
    }
    @Override public void onDescriptorRead(BluetoothGatt g, BluetoothGattDescriptor d, int status) {
        responses.offer(new Reply(READ, d, status));
    }
    @Override public void onDescriptorWrite(BluetoothGatt g, BluetoothGattDescriptor d, int status) {
        responses.offer(new Reply(SUBSCRIBE, d, status));
    }
    @Override public void onCharacteristicWrite(BluetoothGatt g, BluetoothGattCharacteristic c, int status) {
        if (c == command) {
            responses.offer(new Reply(COMMAND, c, status));
            commandPending = false;
        }
    }
    @Override public void onCharacteristicChanged(BluetoothGatt g, BluetoothGattCharacteristic c) {
        if (c != stream) return;
        lastPacket = SystemClock.elapsedRealtime();
        if (receiving) receiver.offer(c.getValue());
    }
}
