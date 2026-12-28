package com.e900v22f.suite;

import android.bluetooth.BluetoothGatt;
import android.bluetooth.BluetoothGattCharacteristic;
import android.bluetooth.BluetoothGattDescriptor;
import android.bluetooth.BluetoothGattService;
import android.bluetooth.BluetoothProfile;
import android.content.Context;

import java.util.Arrays;
import java.util.UUID;

import static android.bluetooth.BluetoothGattCharacteristic.PROPERTY_NOTIFY;
import static android.bluetooth.BluetoothGattCharacteristic.PROPERTY_WRITE;
import static android.bluetooth.BluetoothGattCharacteristic.PROPERTY_WRITE_NO_RESPONSE;

/** Script the peripheral only. The production handshake, permission checks, callbacks and decoder run on Android P. */
@SuppressWarnings("deprecation")
final class HidLinkTest implements HidLink {
    private static UUID uuid(String code) {
        return UUID.fromString("0000" + code + "-0000-1000-8000-00805f9b34fb");
    }

    private static void check(boolean ok, String message) {
        if (!ok) throw new AssertionError(message);
    }

    private final BluetoothGattService hid = new BluetoothGattService(uuid("1812"), BluetoothGattService.SERVICE_TYPE_PRIMARY);
    private final BluetoothGattCharacteristic command, audio, key;
    private final CmccMicrophone mic;
    private final int commandProps;
    private final String scenario;
    private boolean cancel, subscribed, notifications, high;
    private int start, stop, close;

    private BluetoothGattCharacteristic report(int id, int type, int props) {
        BluetoothGattCharacteristic c = new BluetoothGattCharacteristic(uuid("2a4d"), props, 0);
        BluetoothGattDescriptor reference = new BluetoothGattDescriptor(uuid("2908"), BluetoothGattDescriptor.PERMISSION_READ);
        reference.setValue(new byte[]{(byte) id, (byte) type});
        c.addDescriptor(reference);
        if ((props & PROPERTY_NOTIFY) != 0) {
            c.addDescriptor(new BluetoothGattDescriptor(uuid("2902"), BluetoothGattDescriptor.PERMISSION_WRITE));
        }
        hid.addCharacteristic(c);
        return c;
    }

    private HidLinkTest(Context context, String scenario, int props) {
        mic = new CmccMicrophone(context, () -> cancel);
        this.scenario = scenario;
        commandProps = props;
        report(1, 1, PROPERTY_NOTIFY);
        audio = report(0xfc, 1, PROPERTY_NOTIFY);
        key = report(0xf8, 1, PROPERTY_NOTIFY);
        if (!"partial".equals(scenario)) report(0xf9, 1, PROPERTY_NOTIFY);
        command = report(0xfb, props == PROPERTY_WRITE ? 3 : 2, props);
        if ("ambiguous".equals(scenario)) report(0xfb, 2, props);
    }

    @Override public boolean priority(int priority) {
        high = priority == BluetoothGatt.CONNECTION_PRIORITY_HIGH;
        return true;
    }
    @Override public boolean discover() {
        mic.onServicesDiscovered(null, BluetoothGatt.GATT_SUCCESS);
        return true;
    }
    @Override public BluetoothGattService service(UUID id) {
        check(hid.getUuid().equals(id), "wrong service");
        return hid;
    }
    @Override public boolean read(BluetoothGattDescriptor d) {
        check(d.getUuid().equals(uuid("2908")), "read a value other than report metadata");
        mic.onDescriptorRead(null, d, "unreadable".equals(scenario) ? BluetoothGatt.GATT_FAILURE : BluetoothGatt.GATT_SUCCESS);
        return true;
    }
    @Override public boolean notifyAudio(BluetoothGattCharacteristic c, boolean enabled) {
        check(c == audio, "subscribed to a keyboard report");
        notifications = enabled;
        return true;
    }
    @Override public boolean subscribe(BluetoothGattDescriptor d) {
        check(notifications && d == audio.getDescriptor(uuid("2902")), "wrong notification descriptor");
        check(Arrays.equals(d.getValue(), BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE), "wrong subscription value");
        subscribed = true;
        mic.onDescriptorWrite(null, d, "rejected".equals(scenario) ? BluetoothGatt.GATT_FAILURE : BluetoothGatt.GATT_SUCCESS);
        if ("cancel".equals(scenario)) cancel = true;
        return true;
    }
    @Override public boolean write(BluetoothGattCharacteristic c) {
        check(high && subscribed && notifications && c == command, "wrote before subscription or to wrong report");
        int expected = (commandProps & PROPERTY_WRITE_NO_RESPONSE) == 0 ? BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT
                : BluetoothGattCharacteristic.WRITE_TYPE_NO_RESPONSE;
        check(c.getWriteType() == expected && c.getValue().length == 1, "incompatible command");
        int action = c.getValue()[0];
        if (action == 1) {
            start++;
            if ("cancel-start".equals(scenario)) cancel = true;
            key.setValue(new byte[20]);
            mic.onCharacteristicChanged(null, key);
            for (byte[] part : RemoteTest.fragments()) {
                audio.setValue(part);
                mic.onCharacteristicChanged(null, audio);
                Arrays.fill(part, (byte) 0);
            }
        } else {
            check(action == 0 && start == 1, "unexpected stop");
            stop++;
        }
        int result = action == 1 && "start-failed".equals(scenario) ? BluetoothGatt.GATT_FAILURE : BluetoothGatt.GATT_SUCCESS;
        mic.onCharacteristicWrite(null, command, result);
        return true;
    }
    @Override public void close() { close++; }

    private void run() {
        boolean success = "ok".equals(scenario);
        try (CmccMicrophone input = mic) {
            input.onConnectionStateChange(null, BluetoothGatt.GATT_SUCCESS, BluetoothProfile.STATE_CONNECTED);
            boolean opened = input.startProtocol(this);
            check(opened == success, scenario + " unexpected open state " + input.status());
            if (opened) {
                short[] decoded = new short[320];
                check(input.read(decoded) == 0 && input.read(decoded) == 0 && input.read(decoded) == 320, "wrong GATT payload");
                check(!input.damaged() && !Arrays.equals(decoded, new short[320]), "lost callback or captured keys");
            }
        }
        mic.close();
        int expected = success || "cancel-start".equals(scenario) || "start-failed".equals(scenario) ? 1 : 0;
        check(start == expected && stop == expected && close == 1 && !high && !notifications,
                scenario + " microphone not closed exactly once");
    }

    static void verify(Context context) {
        for (String scenario : new String[]{"ok", "partial", "ambiguous", "unreadable", "rejected", "cancel", "cancel-start", "start-failed"})
            new HidLinkTest(context, scenario, PROPERTY_WRITE).run();
        new HidLinkTest(context, "ok", PROPERTY_WRITE_NO_RESPONSE).run();
        new HidLinkTest(context, "ok", PROPERTY_WRITE | PROPERTY_WRITE_NO_RESPONSE).run();
    }
}
