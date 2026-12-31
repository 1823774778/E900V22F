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
adb shell settings put system time_12_24 24
adb shell input keyevent KEYCODE_WAKEUP
adb shell wm dismiss-keyguard
adb install -r app/build/outputs/apk/debug/app-debug.apk
adb shell pm grant "$pkg" android.permission.WRITE_SECURE_SETTINGS
if adb shell cmd package query-activities --brief -a android.settings.SYSTEM_UPDATE_SETTINGS -p "$pkg" | grep -F "$pkg"; then
  echo 'Retired OTA action is still exported'; exit 1
fi
adb logcat -c
start() { adb shell am start -W -n "$pkg/.SettingsActivity" -a "android.settings.$1"; sleep 1; }
key() { adb shell input keyevent "$@"; }
shot() {
  sleep 0.6
  adb exec-out screencap -p >"$out/$1.png"
  adb shell dumpsys window windows | grep 'mCurrentFocus=' | grep "$pkg"
  for attempt in 1 2 3; do
    if adb shell uiautomator dump /sdcard/screen.xml | grep 'dumped to'; then
      adb exec-out cat /sdcard/screen.xml >"$out/$1.xml"
      return
    fi
  done
  echo "No UI hierarchy for $1"; exit 1
}
start SETTINGS
shot home
key DPAD_DOWN DPAD_CENTER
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
key DPAD_DOWN
shot appearance
key DPAD_DOWN DPAD_DOWN DPAD_DOWN DPAD_DOWN DPAD_CENTER
shot voice
key DPAD_DOWN DPAD_DOWN DPAD_DOWN DPAD_DOWN DPAD_CENTER
shot voice-input
key BACK BACK DPAD_RIGHT DPAD_RIGHT DPAD_DOWN
shot voice-online
key DPAD_DOWN DPAD_DOWN DPAD_DOWN DPAD_CENTER
shot voice-direct
key DPAD_CENTER BACK DPAD_DOWN DPAD_DOWN
shot system
key DPAD_CENTER
shot storage
key BACK DPAD_DOWN DPAD_CENTER
shot about
key DPAD_DOWN DPAD_CENTER
shot updates
key DPAD_DOWN DPAD_CENTER
shot recovery-info
key BACK DPAD_DOWN DPAD_CENTER
shot updates-direct
key BACK BACK DPAD_RIGHT DPAD_RIGHT DPAD_DOWN
shot support
# On P, Settings.Secure maps LOCATION_MODE to the GPS/network provider list.
# Reading the raw location_mode database key can give a stale result.
location_state() {
  local providers
  providers=$(adb shell settings get secure location_providers_allowed | tr -d '\r')
  echo "Android 9 providers: $providers"
  case ",$providers," in
    *,gps,*|*,network,*) test "$1" = on ;;
    *) test "$1" = off ;;
  esac
}
adb shell settings put secure location_providers_allowed -gps
adb shell settings put secure location_providers_allowed -network
location_state off
start LOCATION_SOURCE_SETTINGS
shot location
key DPAD_CENTER
shot location-prompt
key DPAD_CENTER
location_state off
key DPAD_CENTER DPAD_RIGHT DPAD_CENTER
sleep 2
shot location-on
location_state on
key DPAD_CENTER DPAD_RIGHT DPAD_CENTER
sleep 2
shot location-off
location_state off
start WIRELESS_SETTINGS
shot network
start MANAGE_ALL_APPLICATIONS_SETTINGS
sleep 2
shot apps
key DPAD_DOWN DPAD_DOWN DPAD_DOWN DPAD_DOWN DPAD_DOWN DPAD_DOWN DPAD_DOWN DPAD_DOWN DPAD_DOWN DPAD_DOWN
shot apps-scroll
key DPAD_CENTER
shot app-details
key DPAD_LEFT
shot apps-return
start DISPLAY_SETTINGS
shot display
start SETTINGS
shot dashboard
key DPAD_DOWN DPAD_DOWN DPAD_DOWN DPAD_DOWN DPAD_DOWN DPAD_CENTER
shot remote
key BACK DPAD_UP DPAD_UP DPAD_UP DPAD_RIGHT DPAD_RIGHT DPAD_RIGHT DPAD_DOWN
shot launcher
for size in 1920x1080 960x540; do
  adb shell am force-stop "$pkg"
  adb shell wm size "$size"
  sleep 2
  start SETTINGS
  shot "home-$size"
  key DPAD_DOWN DPAD_DOWN
  shot "appearance-$size"
  key DPAD_DOWN DPAD_DOWN DPAD_DOWN DPAD_DOWN DPAD_DOWN DPAD_DOWN DPAD_CENTER
  shot "system-$size"
done
python3 scripts/check_screens.py "$out"
if adb logcat -d -b crash | grep -F "$pkg"; then exit 1; fi
