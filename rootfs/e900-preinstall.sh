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
preload HTV com.htwmedia.htv
preload Xiaobai com.xiaobaifile.tv

if [ -x /system/bin/opt/etc/factorykillservice.sh ]; then
    sleep 15
    /system/bin/opt/etc/factorykillservice.sh
fi
