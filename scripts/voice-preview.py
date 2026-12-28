#!/usr/bin/env python3
"""Remote and microphone integration tests for the clean, offline Android 9 emulator."""
import json
from pathlib import Path
import subprocess
import time

PACKAGE = 'com.e900v22f.suite'
OUT = Path('work/screens')
# A full HID keyboard. Usage 0x3e gives Linux scan 63 (F5 with AOSP's Generic.kl).
# The instrumentation also replays 8188's exact F12 mapping against the same device.
DESCRIPTOR = bytes.fromhex('05 01 09 06 a1 01 05 07 19 e0 29 e7 15 00 25 01 75 01 95 08 81 02 '
                           '95 01 75 08 81 01 95 06 75 08 15 00 25 65 05 07 19 00 29 65 81 00 c0')


def adb(*args):
    return subprocess.check_output(['adb', *args], text=True, timeout=40).strip()


def shell(*args):
    return adb('shell', *args)


def wait_for(test, label, seconds=10):
    limit = time.monotonic() + seconds
    while time.monotonic() < limit:
        if test():
            return
        time.sleep(.25)
    raise AssertionError(label)


def logs():
    return adb('logcat', '-d', '-s', 'E900Boot:I', 'E900Voice:I', 'E900RemoteTest:I', 'AndroidRuntime:E')


def focused(name):
    return any('mCurrentFocus=' in line and name in line for line in shell('dumpsys', 'window', 'windows').splitlines())


def report(hid, n, cmd, **args):
    hid.stdin.write(json.dumps(dict(id=n, command=cmd, **args)) + '\n')
    hid.stdin.flush()


def press(hid, n, usage):
    report(hid, n, 'report', report=[0, 0, usage, 0, 0, 0, 0, 0])
    time.sleep(.08)
    report(hid, n, 'report', report=[0] * 8)


def run(hid):
    for n, name in enumerate(('CMCC_Voice_Remote', 'Test Keyboard'), 1):
        report(hid, n, 'register', name=name, vid=0xF010, pid=n, descriptor=list(DESCRIPTOR))
    wait_for(lambda: 'Test Keyboard' in shell('dumpsys', 'input') and 'CMCC_Voice_Remote' in shell('dumpsys', 'input'),
             'Android did not register both USB/HID fixtures')
    result = shell('am', 'instrument', '-w', '-r', PACKAGE + '.test/' + PACKAGE + '.RemoteTest')
    print(result)
    assert 'CMCC F12/63 binding passed' in result and 'INSTRUMENTATION_CODE: -1' in result
    shell('am', 'start', '-W', '-n', PACKAGE + '/.SettingsActivity')
    shell('pm', 'grant', PACKAGE, 'android.permission.RECORD_AUDIO')
    adb('logcat', '-c')
    shell('settings', 'put', 'secure', 'enabled_accessibility_services', PACKAGE + '/.VoiceKeyService')
    shell('settings', 'put', 'secure', 'accessibility_enabled', '1')
    wait_for(lambda: 'voice_service  connected' in logs(), 'remote service was not bound')
    shell('am', 'start', '-W', '-a', 'android.settings.SETTINGS', '-p', 'com.android.settings')
    wait_for(lambda: focused('com.android.settings/'), 'expected a different foreground app')
    press(hid, 2, 0x45)  # Desktop F12
    press(hid, 2, 0x3e)  # Desktop scan 63
    time.sleep(.45)
    assert focused('com.android.settings/') and 'remote_key' not in logs(), logs()
    press(hid, 1, 0x3e)
    wait_for(lambda: focused('VoiceAssistantActivity'), 'single press did not open assistant')
    wait_for(lambda: 'capture source=' in logs(), 'no capture attempt after releasing the mic button')
    assert logs().count('remote_key  KEYCODE_F5/63') == 1, logs()
    with (OUT/'voice-button.png').open('wb') as f:
        subprocess.run(['adb', 'exec-out', 'screencap', '-p'], stdout=f, check=True, timeout=10)
    shell('input', 'keyevent', 'BACK')
    wait_for(lambda: 'capture closed' in logs(), 'back did not release microphone')
    shell('input', 'keyevent', 'BACK')
    wait_for(lambda: not focused('VoiceAssistantActivity'), 'assistant did not finish')
    adb('logcat', '-c')
    # An external intent must never stand in for a physical button press.
    shell('am', 'start', '-W', '-a', 'android.intent.action.VOICE_ASSIST', '-n', PACKAGE + '/.VoiceEntryActivity',
          '--ez', PACKAGE + '.AUTO_START', 'true')
    wait_for(lambda: focused('VoiceAssistantActivity'), 'missing manual assistant screen')
    time.sleep(.65)
    assert 'capture source=' not in logs(), 'untrusted intent started recording'
    shell('input', 'keyevent', 'DPAD_CENTER')
    wait_for(lambda: 'capture source=' in logs(), 'manual record did not open microphone')
    shell('input', 'keyevent', 'HOME')
    wait_for(lambda: 'capture closed' in logs(), 'background session left microphone open')
    assert PACKAGE not in adb('logcat', '-d', '-b', 'crash')
    print('Passed real HID dispatch, keyboard isolation, single-tap wake, manual capture, trusted start and background cleanup')


if __name__ == '__main__':
    assert shell('getprop', 'ro.kernel.qemu') == '1' and shell('getprop', 'ro.build.version.sdk') == '28'
    shell('wm', 'size', '1280x720')
    adb('install', '-r', 'app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk')
    device = subprocess.Popen(['adb', 'shell', '-T', 'hid', '-'], stdin=subprocess.PIPE, text=True)
    try:
        run(device)
    except Exception:
        print(logs()[-2300:])
        print(adb('logcat', '-d', '-s', 'Hid', 'HidDevice', 'InputReader:I')[-1100:])
        raise
    finally:
        device.stdin.close()
        try:
            device.wait(timeout=5)
        except subprocess.TimeoutExpired:
            device.kill()
