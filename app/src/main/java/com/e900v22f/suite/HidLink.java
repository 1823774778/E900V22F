package com.e900v22f.suite;

import android.bluetooth.BluetoothGatt;
import android.bluetooth.BluetoothGattCharacteristic;
import android.bluetooth.BluetoothGattDescriptor;
import android.bluetooth.BluetoothGattService;

import java.util.UUID;

/** The small Android GATT surface used after selecting a bonded device. */
interface HidLink extends AutoCloseable {
    boolean priority(int priority);
    boolean discover();
    BluetoothGattService service(UUID id);
    boolean notifyAudio(BluetoothGattCharacteristic audio, boolean enabled);
    boolean read(BluetoothGattDescriptor reference);
    boolean subscribe(BluetoothGattDescriptor notifications);
    boolean write(BluetoothGattCharacteristic command);
    @Override void close();

    @SuppressWarnings("deprecation")
    static HidLink of(BluetoothGatt gatt) {
        return new HidLink() {
            public boolean priority(int value) { return gatt.requestConnectionPriority(value); }
            public boolean discover() { return gatt.discoverServices(); }
            public BluetoothGattService service(UUID id) { return gatt.getService(id); }
            public boolean notifyAudio(BluetoothGattCharacteristic audio, boolean enabled) {
                return gatt.setCharacteristicNotification(audio, enabled);
            }
            public boolean read(BluetoothGattDescriptor reference) { return gatt.readDescriptor(reference); }
            public boolean subscribe(BluetoothGattDescriptor notifications) { return gatt.writeDescriptor(notifications); }
            public boolean write(BluetoothGattCharacteristic command) { return gatt.writeCharacteristic(command); }
            public void close() { gatt.close(); }
        };
    }
}
