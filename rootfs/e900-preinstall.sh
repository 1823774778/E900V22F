#!/system/bin/sh
# The stock 8188 init service runs this once per boot after bootanim stops.
# Read only Tide's private, short-lived owner request. Fixed operations, never shell input.
apply_access() {
    case "$uid" in [1-9][0-9][0-9][0-9][0-9]) ;; *) return 1 ;; esac
    case "$pkg" in ''|*[!a-zA-Z0-9_.]*|.*) return 1 ;; esac
    case "$choice" in allow|ignore) ;; *) return 1 ;; esac
    [ "$(am get-current-user)" = 0 ] || return 1
    cmd package list packages -U --user 0 "$pkg" | grep -Fxq "package:$pkg uid:$uid" || return 1
    case "$op" in
        INSPECT|NOTIFICATIONS|POLICY|PERMISSION/*|LEGACY/*|LISTENER/*|BATTERY|\
        WRITE_SETTINGS|SYSTEM_ALERT_WINDOW|GET_USAGE_STATS|REQUEST_INSTALL_PACKAGES|PICTURE_IN_PICTURE|RUN_ANY_IN_BACKGROUND)
            tide_access "$uid" "$pkg" "$op" "$choice" "$token" ;;
        *) return 1 ;;
    esac
}

# Always load the image copy. No application-controlled classpath, shell
# fragments or component names are used to start the system helper.
tide_access() {
    snapshot=$(CLASSPATH=/system/priv-app/Tide/Tide.apk /system/bin/app_process /system/bin \
        --nice-name=tide-access cn.tide.tv.SystemAccess "$@") || return 1
    if [ -n "$snapshot" ]; then
        settings put global tide_access_snapshot "$snapshot" || return 1
    fi
    return 0
}

permission_worker() {
    request=/data/user/0/cn.tide.tv/files/permission.request
    last=
    while sleep 1; do
        [ -f "$request" ] && [ ! -L "$request" ] || continue
        [ "$(stat -c %s "$request")" -le 512 ] || continue
        IFS=: read -r token uid pkg op choice extra < "$request" || continue
        case "$token" in ''|*[!a-f0-9-]*) continue ;; esac
        [ -z "$extra" ] && [ "$last" != "$token" ] || continue
        last=$token
        owner=$(stat -c %u "$request") || continue
        [ "$owner" = "$(stat -c %u /data/user/0/cn.tide.tv)" ] || continue
        cmd package list packages -U --user 0 cn.tide.tv | grep -Fxq "package:cn.tide.tv uid:$owner" || continue
        modified=$(stat -c %Y "$request") || continue
        age=$(( $(date +%s) - modified ))
        [ "$age" -ge 0 ] && [ "$age" -lt 12 ] || continue
        if apply_access; then
            settings put global tide_write_result "$token"
        else
            settings put global tide_write_result "failed-$token"
        fi
    done
}

if [ "$1" = permissions ]; then
    if tide_access provision; then
        am broadcast --user 0 -a cn.tide.tv.action.SYSTEM_READY -n cn.tide.tv/.FirstBoot
    else
        log -p e -t TideAccess "System settings provisioning failed; check TideAccess logs"
    fi
    permission_worker
    exit 0
fi

payload=/vendor/etc/e900-preload
state=/data/local

installed() {
    case "$(pm path --user 0 "$1")" in
        package:*) return 0 ;;
        *) return 1 ;;
    esac
}

preload() {
    apk="$payload/$1.apk"
    package="$2"
    marker="$state/e900-installed-$package"
    [ -f "$apk" ] && [ ! -f "$marker" ] || return 0
    if ! installed "$package"; then
        size=$(stat -c %s "$apk") || return 1
        pm install -R --user 0 -S "$size" < "$apk"
    fi
    if installed "$package"; then
        touch "$marker" || log -p e -t E900Preload "Cannot record $package"
    else
        log -p e -t E900Preload "Installation failed for $package"
    fi
}

attempt=0
until installed android; do
    [ "$attempt" -lt 60 ] || break
    sleep 1
    attempt=$((attempt + 1))
done
preload Xiaobai com.xiaobaifile.tv

# The official launcher reads layout.xml once per process. Only provision
# fresh layouts or its own initial, ungrouped order. Leave custom folders alone.
halo=app.halotv.launcher
component=$halo/app.orchard.tv.MainActivity
home_dir=/data/user/0/$halo
seed_layout() {
    prefs=$home_dir/shared_prefs
    layout=$prefs/layout.xml
    [ -d "$home_dir" ] && [ ! -L "$home_dir" ] && [ ! -L "$prefs" ] || return 1
    [ ! -L "$layout" ] && [ ! -e "$layout.bak" ] || return 1
    owner=$(stat -c %u "$home_dir") || return 1
    [ "$owner" -ge 10000 ] || return 1
    if [ ! -d "$prefs" ]; then
        mkdir -m 700 "$prefs" && chown "$owner:$owner" "$prefs" && restorecon "$prefs" || return 1
    fi
    order=folder:tide-system
    if [ -f "$layout" ]; then
        grep -q '<string name="folders">\[\]</string>' "$layout" || return 0
        grep -q 'folders_damaged\|folder:' "$layout" && return 0
        old=$(sed -n 's/.*<string name="order">\([^<]*\)<\/string>.*/\1/p' "$layout")
        case "$old" in
            ''|*[!a-zA-Z0-9_.,:-]*) return 0 ;;
        esac
        for key in $(echo "$old" | tr ',' ' '); do
            case "$key" in
                cn.tide.tv|com.android.settings|com.xiaobaifile.tv|com.fiberhome.starthome) ;;
                *) order=$order,$key ;;
            esac
        done
    fi
    folders='[{"id":"tide-system","name":"系统文件","apps":["cn.tide.tv","com.xiaobaifile.tv"]}]'
    temp=$(mktemp "$prefs/layout.XXXXXX") || return 1
    if [ -f "$layout" ]; then
        sed -e "s|<string name=\"order\">[^<]*</string>|<string name=\"order\">$order</string>|" \
            -e "s|<string name=\"folders\">[^<]*</string>|<string name=\"folders\">$folders</string>|" \
            -e "s|<string name=\"folders_last_valid\">[^<]*</string>|<string name=\"folders_last_valid\">$folders</string>|" \
            "$layout" > "$temp" || return 1
    else
        cat > "$temp" <<EOF
<?xml version="1.0" encoding="utf-8"?>
<map>
    <string name="order">$order</string>
    <string name="folders">$folders</string>
    <string name="folders_last_valid">$folders</string>
    <boolean name="initialized" value="true" />
</map>
EOF
    fi
    grep -q 'folder:tide-system' "$temp" && grep -q '系统文件' "$temp" &&
        chmod 600 "$temp" && chown "$owner:$owner" "$temp" && restorecon "$temp" &&
        mv "$temp" "$layout"
}

# Consume a one-boot request before touching adbd. Never change RSA policy or persistent ports.
apply_debug_once() {
    requested=$(settings get global tide_adb_once)
    case "$requested" in ''|null|0) return 0 ;; esac
    settings delete global tide_adb_once || return 1
    [ "$(settings get global tide_adb_once)" = null ] || return 1
    settings put global tide_adb_result failed
    [ "$(getprop ro.adb.secure)" = 1 ] || return 0
    [ "$(settings get global adb_enabled)" = 1 ] || return 0
    [ "$(getprop init.svc.adbd)" = running ] || return 0
    case "$(getprop persist.adb.tcp.port)" in ''|0|-1) ;; *) return 0 ;; esac
    case "$(getprop service.adb.tcp.port)" in ''|0|-1) ;; *) return 0 ;; esac
    case "$requested" in
        *[!0-9.]*) return 0 ;;
        10.*|192.168.*|172.1[6-9].*|172.2[0-9].*|172.3[01].*) ;;
        *) return 0 ;;
    esac
    # DHCP may finish after bootanim. Never accept unrelated tunnel or cellular addresses.
    tries=0
    until ip -o -4 addr show scope global | grep -E '^[0-9]+: (eth|wlan)[0-9]+ +inet ' | tr -s ' ' | cut -d' ' -f4 |
            cut -d/ -f1 | grep -Fxq "$requested"; do
        [ "$tries" -lt 12 ] || return 0
        sleep 1
        tries=$((tries + 1))
    done
    [ "$(settings get global adb_enabled)" = 1 ] || return 0
    [ "$(getprop init.svc.adbd)" = running ] || return 0
    setprop service.adb.tcp.port 5555 || return 0
    [ "$(getprop service.adb.tcp.port)" = 5555 ] && settings delete global tide_adb_result
}

if [ "$(am get-current-user)" = 0 ]; then
    apply_debug_once
fi

if [ -d "$home_dir" ] && [ ! -f "$state/tide-halo-default" ]; then
    if pm set-home-activity --user 0 "$component"; then
        touch "$state/tide-halo-default"
    fi
fi
if [ -d "$home_dir" ] && [ ! -f "$state/tide-halo-layout" ]; then
    if am force-stop --user 0 "$halo"; then
        if seed_layout; then
            touch "$state/tide-halo-layout"
        else
            log -p w -t E900Preload "Could not initialize HaloTV layout"
        fi
        am start --user 0 -a android.intent.action.MAIN -c android.intent.category.HOME -n "$component"
    fi
fi

if [ -x /system/bin/opt/etc/factorykillservice.sh ]; then
    sleep 15
    /system/bin/opt/etc/factorykillservice.sh
fi
