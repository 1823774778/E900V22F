#!/system/bin/sh
# The stock 8188 init service runs this once per boot after bootanim stops.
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
    folders='[{"id":"tide-system","name":"系统文件","apps":["cn.tide.tv","com.android.settings","com.xiaobaifile.tv"]}]'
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
