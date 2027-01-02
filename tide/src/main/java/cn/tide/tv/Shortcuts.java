package cn.tide.tv;

import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.provider.Settings;
import android.text.TextUtils;
import android.view.InputDevice;
import android.view.KeyEvent;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/** Only app launchers and a small set of internal screens may be stored as destinations. */
final class Shortcuts {
    static final String HOME = "home";
    static final String TV = "tv";
    static final String MIC = "mic";
    static final String TALK = "talk";
    static final String APP = "app/";
    static final String NETWORK = "network";
    static final String AUDIO = "audio";
    static final String PANEL = "settings";
    private final Context context;
    private final SharedPreferences prefs;

    Shortcuts(Context context) {
        this.context = context;
        prefs = context.getSharedPreferences("tide-buttons", Context.MODE_PRIVATE);
    }

    static final class Stroke {
        final String id, title, description;
        final boolean bindable, direction, confirm;

        Stroke(KeyEvent event) {
            InputDevice source = event.getDevice();
            boolean physical = source != null && !source.isVirtual();
            int code = event.getKeyCode();
            int scan = event.getScanCode();
            String name = source == null ? "系统转发" : source.getName();
            confirm = code == KeyEvent.KEYCODE_DPAD_CENTER || code == KeyEvent.KEYCODE_ENTER
                    || code == KeyEvent.KEYCODE_NUMPAD_ENTER;
            direction = code >= KeyEvent.KEYCODE_DPAD_UP && code <= KeyEvent.KEYCODE_DPAD_RIGHT;
            boolean carrier = RemoteKeys.mobile(name);
            boolean remote = physical && (carrier || knownRemote(source) || (source.getKeyboardType() != InputDevice.KEYBOARD_TYPE_ALPHABETIC
                    && !source.supportsSource(InputDevice.SOURCE_JOYSTICK)));
            boolean television = RemoteKeys.television(code, scan, physical,
                    carrier || (physical && knownRemote(source)), remote);
            boolean mic = code == KeyEvent.KEYCODE_VOICE_ASSIST || code == KeyEvent.KEYCODE_ASSIST
                    || (carrier && physical && scan == 63 && (code == KeyEvent.KEYCODE_F5
                    || code == KeyEvent.KEYCODE_F12 || code == KeyEvent.KEYCODE_STEM_3 || code == KeyEvent.KEYCODE_UNKNOWN))
                    || (code == KeyEvent.KEYCODE_SEARCH && physical && (remote || vendorMic(source, scan)));
            if (code == KeyEvent.KEYCODE_HOME || (remote && (scan == 102 || scan == 172)
                    && (code == KeyEvent.KEYCODE_UNKNOWN || code == KeyEvent.KEYCODE_MOVE_HOME))) {
                id = HOME;
                title = "主页键";
            } else if (television) {
                id = TV;
                title = "TV 键";
            } else if (mic) {
                id = MIC;
                title = "语音键";
            } else {
                id = physical ? source.getDescriptor() + "/" + code + "/" + scan : "";
                title = code == KeyEvent.KEYCODE_UNKNOWN ? "专用键 " + scan
                        : KeyEvent.keyCodeToString(code).replace("KEYCODE_", "") + " 键";
            }
            bindable = !HOME.equals(id) && (television || mic || (remote && dedicated(code, scan)));
            description = "键值 " + code + "   ·   扫描码 " + scan + "   ·   " + name
                    + (physical ? String.format(java.util.Locale.ROOT, "\nVID %04x · PID %04x · sources 0x%x",
                            source.getVendorId(), source.getProductId(), event.getSource()) : "")
                    + (event.getAction() == KeyEvent.ACTION_UP ? "   ·   松开" : "   ·   按下");
        }

        private static boolean knownRemote(InputDevice source) {
            switch ((source.getVendorId() << 16) | source.getProductId()) {
                case 0x1d5ac081: case 0x1d5ac082: case 0x70451820: case 0x75450180:
                case 0x005d0001: case 0x005d0002: case 0x000d3838: case 0x006c2710:
                case 0x05046789: case 0x05080110: return true;
                default: return false;
            }
        }

        private static boolean vendorMic(InputDevice source, int scan) {
            // Some remote firmwares also expose alphanumeric keys on the same input device.
            int device = (source.getVendorId() << 16) | source.getProductId();
            switch (device) {
                case 0x70451820: return scan == 194;
                case 0x005d0002: return scan == 63;
                case 0x1d5ac081:
                case 0x1d5ac082:
                case 0x75450180:
                case 0x005d0001:
                case 0x05080110:
                    return scan == 217;
                default: return false;
            }
        }

        private static boolean dedicated(int key, int scan) {
            if (key == KeyEvent.KEYCODE_UNKNOWN) {
                // Preserve navigation, power and volume even on an incomplete .kl file.
                if (scan <= 0 || (scan >= 1 && scan <= 11) || (scan >= 103 && scan <= 116)) return false;
                return scan != 28 && scan != 102 && scan != 139 && scan != 158 && scan != 172
                        && scan != 176 && scan != 353;
            }
            if (key >= KeyEvent.KEYCODE_PROG_RED && key <= KeyEvent.KEYCODE_PROG_BLUE) return true;
            if (key >= KeyEvent.KEYCODE_F1 && key <= KeyEvent.KEYCODE_F12) return true;
            switch (key) {
                case KeyEvent.KEYCODE_TV_INPUT:
                case KeyEvent.KEYCODE_TV_CONTENTS_MENU:
                case KeyEvent.KEYCODE_TV_MEDIA_CONTEXT_MENU:
                case KeyEvent.KEYCODE_TV_DATA_SERVICE:
                case KeyEvent.KEYCODE_TV_RADIO_SERVICE:
                case KeyEvent.KEYCODE_TV_NETWORK:
                case KeyEvent.KEYCODE_STB_INPUT:
                case KeyEvent.KEYCODE_GUIDE:
                case KeyEvent.KEYCODE_DVR:
                case KeyEvent.KEYCODE_BOOKMARK:
                case KeyEvent.KEYCODE_INFO:
                case KeyEvent.KEYCODE_CAPTIONS:
                case KeyEvent.KEYCODE_MUSIC:
                case KeyEvent.KEYCODE_EXPLORER:
                case KeyEvent.KEYCODE_STEM_1:
                case KeyEvent.KEYCODE_STEM_2:
                case KeyEvent.KEYCODE_STEM_3:
                case KeyEvent.KEYCODE_BUTTON_1:
                case KeyEvent.KEYCODE_BUTTON_2:
                case KeyEvent.KEYCODE_BUTTON_3:
                case KeyEvent.KEYCODE_BUTTON_4:
                    return true;
                default:
                    return scan >= 0x1d0 && scan <= 0x1ff && key > KeyEvent.getMaxKeyCode();
            }
        }
    }

    List<String> learned() {
        List<String> result = new ArrayList<>();
        for (String key : prefs.getAll().keySet()) {
            if (!key.startsWith("dest:")) continue;
            String id = key.substring(5);
            if (!id.equals(TV) && !id.equals(MIC) && resolve(id).equals(id)) result.add(id);
        }
        Collections.sort(result);
        return result;
    }

    String title(String id) {
        if (TV.equals(id)) return "TV 键";
        if (MIC.equals(id)) return "语音键";
        return prefs.getString("name:" + id, "专用键");
    }

    String resolve(String id) {
        if (id.isEmpty() || HOME.equals(id) || TV.equals(id) || MIC.equals(id)) return id;
        if (id.equals(prefs.getString("alias.tv", ""))) return TV;
        if (id.equals(prefs.getString("alias.home", ""))) return HOME;
        return id;
    }

    void alias(String action, String id) {
        if (!TV.equals(action) && !HOME.equals(action)) return;
        SharedPreferences.Editor edit = prefs.edit();
        String other = TV.equals(action) ? HOME : TV;
        if (id.equals(prefs.getString("alias." + other, ""))) edit.remove("alias." + other);
        edit.putString("alias." + action, id).apply();
    }

    String target(String id) {
        if (HOME.equals(id)) return HOME;
        return prefs.getString("dest:" + id, MIC.equals(id) ? TALK : TV.equals(id) ? HOME : "");
    }

    String describe(String target) {
        switch (target) {
            case HOME: return Device.appName(context, home(context).getComponent().getPackageName());
            case TALK: return "小潮助手";
            case NETWORK: return "网络连接";
            case AUDIO: return "画面与声音";
            case PANEL: return "潮汐设置";
            default: return target.startsWith(APP) ? Device.appName(context, target.substring(APP.length())) : "未绑定";
        }
    }

    void save(String id, String title, String target) {
        SharedPreferences.Editor edit = prefs.edit();
        if (target.isEmpty() && !MIC.equals(id) && !TV.equals(id)) {
            edit.remove("dest:" + id).remove("name:" + id);
        } else {
            edit.putString("dest:" + id, target).putString("name:" + id, title);
        }
        edit.apply();
    }

    static Intent home(Context context) {
        Intent intent = new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED);
        String preferred = context.getSharedPreferences(Device.PREFS, 0).getString("home", "");
        ComponentName chosen = ComponentName.unflattenFromString(preferred);
        if (chosen != null) {
            for (android.content.pm.ResolveInfo item : context.getPackageManager().queryIntentActivities(intent, 0)) {
                if (item.activityInfo.exported && chosen.getPackageName().equals(item.activityInfo.packageName)
                        && chosen.getClassName().equals(item.activityInfo.name)) return intent.setComponent(chosen);
            }
        }
        return intent.setClassName(Device.HOME, "app.orchard.tv.MainActivity");
    }

    void perform(String target) {
        if (!Device.unlocked(context)) return;
        boolean ok;
        if (HOME.equals(target)) {
            ok = Device.start(context, home(context));
            if (!ok) ok = Device.start(context, new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
        } else if (TALK.equals(target)) {
            ok = TalkActivity.open(context, true);
        } else if (target.startsWith(APP)) {
            ok = Device.open(context, target.substring(APP.length()));
        } else if (PANEL.equals(target) || NETWORK.equals(target) || AUDIO.equals(target)) {
            ok = Device.start(context, new Intent(context, HarborActivity.class)
                    .setAction(HarborActivity.ROUTE + target)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP));
        } else {
            return;
        }
        if (!ok) SeaActivity.notice(context, "目标不可用，请重新选择按键功能");
    }

    boolean doubleVoice() { return prefs.getBoolean("double-voice-tv", false); }

    void doubleVoice(boolean enabled) { prefs.edit().putBoolean("double-voice-tv", enabled).apply(); }

    boolean enabled() {
        return serviceEnabled(context, new ComponentName(context, KeyRelay.class));
    }

    static boolean serviceEnabled(Context context, ComponentName own) {
        String enabled = Settings.Secure.getString(context.getContentResolver(), Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES);
        if (enabled == null) return false;
        for (String component : enabled.split(":")) {
            if (own.equals(ComponentName.unflattenFromString(component))) return true;
        }
        return false;
    }

    void provision() {
        if (!prefs.getBoolean("initialized", false) && (enabled() || configure(true))) {
            prefs.edit().putBoolean("initialized", true).apply();
        }
    }

    boolean configure(boolean on) {
        return configureService(context, new ComponentName(context, KeyRelay.class), on);
    }

    static boolean configureService(Context context, ComponentName own, boolean on) {
        String field = Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES;
        String before = Settings.Secure.getString(context.getContentResolver(), field);
        List<String> active = new ArrayList<>();
        if (before != null) {
            for (String name : before.split(":")) {
                if (!name.isEmpty() && !own.equals(ComponentName.unflattenFromString(name))) active.add(name);
            }
        }
        if (on) active.add(own.flattenToString());
        if (context.checkSelfPermission(android.Manifest.permission.WRITE_SECURE_SETTINGS)
                != android.content.pm.PackageManager.PERMISSION_GRANTED) return false;
        try {
            if (!Settings.Secure.putString(context.getContentResolver(), field, TextUtils.join(":", active))) return false;
            if (on && !Settings.Secure.putInt(context.getContentResolver(), Settings.Secure.ACCESSIBILITY_ENABLED, 1)) {
                Settings.Secure.putString(context.getContentResolver(), field, before);
                return false;
            }
            return serviceEnabled(context, own) == on;
        } catch (SecurityException denied) {
            return false;
        }
    }
}
