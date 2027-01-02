package cn.tide.tv;

import android.content.Intent;
import android.net.Uri;
import android.provider.Settings;
import cn.tide.tv.AccessPolicy.Special;

/** Shared by the boot-time preferred activity setup and on-screen routing. */
final class SettingsRoutes {
    static final String[] GENERAL = {
        "android.settings.SETTINGS",
        "android.settings.WIFI_SETTINGS",
        "android.settings.WIRELESS_SETTINGS",
        "android.settings.BLUETOOTH_SETTINGS",
        "android.settings.DISPLAY_SETTINGS",
        "android.settings.SOUND_SETTINGS",
        "android.settings.DATE_SETTINGS",
        "android.settings.INPUT_METHOD_SETTINGS",
        "android.settings.INTERNAL_STORAGE_SETTINGS",
        "android.settings.APPLICATION_SETTINGS",
        "android.settings.MANAGE_APPLICATIONS_SETTINGS",
        "android.settings.MANAGE_ALL_APPLICATIONS_SETTINGS",
        "android.settings.NOTIFICATION_SETTINGS",
        "android.settings.APP_NOTIFICATION_SETTINGS",
        "android.settings.ACTION_NOTIFICATION_LISTENER_SETTINGS",
        "android.settings.ACCESSIBILITY_SETTINGS",
        "android.settings.action.MANAGE_OVERLAY_PERMISSION",
        "android.settings.action.MANAGE_WRITE_SETTINGS",
        "android.settings.USAGE_ACCESS_SETTINGS",
        "android.settings.MANAGE_UNKNOWN_APP_SOURCES",
        "android.settings.NOTIFICATION_POLICY_ACCESS_SETTINGS",
        "android.settings.IGNORE_BATTERY_OPTIMIZATION_SETTINGS",
        "android.settings.PICTURE_IN_PICTURE_SETTINGS"
    };
    static final String[] APPLICATION = {
        "android.settings.APPLICATION_DETAILS_SETTINGS",
        "android.settings.action.MANAGE_OVERLAY_PERMISSION",
        "android.settings.action.MANAGE_WRITE_SETTINGS",
        "android.settings.USAGE_ACCESS_SETTINGS",
        "android.settings.MANAGE_UNKNOWN_APP_SOURCES",
        "android.settings.PICTURE_IN_PICTURE_SETTINGS"
    };

    static int category(String action) {
        if (action == null) return -1;
        switch (action) {
            case Settings.ACTION_WIFI_SETTINGS:
            case Settings.ACTION_WIRELESS_SETTINGS: return 0;
            case Settings.ACTION_DISPLAY_SETTINGS:
            case Settings.ACTION_SOUND_SETTINGS: return 1;
            case Settings.ACTION_BLUETOOTH_SETTINGS:
            case Settings.ACTION_INPUT_METHOD_SETTINGS: return 3;
            case Settings.ACTION_ACCESSIBILITY_SETTINGS: return 6;
            case Settings.ACTION_DATE_SETTINGS:
            case Settings.ACTION_INTERNAL_STORAGE_SETTINGS: return 7;
            case Settings.ACTION_SETTINGS: return -1;
            default:
                for (String item : GENERAL) if (item.equals(action)) return 2;
                for (String item : APPLICATION) if (item.equals(action)) return 2;
                return -1;
        }
    }

    static void open(HarborActivity host, Intent intent, SettingsPages menus, RadioPages radios) {
        String action = intent.getAction();
        if (action == null) return;
        SystemPages pages = new SystemPages(host);
        switch (action) {
            case Settings.ACTION_BLUETOOTH_SETTINGS: radios.bluetooth(); return;
            case Settings.ACTION_DATE_SETTINGS: menus.clock(); return;
            case Settings.ACTION_DISPLAY_SETTINGS: pages.display(); return;
            case Settings.ACTION_INTERNAL_STORAGE_SETTINGS: pages.storage(); return;
            case Settings.ACTION_INPUT_METHOD_SETTINGS: pages.keyboard(); return;
            case Settings.ACTION_ACCESSIBILITY_SETTINGS: pages.special(Special.ACCESSIBILITY); return;
            default: if (category(action) != 2) return;
        }
        Uri uri = intent.getData();
        String pkg = uri != null && "package".equals(uri.getScheme()) ? uri.getSchemeSpecificPart()
                : intent.getStringExtra(Settings.EXTRA_APP_PACKAGE);
        if (pkg == null) pkg = intent.getStringExtra("app_package");
        Special access = special(action);
        if (pkg != null && !pkg.isEmpty()) {
            if (Device.stock(pkg)) pkg = host.getPackageName();
            pages.details(pkg, Device.appName(host, pkg), access);
        } else if (access != null) pages.special(access);
        else if (Settings.ACTION_MANAGE_APPLICATIONS_SETTINGS.equals(action)
                || Settings.ACTION_MANAGE_ALL_APPLICATIONS_SETTINGS.equals(action)) menus.allApps();
    }

    static Special special(String action) {
        switch (action) {
            case Settings.ACTION_MANAGE_OVERLAY_PERMISSION: return Special.SYSTEM_ALERT_WINDOW;
            case Settings.ACTION_MANAGE_WRITE_SETTINGS: return Special.WRITE_SETTINGS;
            case Settings.ACTION_USAGE_ACCESS_SETTINGS: return Special.GET_USAGE_STATS;
            case Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES: return Special.REQUEST_INSTALL_PACKAGES;
            case Settings.ACTION_NOTIFICATION_POLICY_ACCESS_SETTINGS: return Special.POLICY;
            case Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS: return Special.LISTENER;
            case Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS: return Special.BATTERY;
            case "android.settings.PICTURE_IN_PICTURE_SETTINGS": return Special.PICTURE_IN_PICTURE;
            case "android.settings.NOTIFICATION_SETTINGS":
            case Settings.ACTION_APP_NOTIFICATION_SETTINGS: return Special.NOTIFICATIONS;
            default: return null;
        }
    }

    private SettingsRoutes() { }
}
