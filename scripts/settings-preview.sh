#!/usr/bin/env bash
# Only run on the disposable, offline test image started by settings-preview.yml.
set -euo pipefail
out=work/screens
pkg=com.e900v22f.suite
timeout 120 adb wait-for-device
timeout 150 bash -c 'until adb shell getprop sys.boot_completed | grep -q 1; do sleep 2; done'
test "$(adb shell getprop ro.kernel.qemu | tr -d '\r')" = 1
adb shell settings put global device_provisioned 1
adb shell settings put secure user_setup_complete 1
adb shell wm size 1280x720
adb shell wm density 213
adb shell input keyevent KEYCODE_WAKEUP
adb shell wm dismiss-keyguard
adb install -r app/build/outputs/apk/debug/app-debug.apk
adb shell pm grant "$pkg" android.permission.WRITE_SECURE_SETTINGS
adb logcat -c
start() { adb shell am start -W -n "$pkg/.SettingsActivity" -a "android.settings.$1"; sleep 1; }
key() { adb shell input keyevent "$@"; }
shot() {
  sleep 0.6
  adb exec-out screencap -p >"$out/$1.png"
  adb shell dumpsys window windows | grep -m1 'mCurrentFocus=' | grep "$pkg"
}
start SETTINGS
shot home
start SOUND_SETTINGS
shot sound
key DPAD_CENTER
shot volume
key BACK
start DEVICE_INFO_SETTINGS
shot about
