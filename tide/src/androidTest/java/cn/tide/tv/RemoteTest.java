package cn.tide.tv;

import android.app.Activity;
import android.app.Instrumentation;
import android.bluetooth.BluetoothGatt;
import android.bluetooth.BluetoothGattCharacteristic;
import android.bluetooth.BluetoothGattDescriptor;
import android.bluetooth.BluetoothGattService;
import android.bluetooth.BluetoothProfile;
import android.content.Context;
import android.os.Bundle;
import android.view.KeyEvent;

import org.vosk.Model;
import org.vosk.Recognizer;

import java.io.File;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.util.Arrays;
import java.util.UUID;

import static android.bluetooth.BluetoothGattCharacteristic.PROPERTY_NOTIFY;
import static android.bluetooth.BluetoothGattCharacteristic.PROPERTY_WRITE;
import static android.bluetooth.BluetoothGattCharacteristic.PROPERTY_WRITE_NO_RESPONSE;

/** Runs in the test APK on the disposable Android 9 AVD. Only the BLE peer is scripted. */
public final class RemoteTest extends Instrumentation {
    @Override public void onCreate(Bundle args) {
        super.onCreate(args);
        start();
    }

    private static void check(boolean condition, String reason) {
        if (!condition) throw new AssertionError(reason);
    }

    @Override public void onStart() {
        Bundle result = new Bundle();
        try {
            Context app = getTargetContext();
            runOnMainSync(() -> keys(app));
            for (String step : new String[]{"normal", "already-on", "no-response", "cancel-subscribe",
                    "cancel-start", "start-error", "unreadable", "retry-stop", "restore-error", "ambiguous"})
                new Peer(app, step).verify();
            Microphone.select(app, null);
            model(app);
            result.putString("checks", "key releases, CMCC audio rollback and Vosk passed");
            finish(Activity.RESULT_OK, result);
        } catch (Throwable error) {
            android.util.Log.e("RemoteTest", "Remote regression", error);
            result.putString("failure", error.toString());
            finish(Activity.RESULT_CANCELED, result);
        }
    }

    private void model(Context app) throws Exception {
        File folder = SpeechFiles.SPEECH.file(app);
        for (String entry : SpeechFiles.inventory()) {
            String[] fields = entry.split(" ");
            File output = new File(folder, fields[0]);
            Files.createDirectories(output.getParentFile().toPath());
            if (fields[1].equals("0")) Files.write(output.toPath(), new byte[0]);
            else try (InputStream in = getContext().getAssets().open("listen/" + fields[0])) {
                Files.copy(in, output.toPath(), StandardCopyOption.REPLACE_EXISTING);
            }
            try (InputStream in = Files.newInputStream(output.toPath())) {
                check(TidePackage.digest(in).equals(fields[2]), "unexpected model file " + fields[0]);
            }
        }
        File runtime = SpeechFiles.tunedDecoderFolder(folder);
        check(!folder.equals(runtime), "tuned decoder unavailable");
        try (Model model = new Model(runtime.getAbsolutePath());
             Recognizer recognizer = new Recognizer(model, SpeechBuffer.RATE)) {
            recognizer.setEndpointerDelays(5.5f, SpeechEndpoint.NORMAL, SpeechBuffer.SECONDS);
            short[] pcm = new short[SpeechBuffer.FRAME];
            for (int i = 0; i < 50; i++) recognizer.acceptWaveForm(pcm, pcm.length);
            check(recognizer.getPartialResult().contains("partial"), "no preview");
            check(recognizer.getFinalResult().contains("text"), "no final result");
        }
    }

    private static void keys(Context app) {
        Shortcuts shortcuts = new Shortcuts(app);
        int[] count = {0};
        KeyRelay.Window inspector = new KeyRelay.Window() {
            public boolean observing() { return true; }
            public void inspect(Shortcuts.Stroke stroke) { count[0]++; }
            public boolean microphone() { return false; }
            public void connectionChanged() { }
        };
        for (int key : new int[]{KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_DPAD_RIGHT,
                KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_DPAD_DOWN, KeyEvent.KEYCODE_DPAD_CENTER,
                KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_NUMPAD_ENTER, KeyEvent.KEYCODE_MENU,
                KeyEvent.KEYCODE_0, KeyEvent.KEYCODE_9}) {
            KeyRelay.attach(inspector);
            check(KeyRelay.route(app, shortcuts, new KeyEvent(KeyEvent.ACTION_DOWN, key)), "inspection missed key");
            // Simulate a lost release at the exact moment a surface goes away.
            KeyRelay.detach(inspector);
            check(!KeyRelay.route(app, shortcuts, new KeyEvent(KeyEvent.ACTION_DOWN, key)), "swallowed fresh down");
            check(!KeyRelay.route(app, shortcuts, new KeyEvent(KeyEvent.ACTION_UP, key)), "swallowed fresh up");
        }
        KeyRelay.attach(inspector);
        int previous = count[0];
        KeyEvent tv = new KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_TV);
        KeyEvent up = KeyEvent.changeAction(tv, KeyEvent.ACTION_UP);
        for (KeyEvent event : new KeyEvent[]{tv, KeyEvent.changeTimeRepeat(tv, tv.getEventTime(), 1), up, up})
            check(KeyRelay.route(app, shortcuts, event), "missed TV");
        check(count[0] == previous + 2, "TV repeat or release-only mismatch");
        KeyRelay.detach(inspector);
        for (int key : new int[]{KeyEvent.KEYCODE_BACK, KeyEvent.KEYCODE_POWER, KeyEvent.KEYCODE_ESCAPE}) {
            check(!KeyRelay.route(app, shortcuts, new KeyEvent(KeyEvent.ACTION_DOWN, key)), "intercepted exit");
            check(!KeyRelay.route(app, shortcuts, new KeyEvent(KeyEvent.ACTION_UP, key)), "intercepted exit up");
        }
    }

    private static UUID uuid(String code) {
        return UUID.fromString("0000" + code + "-0000-1000-8000-00805f9b34fb");
    }

    private static final class Peer implements HidLink {
        final BluetoothGattService service = new BluetoothGattService(uuid("1812"), BluetoothGattService.SERVICE_TYPE_PRIMARY);
        final BluetoothGattCharacteristic command, audio;
        final CmccMicrophone mic;
        final String scenario;
        boolean subscribed, local, priority, cancelled;
        int starts, stops, enables, restores, closes;

        Peer(Context app, String scenario) {
            this.scenario = scenario;
            mic = new CmccMicrophone(app, () -> cancelled);
            subscribed = scenario.equals("already-on");
            report(1, 1, PROPERTY_NOTIFY);
            report(0xf8, 1, PROPERTY_NOTIFY);
            report(0xf9, 1, PROPERTY_NOTIFY);
            command = report(0xfb, 2, scenario.equals("no-response") ? PROPERTY_WRITE_NO_RESPONSE : PROPERTY_WRITE);
            audio = report(0xfc, 1, PROPERTY_NOTIFY);
            if (scenario.equals("ambiguous")) report(0xfb, 2, PROPERTY_WRITE);
        }

        BluetoothGattCharacteristic report(int id, int type, int flags) {
            BluetoothGattCharacteristic c = new BluetoothGattCharacteristic(uuid("2a4d"), flags, 0);
            BluetoothGattDescriptor ref = new BluetoothGattDescriptor(uuid("2908"), BluetoothGattDescriptor.PERMISSION_READ);
            ref.setValue(new byte[]{(byte) id, (byte) type});
            c.addDescriptor(ref);
            if ((flags & PROPERTY_NOTIFY) != 0) c.addDescriptor(new BluetoothGattDescriptor(uuid("2902"), 0));
            service.addCharacteristic(c);
            return c;
        }

        public boolean priority(int value) {
            priority = value == BluetoothGatt.CONNECTION_PRIORITY_HIGH;
            return true;
        }
        public boolean discover() { mic.onServicesDiscovered(null, 0); return true; }
        public BluetoothGattService service(UUID id) { return service.getUuid().equals(id) ? service : null; }
        public boolean read(BluetoothGattDescriptor d) {
            if (!d.getUuid().equals(uuid("2908"))) {
                check(d == audio.getDescriptor(uuid("2902")), "read keyboard subscription");
                if (scenario.equals("unreadable")) return false;
                d.setValue(new byte[]{(byte) (subscribed ? 1 : 0), 0});
            }
            mic.onDescriptorRead(null, d, 0);
            return true;
        }
        public boolean notifyAudio(BluetoothGattCharacteristic c, boolean enable) {
            check(c == audio, "local keyboard subscription");
            local = enable;
            return true;
        }
        public boolean subscribe(BluetoothGattDescriptor d) {
            check(local && d == audio.getDescriptor(uuid("2902")), "changed keyboard subscription");
            check(!scenario.equals("already-on"), "changed shared subscription");
            if (Arrays.equals(d.getValue(), BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE)) {
                enables++;
                subscribed = true;
                if (scenario.equals("cancel-subscribe")) cancelled = true;
            } else {
                check(stops >= starts, "disabled before mic-off");
                restores++;
                if (!scenario.equals("restore-error")) subscribed = false;
            }
            mic.onDescriptorWrite(null, d, 0);
            return true;
        }
        public boolean write(BluetoothGattCharacteristic c) {
            check(local && subscribed && priority && c == command, "unexpected command");
            int status = 0;
            if (c.getValue()[0] == 1) {
                starts++;
                if (scenario.equals("cancel-start")) cancelled = true;
                if (scenario.equals("start-error")) status = BluetoothGatt.GATT_FAILURE;
            } else {
                check(c.getValue()[0] == 0 && starts == 1, "unexpected stop");
                if (++stops == 1 && scenario.equals("retry-stop")) return false;
            }
            mic.onCharacteristicWrite(null, c, status);
            return true;
        }
        public void close() { closes++; }

        void verify() {
            boolean preStart = scenario.equals("unreadable") || scenario.equals("ambiguous");
            boolean start = !preStart && !scenario.equals("cancel-subscribe");
            boolean ready = start && !scenario.equals("start-error") && !scenario.equals("cancel-start");
            mic.onConnectionStateChange(null, 0, BluetoothProfile.STATE_CONNECTED);
            try {
                check(mic.startProtocol(this) == ready, "open " + scenario);
            } finally { mic.close(); }
            mic.close();
            boolean failed = scenario.equals("restore-error");
            check(mic.stopFailed() == failed, "release status " + scenario);
            check(starts == (start ? 1 : 0) && stops == starts + (scenario.equals("retry-stop") ? 1 : 0),
                    "unbalanced commands " + scenario);
            check(subscribed == (failed || scenario.equals("already-on")), "changed CCCD " + scenario);
            check(enables == (preStart || scenario.equals("already-on") ? 0 : 1)
                    && restores == (failed ? 2 : enables), "restore count " + scenario);
            check(!priority && !local && closes == 1, "leaked client " + scenario);
        }
    }
}
