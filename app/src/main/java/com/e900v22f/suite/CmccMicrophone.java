package com.e900v22f.suite;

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
final class CmccMicrophone extends BluetoothGattCallback implements VoiceSignal.Source {
    private static final String PRIVILEGE = "android.permission.BLUETOOTH_PRIVILEGED";
    private static final UUID HID = uuid("1812"), REPORT = uuid("2a4d"),
            REFERENCE = uuid("2908"), CCC = uuid("2902");
    private static final int WRITE = BluetoothGattCharacteristic.PROPERTY_WRITE;
    private static final int WRITE_FAST = BluetoothGattCharacteristic.PROPERTY_WRITE_NO_RESPONSE;
    private static final int NOTIFY = BluetoothGattCharacteristic.PROPERTY_NOTIFY;
    private static final int CONNECT = 1, DISCOVER = 2, READ = 3, SUBSCRIBE = 4, COMMAND = 5;
    private static final int OK = BluetoothGatt.GATT_SUCCESS;
    private final ArrayBlockingQueue<Reply> responses = new ArrayBlockingQueue<>(8);
    private final ArrayBlockingQueue<byte[]> reports = new ArrayBlockingQueue<>(120);
    private final RemoteFrames frames = new RemoteFrames();
    private final Context context;
    private final BooleanSupplier cancelled;
    private final AppOpsManager ops;
    private final AudioManager audio;
    private BluetoothGatt connection;
    private BluetoothGattCharacteristic command;
    private volatile BluetoothGattCharacteristic stream;
    private volatile boolean receiving, disconnected, overrun, commandPending;
    private boolean requested, recording, decoderReady;
    private int corrupt, received;
    private long deadline, nextPermissionCheck;
    private String problem = "蓝牙语音连接未建立";

    CmccMicrophone(Context context, BooleanSupplier cancelled) {
        this.context = context;
        this.cancelled = cancelled;
        ops = context.getSystemService(AppOpsManager.class);
        audio = context.getSystemService(AudioManager.class);
    }

    static boolean supported(Context context) { return SystemRoutes.has(context, PRIVILEGE); }

    private static UUID uuid(String value) {
        return UUID.fromString("0000" + value + "-0000-1000-8000-00805f9b34fb");
    }

    /** No discovery, pairing or connection to a guessed MAC address. */
    private BluetoothDevice peer() {
        BluetoothAdapter adapter = SystemRoutes.bluetooth(context);
        BluetoothManager manager = context.getSystemService(BluetoothManager.class);
        if (adapter == null || !adapter.isEnabled() || manager == null) return null;
        InputDevice input = RemoteKeys.cmccDevice();
        if (input == null) return null;
        List<BluetoothDevice> connected = manager.getConnectedDevices(BluetoothProfile.GATT);
        BluetoothDevice active = null, only = null;
        int paired = 0;
        for (BluetoothDevice item : adapter.getBondedDevices()) {
            if (item.getType() == BluetoothDevice.DEVICE_TYPE_CLASSIC || !RemoteKeys.cmcc(item.getName())) continue;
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

    @Override public String label() { return "遥控器麦克风"; }

    @Override public boolean open() {
        if (!supported(context)) { problem = "当前系统未授权蓝牙语音直连"; return false; }
        BluetoothDevice peer = peer();
        if (peer == null) { problem = "没有唯一匹配的已配对语音遥控器"; return false; }
        if (cancelled.getAsBoolean() || !allowed()) return false;
        // Keep the decoder off the key dispatch thread, including first library load.
        RemoteDecoder.reset();
        decoderReady = true;
        deadline = SystemClock.elapsedRealtime() + 4500;
        connection = peer.connectGatt(context, false, this, BluetoothDevice.TRANSPORT_LE);
        if (connection == null || !await(CONNECT, null, 2000)) return false;
        problem = "蓝牙语音服务未响应";
        if (!connection.discoverServices() || !await(DISCOVER, null, 1800)) return false;
        BluetoothGattService hid = connection.getService(HID);
        problem = "未匹配遥控器语音协议";
        if (hid == null || !selectReports(hid)) return false;
        if (cancelled.getAsBoolean() || !allowed()) return false;
        problem = "无法订阅遥控器语音";
        if (!connection.setCharacteristicNotification(stream, true)) return false;
        BluetoothGattDescriptor ccc = stream.getDescriptor(CCC);
        if (ccc == null || !ccc.setValue(BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE)
                || !connection.writeDescriptor(ccc) || !await(SUBSCRIBE, ccc, 800)) return false;
        // Android handles AppOps for AudioRecord. This transport must do the same itself.
        if (cancelled.getAsBoolean() || !allowed()) return false;
        if (ops == null || ops.startOpNoThrow(AppOpsManager.OPSTR_RECORD_AUDIO, Process.myUid(), context.getPackageName())
                != AppOpsManager.MODE_ALLOWED) throw new SecurityException("recording denied");
        recording = true;
        if (cancelled.getAsBoolean() || !allowed()) return false;
        receiving = true;
        problem = "遥控器未响应开麦指令";
        commandPending = true;
        if (!writeCommand(true)) return false;
        requested = true;
        if (!await(COMMAND, command, 850)) return false;
        problem = "遥控器已连接，未收到语音帧";
        return true;
    }

    private boolean allowed() {
        if (!SystemRoutes.has(context, Manifest.permission.RECORD_AUDIO) || audio == null || audio.isMicrophoneMute()
                || !RemoteKeys.allowed(context)) throw new SecurityException("microphone unavailable");
        if (recording && ops.checkOpNoThrow(AppOpsManager.OPSTR_RECORD_AUDIO, Process.myUid(), context.getPackageName())
                != AppOpsManager.MODE_ALLOWED) throw new SecurityException("recording denied");
        return !disconnected;
    }

    private boolean selectReports(BluetoothGattService hid) {
        RemoteProfile profile = new RemoteProfile();
        List<BluetoothGattCharacteristic> all = hid.getCharacteristics();
        // Never subscribe to keys. Use only the HID report metadata to find this audio profile.
        for (BluetoothGattCharacteristic c : all) {
            if (!REPORT.equals(c.getUuid())) continue;
            BluetoothGattDescriptor ref = c.getDescriptor(REFERENCE);
            if (ref == null) continue;
            if (cancelled.getAsBoolean() || !connection.readDescriptor(ref) || !await(READ, ref, 750)) return false;
            int flags = c.getProperties();
            profile.add(c.getInstanceId(), ref.getValue(), (flags & NOTIFY) != 0 && c.getDescriptor(CCC) != null,
                    (flags & (WRITE | WRITE_FAST)) != 0);
        }
        if (!profile.matches()) return false;
        for (BluetoothGattCharacteristic c : all) {
            if (!REPORT.equals(c.getUuid())) continue;
            if (c.getInstanceId() == profile.command) command = c;
            if (c.getInstanceId() == profile.audio) stream = c;
        }
        return stream != null && command != null;
    }

    private boolean writeCommand(boolean on) {
        command.setWriteType((command.getProperties() & WRITE) != 0 ? BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT
                : BluetoothGattCharacteristic.WRITE_TYPE_NO_RESPONSE);
        return command.setValue(new byte[]{(byte) (on ? 1 : 0)}) && connection.writeCharacteristic(command);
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
    @Override public int read(short[] pcm) {
        if (!receiving || disconnected) return -1;
        long now = SystemClock.elapsedRealtime();
        if (now >= nextPermissionCheck) {
            if (!allowed()) return -1;
            nextPermissionCheck = now + 200;
        }
        try {
            byte[] value = reports.poll(18, TimeUnit.MILLISECONDS);
            if (value == null) return 0;
            byte[] frame = frames.offer(value);
            Arrays.fill(value, (byte)0);
            if (frame == null) return 0;
            int status = RemoteDecoder.decode(frame, pcm);
            Arrays.fill(frame, (byte)0);
            if (status != 1) {
                corrupt++;
                if (received == 0) return corrupt > 15 ? -1 : 0;
                if (status < 0) return -1;
            } else received++;
            return 320;
        } catch (InterruptedException e) { Thread.currentThread().interrupt(); return -1; }
    }

    @Override public boolean damaged() { return overrun || frames.dropped > 0 || corrupt > 0 || disconnected; }
    String status() {
        if (received > 0) return "已解码 " + received + " 帧" + (damaged() ? "，传输有中断" : "");
        if (disconnected) return "蓝牙语音连接已断开";
        return corrupt > 0 || frames.dropped > 0 ? "语音帧不完整或格式不匹配" : problem;
    }

    @Override public void close() {
        receiving = false;
        if (connection != null) {
            if (requested && !disconnected) {
                // A cancel can race the start acknowledgement. Finish only our own command
                // and allow a bounded period for the mic-off transaction before unregistering.
                long end = SystemClock.elapsedRealtime() + 400;
                try {
                    while (commandPending && !disconnected && SystemClock.elapsedRealtime() < end) SystemClock.sleep(10);
                    responses.clear();
                    while (!disconnected && SystemClock.elapsedRealtime() < end + 80) {
                        if (writeCommand(false)) {
                            responses.poll(200, TimeUnit.MILLISECONDS);
                            break;
                        }
                        SystemClock.sleep(16);
                    }
                } catch (InterruptedException e) { Thread.currentThread().interrupt(); }
                catch (RuntimeException ignored) { }
            }
            // Do not disable the shared HID host's CCCD or disconnect the user's keyboard.
            try { if (stream != null) connection.setCharacteristicNotification(stream, false); }
            catch (RuntimeException ignored) { }
            try { connection.close(); } catch (RuntimeException ignored) { }
            connection = null;
        }
        if (recording) {
            recording = false;
            try { ops.finishOp(AppOpsManager.OPSTR_RECORD_AUDIO, Process.myUid(), context.getPackageName()); }
            catch (RuntimeException ignored) { }
        }
        if (decoderReady) RemoteDecoder.reset();
        frames.clear();
        byte[] data;
        while ((data = reports.poll()) != null) Arrays.fill(data, (byte)0);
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
        responses.offer(new Reply(COMMAND, c, status));
        commandPending = false;
    }
    @Override public void onCharacteristicChanged(BluetoothGatt g, BluetoothGattCharacteristic c) {
        if (!receiving || c != stream) return;
        byte[] data = c.getValue();
        if (data == null || data.length != 20 || !reports.offer(data.clone())) overrun = true;
    }
}
