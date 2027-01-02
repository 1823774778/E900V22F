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
        timeout 15 adb logcat -d -s TideAccess:E AndroidRuntime:E RemoteTest:E TideVoice:W | tail -n 100 || true
    fi
    timeout 10 adb emu kill || true
}
trap 'cleanup $?' EXIT
bash scripts/build_remote_voice.sh preview
gradle --no-daemon -p tide assembleDebug assembleDebugAndroidTest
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

# Exercise the visible Android 9 screen, including a legacy wireless shortcut.
# AVDs with no Ethernet interface should still open the disconnected details.
check_screen() {
    local expect="$1" dump=/data/local/tmp/tide-network.xml
    for attempt in 1 2 3 4 5; do
        adb shell rm -f "$dump"
        if timeout 15 adb shell uiautomator dump "$dump" >/dev/null &&
                adb exec-out cat "$dump" >work/network.xml && grep -Eq "$expect" work/network.xml; then
            if [[ "$expect" == '有线网络' ]] && grep -Eq '无线网络|选择无线|重新扫描|位置服务|Wi-Fi' work/network.xml; then
                echo 'Unexpected wireless network option' >&2
                return 1
            fi
            return 0
        fi
        sleep 1
    done
    echo "Missing settings screen: $expect" >&2
    adb shell dumpsys window windows | grep -E 'mCurrentFocus=' | grep -oE 'HarborActivity|SystemUI|Launcher|ImmersiveModeConfirmation|StatusBar|Keyguard' || true
    grep -oE '确定查看有线网络详情|上下切换分类|返回上一级|确定查看完整地址|确定刷新|查看详情|IPv4|IPv6|媒体音量|已连接|未连接|搜索附近蓝牙设备' work/network.xml | sort -u || true
    # Log only known screen labels, never device addresses or installed applications.
    grep -oE '网络连接|有线网络|网络接口|未连接网线|媒体音量|全部应用|自定义按键|按键绑定应用|校准 TV 键|检测实体 TV 键|第一步|第二步|方向键已收到|双击语音键代替 TV|系统设置权限|当前页面|重新检查' work/network.xml | sort -u || true
    return 1
}
# Suppress the AOSP first-use immersive tutorial on this disposable AVD.
adb shell settings put secure immersive_mode_confirmations confirmed
adb shell am start -W -a android.settings.WIFI_SETTINGS -n cn.tide.tv/.HarborActivity
check_screen '有线网络'
# Leave emulator touch mode and explicitly enter the right pane from the rail.
adb shell input keyevent KEYCODE_DPAD_RIGHT
adb shell input keyevent KEYCODE_DPAD_CENTER
check_screen '网络接口|未连接网线'
if grep -Fq '网络接口' work/network.xml; then
    for label in IPv4 IPv6 'IP 地址' '网关' DNS; do grep -Fq "$label" work/network.xml; done
fi
adb shell input keyevent KEYCODE_BACK
check_screen '有线网络'
if grep -Eq '网络接口|未连接网线' work/network.xml; then exit 1; fi
adb shell input keyevent KEYCODE_DPAD_LEFT
adb shell input keyevent KEYCODE_DPAD_DOWN
check_screen '媒体音量'
echo 'Verified wired-only network settings, Ethernet details and remote navigation on Android 9.'

# Reach the TV comparison page using only remote keys. Test the no-event path,
# cancel the offer, and make sure navigation returns to the original list.
adb shell input keyevent KEYCODE_DPAD_DOWN KEYCODE_DPAD_DOWN
check_screen '自定义按键'
adb shell input keyevent KEYCODE_DPAD_RIGHT KEYCODE_DPAD_CENTER
check_screen 'TV 键与遥控器检测'
for i in {1..7}; do adb shell input keyevent KEYCODE_DPAD_DOWN; done
adb shell input keyevent KEYCODE_DPAD_CENTER
check_screen '检测实体 TV 键'
adb shell input keyevent KEYCODE_DPAD_CENTER
check_screen '按一次方向键'
adb shell input keyevent KEYCODE_DPAD_UP
check_screen '对准盒子短按 TV 键'
adb shell input keyevent KEYCODE_TV
check_screen '已识别为 TV 键'
adb shell input keyevent KEYCODE_DPAD_UP
check_screen '对准盒子短按 TV 键'
sleep 7
check_screen '方向键已收到，未收到新按键'
adb shell input keyevent KEYCODE_DPAD_CENTER
check_screen '快速按两次语音键'
adb shell input keyevent KEYCODE_BACK
check_screen '检测实体 TV 键'
adb shell input keyevent KEYCODE_BACK
check_screen '按键绑定应用'
echo 'Verified TV-key timeout, optional fallback prompt, cancellation and remote navigation.'

adb install -r tide/build/outputs/apk/androidTest/debug/*-debug-androidTest.apk
adb shell pm grant cn.tide.tv android.permission.RECORD_AUDIO
timeout 120 adb shell am instrument -w -r cn.tide.tv.test/cn.tide.tv.RemoteTest | tee work/instrumentation.txt
grep -F 'key releases, CMCC audio rollback and Vosk passed' work/instrumentation.txt
grep -F 'INSTRUMENTATION_CODE: -1' work/instrumentation.txt
python3 scripts/remote_avd.py
check_screen '网络接口|未连接网线'
adb shell input keyevent KEYCODE_BACK
check_screen '有线网络'
if grep -Eq '网络接口|未连接网线' work/network.xml; then exit 1; fi
adb shell input keyevent KEYCODE_HOME
sleep 1
if adb shell dumpsys window windows | grep 'mCurrentFocus=' | grep -Fq HarborActivity; then exit 1; fi
echo 'Verified D-pad, OK, Back and Home after repeated voice overlay sessions.'
