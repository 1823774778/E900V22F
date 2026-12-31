#!/usr/bin/env bash
# The disposable x86 AVD uses manifest-only fixtures for the two ARM launchers.
set -euo pipefail
test "$(adb shell getprop ro.kernel.qemu)" = 1
test "$(adb shell getprop ro.build.version.sdk)" = 28
stage=/data/local/tmp/e900-preload
tools="$ANDROID_HOME/build-tools/34.0.0"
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
    "$tools/apksigner" sign --ks "$HOME/.android/debug.keystore" --ks-pass pass:android \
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
adb shell uiautomator dump /sdcard/preloads.xml
adb exec-out cat /sdcard/preloads.xml > work/screens/preloads.xml
grep -Fq '小白文件管理器' work/screens/preloads.xml
grep -Fq 'HTV' work/screens/preloads.xml
adb exec-out screencap -p > work/screens/preloads.png

for pkg in com.xiaobaifile.tv com.htwmedia.htv; do
    adb uninstall "$pkg"
    adb shell sh "$stage/preinstall.sh"
    adb shell pm list packages -3 > work/after-uninstall.txt
    if grep -Fx "package:$pkg" work/after-uninstall.txt; then exit 1; fi
done
echo 'Verified user installs, launcher entries and persistent uninstalls for both fixtures'
