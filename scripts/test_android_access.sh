#!/usr/bin/env bash
# GitHub-hosted, disposable AOSP emulator only. No access to the firmware signing keys.
set -euo pipefail
test "${GITHUB_ACTIONS:-}" = true
sdk="$ANDROID_HOME/cmdline-tools/latest/bin"
tools="$ANDROID_HOME/build-tools/34.0.0"
image='system-images;android-28;default;x86'
export PATH="$ANDROID_HOME/platform-tools:$PATH" ANDROID_AVD_HOME="$HOME/.android/avd"
export ANDROID_SERIAL=emulator-5554
mkdir -p "$ANDROID_AVD_HOME" work/fixture
"$sdk/sdkmanager" 'platform-tools' 'platforms;android-34' 'build-tools;34.0.0' 'emulator' "$image" < <(yes)
echo no | "$sdk/avdmanager" create avd -n access -k "$image" -p "$ANDROID_AVD_HOME/access.avd" --force
sudo chown "$(id -un)" /dev/kvm
adb start-server
"$ANDROID_HOME/emulator/emulator" -avd access -port 5554 -skin 1280x720 -no-window -no-boot-anim \
    -no-audio -no-snapshot -accel on -cores 2 -memory 2048 -gpu swiftshader_indirect >work/emulator.log 2>&1 </dev/null &
cleanup() {
    if [[ $1 != 0 ]]; then
        tail -n 30 work/emulator.log
        timeout 15 adb logcat -d -s TideAccess:E AndroidRuntime:E | tail -n 100 || true
    fi
    timeout 10 adb emu kill || true
}
trap 'cleanup $?' EXIT
gradle --no-daemon -p tide assembleDebug
timeout 180 adb wait-for-device
for i in {1..90}; do
    if [[ $(adb shell getprop sys.boot_completed) == 1 ]]; then break; fi
    sleep 2
done
test "$(adb shell getprop sys.boot_completed)" = 1
test "$(adb shell getprop ro.kernel.qemu)" = 1
test "$(adb shell getprop ro.build.version.sdk)" = 28
adb root
timeout 45 adb wait-for-device
test "$(adb shell id -u)" = 0
adb shell wm dismiss-keyguard
adb shell input keyevent 82
adb install -r tide/build/outputs/apk/debug/*-debug.apk
pkg=cn.tide.fixture
cat >work/fixture/AndroidManifest.xml <<EOF
<manifest xmlns:android="http://schemas.android.com/apk/res/android" package="$pkg" android:versionCode="1">
    <uses-sdk android:minSdkVersion="28" android:targetSdkVersion="28"/>
    <uses-permission android:name="android.permission.SYSTEM_ALERT_WINDOW"/>
    <uses-permission android:name="android.permission.RECORD_AUDIO"/>
    <uses-permission android:name="android.permission.WRITE_SECURE_SETTINGS"/>
    <application android:hasCode="false" android:label="Tide fixture"/>
</manifest>
EOF
"$tools/aapt" package -f -M work/fixture/AndroidManifest.xml -I "$ANDROID_HOME/platforms/android-34/android.jar" \
    -F work/fixture/unsigned.apk
keytool -genkeypair -alias fixture -keyalg RSA -keysize 2048 -validity 2 -dname 'CN=Tide AVD fixture' \
    -keystore work/fixture/test.p12 -storepass android -keypass android -noprompt
"$tools/apksigner" sign --ks work/fixture/test.p12 --ks-pass pass:android \
    --out work/fixture/test.apk work/fixture/unsigned.apk
adb install work/fixture/test.apk
uid=$(adb shell cmd package list packages -U --user 0 "$pkg" | sed -n "s/^package:$pkg uid://p")
[[ "$uid" =~ ^[1-9][0-9]{4}$ ]]
apk=$(adb shell pm path cn.tide.tv | sed -n 's/^package://p')
[[ "$apk" == /data/app/*/base.apk ]]
for action in SETTINGS APPLICATION_SETTINGS NOTIFICATION_SETTINGS ACCESSIBILITY_SETTINGS; do
    adb shell cmd package resolve-activity --brief -a "android.settings.$action" -p cn.tide.tv | grep -F 'HarborActivity'
done
for action in APPLICATION_DETAILS_SETTINGS action.MANAGE_OVERLAY_PERMISSION action.MANAGE_WRITE_SETTINGS; do
    adb shell cmd package resolve-activity --brief -a "android.settings.$action" -d "package:$pkg" -p cn.tide.tv | grep -F 'HarborActivity'
done
# Exercise the same classpath launcher, result pipe and settings writer used on the box.
sed -n '/^tide_access() {$/,/^}$/p' rootfs/e900-preinstall.sh | \
    sed "s|/system/priv-app/Tide/Tide.apk|$apk|" >work/fixture/access.sh
echo 'tide_access "$@"' >>work/fixture/access.sh
adb push work/fixture/access.sh /data/local/tmp/access.sh
access() {
    echo "Testing $1 $2"
    adb shell sh /data/local/tmp/access.sh "$uid" "$pkg" "$1" "$2" 00000000-0000-0000-0000-000000000001
}
access INSPECT allow
adb shell settings get global tide_access_snapshot | jq -e '.notifications == true and .fixed == []'
access NOTIFICATIONS ignore
adb shell settings get global tide_access_snapshot | jq -e '.notifications == false'
access NOTIFICATIONS allow
adb shell settings get global tide_access_snapshot | jq -e '.notifications == true'
for choice in allow ignore; do
    access SYSTEM_ALERT_WINDOW "$choice"
    adb shell cmd appops get --user 0 "$pkg" SYSTEM_ALERT_WINDOW | grep -F "SYSTEM_ALERT_WINDOW: $choice"
    access PERMISSION/android.permission.RECORD_AUDIO "$choice"
    if [[ $choice == allow ]]; then granted=true; else granted=false; fi
    adb shell dumpsys package "$pkg" | grep -F "android.permission.RECORD_AUDIO: granted=$granted"
done
if access PERMISSION/android.permission.WRITE_SECURE_SETTINGS allow; then exit 1; fi
if access PERMISSION/android.permission.CAMERA allow; then exit 1; fi
if access WRITE_SETTINGS allow; then exit 1; fi
echo 'Verified Android 9 routes, notification, overlay and runtime controls and rejected protected/undeclared grants.'
