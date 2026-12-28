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
key DPAD_RIGHT DPAD_CENTER
shot sound
key DPAD_CENTER
shot volume
key DPAD_RIGHT DPAD_RIGHT
shot adjust
key BACK
shot cancel
key DPAD_CENTER DPAD_RIGHT DPAD_CENTER
shot save
key BACK
shot return
key DPAD_DOWN DPAD_CENTER
shot voice
key BACK DPAD_RIGHT DPAD_CENTER
shot system
key DPAD_CENTER
shot storage
key BACK BACK DPAD_RIGHT DPAD_CENTER
shot about
key DPAD_DOWN DPAD_DOWN DPAD_DOWN DPAD_DOWN DPAD_DOWN DPAD_DOWN DPAD_DOWN
shot scrolled
start LOCATION_SOURCE_SETTINGS
shot location
key DPAD_CENTER
shot location-prompt
key BACK
start WIRELESS_SETTINGS
shot network
start MANAGE_ALL_APPLICATIONS_SETTINGS
sleep 2
shot apps
start DISPLAY_SETTINGS
shot display
start SETTINGS
shot dashboard
if adb logcat -d -b crash | grep -F "$pkg"; then exit 1; fi
