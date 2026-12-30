#!/usr/bin/env python3
"""Remote and microphone integration tests for the clean, offline Android 9 emulator."""
import json
from pathlib import Path
import subprocess
import time
import xml.etree.ElementTree as ET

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


def screenshot(name):
    time.sleep(.65)  # Let the activity transition reach the display, not just the focus manager.
    with (OUT / (name + '.png')).open('wb') as f:
        subprocess.run(['adb', 'exec-out', 'screencap', '-p'], stdout=f, check=True, timeout=10)


def saved_binding():
    # Only the test APK is debuggable, on the disposable AVD. Check the actual
    # saved key without using UIAutomator, which would disconnect the service.
    read = subprocess.run(['adb', 'shell', 'run-as', PACKAGE, 'cat', 'shared_prefs/remote.xml'],
                          capture_output=True, text=True, timeout=10)
    if read.returncode and 'remote.xml: No such file or directory' in (read.stdout + read.stderr):
        return ''  # SharedPreferences creates the file only on the first completed write.
    read.check_returncode()
    return ET.fromstring(read.stdout).findtext("string[@name='custom-voice-key']", '')


def learn(hid):
    shell('am', 'start', '-W', '-n', PACKAGE + '/.SettingsActivity', '-a', 'android.settings.BLUETOOTH_SETTINGS')
    wait_for(lambda: focused('SettingsActivity'), 'remote settings not visible')
    time.sleep(.65)
    # Reuse the hierarchy already captured on this AVD. Starting UIAutomator would
    # temporarily suspend the very accessibility service whose key filter we test.
    rows = ET.parse(OUT / 'remote.xml').find('.//node[@class="android.widget.ListView"]')
    index = next(i for i, row in enumerate(rows) if any(n.get('text') == '学习语音键' for n in row.iter('node')))
    shell('input', 'keyevent', *(['DPAD_DOWN'] * index), 'DPAD_CENTER')
    time.sleep(.5)
    press(hid, 1, 0x3e)
    screenshot('voice-confirm')
    assert focused('SettingsActivity') and not saved_binding(), 'key saved before confirmation'
    assert 'capture source=' not in logs(), 'learning triggered microphone'
    shell('input', 'keyevent', 'DPAD_RIGHT', 'DPAD_CENTER')
    wait_for(lambda: saved_binding().startswith('cmcc/'), 'did not save binding')
    assert saved_binding().endswith('/63'), 'wrong physical scan saved'
    screenshot('voice-bound')
    print('Passed HID key learning with the global service enabled')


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
    shell('pm', 'grant', PACKAGE, 'android.permission.RECORD_AUDIO')
    result = subprocess.check_output(['adb', 'shell', 'am', 'instrument', '-w', '-r',
                                      PACKAGE + '.test/' + PACKAGE + '.RemoteTest'], text=True, timeout=95)
    print(result)
    assert 'CMCC F12/63 binding passed, GATT handshake and receiver passed' in result and 'INSTRUMENTATION_CODE: -1' in result
    shell('am', 'start', '-W', '-n', PACKAGE + '/.SettingsActivity')
    adb('logcat', '-c')
    shell('settings', 'put', 'secure', 'enabled_accessibility_services', PACKAGE + '/.VoiceKeyService')
    shell('settings', 'put', 'secure', 'accessibility_enabled', '1')
    wait_for(lambda: 'voice_service  connected' in logs(), 'remote service was not bound')
    learn(hid)
    shell('am', 'start', '-W', '-a', 'android.settings.SETTINGS', '-p', 'com.android.settings')
    wait_for(lambda: focused('com.android.settings/'), 'expected a different foreground app')
    press(hid, 2, 0x45)  # Desktop F12
    press(hid, 2, 0x3e)  # Desktop scan 63
    time.sleep(.45)
    assert focused('com.android.settings/') and 'remote_key' not in logs(), logs()
    press(hid, 1, 0x3e)
    wait_for(lambda: focused('VoiceOrbActivity'), 'single press did not open compact assistant')
    wait_for(lambda: 'capture source=' in logs(), 'no capture attempt after releasing the mic button')
    assert logs().count('remote_key  KEYCODE_F5/63') == 1, logs()
    screenshot('voice-button')
    windows = shell('dumpsys', 'window', 'windows')
    lines = windows.splitlines()
    index = next(i for i, line in enumerate(lines) if 'Window #' in line and 'VoiceOrbActivity' in line)
    print('Orb window:', '\n'.join(lines[index:index+40]))
    import re
    frame = re.search(r'mFrame=\[(\d+),(\d+)\]\[(\d+),(\d+)\]', '\n'.join(lines[index:index+40]))
    assert frame, 'missing orb bounds'
    left, top, right, bottom = map(int, frame.groups())
    assert 0 < left < 160 and top > 360 and right < 960 and bottom <= 720 and bottom-top < 180, frame.groups()
    shell('input', 'keyevent', 'BACK')
    wait_for(lambda: 'capture closed' in logs(), 'back did not release microphone')
    wait_for(lambda: focused('com.android.settings/'), 'back did not restore underlying app')
    # Clearing logcat may leave earlier buffers visible. Count events in this session instead.
    before = logs()
    press(hid, 1, 0x3e)
    wait_for(lambda: focused('VoiceOrbActivity'), 'second press did not reopen orb')
    wait_for(lambda: logs().count('capture source=') > before.count('capture source='),
             'foreground mic key did not restart capture')
    assert logs().count('remote_key') == before.count('remote_key') + 1, 'duplicate wake-up'
    shell('input', 'keyevent', 'BACK')
    wait_for(lambda: logs().count('capture closed') > before.count('capture closed'), 'foreground mic was not released')
    wait_for(lambda: focused('com.android.settings/'), 'orb did not finish')
    manual = logs()
    # An external intent must never stand in for a physical button press.
    shell('am', 'start', '-W', '-a', 'android.intent.action.VOICE_ASSIST', '-n', PACKAGE + '/.VoiceEntryActivity',
          '--ez', PACKAGE + '.AUTO_START', 'true')
    wait_for(lambda: focused('VoiceAssistantActivity'), 'missing manual assistant screen')
    time.sleep(.65)
    assert logs().count('capture source=') == manual.count('capture source='), 'untrusted intent started recording'
    shell('input', 'keyevent', 'DPAD_CENTER')
    wait_for(lambda: logs().count('capture source=') > manual.count('capture source='), 'manual record did not open microphone')
    shell('input', 'keyevent', 'HOME')
    wait_for(lambda: logs().count('capture closed') > manual.count('capture closed'), 'background session left microphone open')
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
