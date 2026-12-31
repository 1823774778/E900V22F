#!/usr/bin/env bash
# The disposable x86 AVD uses manifest-only fixtures for the two ARM launchers.
set -euo pipefail
test "$(adb shell getprop ro.kernel.qemu)" = 1
test "$(adb shell getprop ro.build.version.sdk)" = 28
stage=/data/local/tmp/e900-preload
tools="$ANDROID_HOME/build-tools/34.0.0"
keydir=$(mktemp -d)
trap 'rm -f "$keydir/fixture.p12"; rmdir "$keydir"' EXIT
keytool -genkeypair -alias fixture -keyalg RSA -keysize 2048 -validity 2 -dname 'CN=E900 AVD fixture' \
    -keystore "$keydir/fixture.p12" -storepass android -keypass android -noprompt
mkdir -p work/preload
adb shell mkdir "$stage"
sed -e "s|^payload=.*|payload=$stage|" -e "s|^state=.*|state=$stage|" \
    rootfs/e900-preinstall.sh > work/preload/preinstall.sh
adb push work/preload/preinstall.sh "$stage/"

fixture() {
    cat > work/preload/AndroidManifest.xml <<EOF
<manifest xmlns:android="http://schemas.android.com/apk/res/android" package="$2" android:versionCode="1">
    <uses-sdk android:minSdkVersion="28" android:targetSdkVersion="28"/>
    <application android:hasCode="false" android:label="$1">
        <activity android:name="android.app.Activity" android:exported="true">
            <intent-filter>
                <action android:name="android.intent.action.MAIN"/>
                <category android:name="android.intent.category.LAUNCHER"/>
            </intent-filter>
        </activity>
    </application>
</manifest>
EOF
    "$tools/aapt" package -f -M work/preload/AndroidManifest.xml -I "$ANDROID_HOME/platforms/android-34/android.jar" \
        -F work/preload/unsigned.apk
    "$tools/apksigner" sign --ks "$keydir/fixture.p12" --ks-pass pass:android \
        --out "work/preload/$1.apk" work/preload/unsigned.apk
    adb push "work/preload/$1.apk" "$stage/"
}

fixture HTV com.htwmedia.htv
fixture Xiaobai com.xiaobaifile.tv
adb shell sh "$stage/preinstall.sh"
for pkg in com.htwmedia.htv com.xiaobaifile.tv; do
    adb shell pm path "$pkg" | grep -F "package:/data/app/$pkg-"
    adb shell pm list packages -3 | grep -Fx "package:$pkg"
    adb shell test -f "$stage/e900-installed-$pkg"
done
adb shell am start -W -n com.e900v22f.suite/.SystemFolderActivity
for attempt in 1 2 3; do
    if adb shell uiautomator dump /sdcard/preloads.xml | grep -q 'dumped to'; then
        adb exec-out cat /sdcard/preloads.xml > work/screens/preloads.xml
        if grep -Fq '小白文件管理器' work/screens/preloads.xml && grep -Fq 'HTV' work/screens/preloads.xml; then break; fi
    fi
    sleep 1
done
grep -Fq '小白文件管理器' work/screens/preloads.xml
grep -Fq 'HTV' work/screens/preloads.xml
adb exec-out screencap -p > work/screens/preloads.png

# Exercise the global binding from outside the suite after UIAutomator disconnects.
adb shell settings put secure enabled_accessibility_services null
sleep 1
adb logcat -c
adb shell settings put secure enabled_accessibility_services com.e900v22f.suite/.VoiceKeyService
adb shell settings put secure accessibility_enabled 1
adb shell am start -W -n com.xiaobaifile.tv/android.app.Activity
sleep 2
adb shell dumpsys accessibility | grep -i 'VoiceKeyService' || true
adb shell grep '377' /system/usr/keylayout/Generic.kl || true
python3 - <<'PY'
import json
import subprocess
import time

# Consumer page, one 16-bit usage. ADB input injection can bypass accessibility.
descriptor = [0x05, 0x0c, 0x09, 0x01, 0xa1, 0x01, 0x15, 0, 0x26, 0xff, 0x03,
              0x19, 0, 0x2a, 0xff, 0x03, 0x75, 16, 0x95, 1, 0x81, 0, 0xc0]
with subprocess.Popen(['adb', 'shell', '-T', 'hid', '-'], stdin=subprocess.PIPE, text=True) as hid:
    def send(command, **args):
        print(json.dumps(dict(id=1, command=command, **args)), file=hid.stdin, flush=True)

    send('register', name='TV Remote', vid=0xf010, pid=3, descriptor=descriptor)
    time.sleep(2)
    send('report', report=[0x89, 0])
    time.sleep(.15)
    send('report', report=[0, 0])
    time.sleep(1)
PY
adb logcat -d | grep -E 'voice_service|remote_key|htwmedia.htv|TV Remote|FATAL EXCEPTION' | tail -25 || true
for attempt in 1 2 3 4 5; do
    adb shell dumpsys window windows > work/tv-focus.txt
    if grep -E 'mCurrentFocus=.*com.htwmedia.htv/' work/tv-focus.txt; then break; fi
    sleep 1
done
grep 'mCurrentFocus=' work/tv-focus.txt
grep -E 'mCurrentFocus=.*com.htwmedia.htv/' work/tv-focus.txt

for pkg in com.xiaobaifile.tv com.htwmedia.htv; do
    adb uninstall "$pkg"
    adb shell sh "$stage/preinstall.sh"
    adb shell pm list packages -3 > work/after-uninstall.txt
    if grep -Fx "package:$pkg" work/after-uninstall.txt; then exit 1; fi
done
if grep -Fx 'package:com.xiaobaifile.tv' work/after-uninstall.txt; then exit 1; fi
echo 'Verified user installs, launcher entries and persistent uninstalls for both fixtures'
