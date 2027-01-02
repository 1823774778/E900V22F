"""Drive the Android 9 accessibility filter through two virtual HID devices."""
import json
import re
import subprocess
import time

PACKAGE = 'cn.tide.tv'
KEYBOARD = bytes.fromhex('05 01 09 06 a1 01 05 07 19 e0 29 e7 15 00 25 01 75 01 95 08 81 02 '
                         '95 01 75 08 81 01 95 06 75 08 15 00 25 65 05 07 19 00 29 65 81 00 c0')


def shell(*args):
    return subprocess.check_output(['adb', 'shell', *args], text=True, timeout=15).strip()


def wait_for(condition, message):
    end = time.monotonic() + 15
    while time.monotonic() < end:
        if condition():
            return
        time.sleep(.2)
    raise AssertionError(message)


def bubble():
    return '小潮语音浮窗' in shell('dumpsys', 'window', 'windows')


def enable_filter():
    shell('settings', 'put', 'secure', 'enabled_accessibility_services', PACKAGE + '/.KeyRelay')
    shell('settings', 'put', 'secure', 'accessibility_enabled', '1')
    wait_for(lambda: 'KeyRelay' in shell('dumpsys', 'activity', 'services', PACKAGE), 'key service missing')
    time.sleep(1)


def screen(pattern, absent=None):
    # UIAutomator and a bound key filter compete for the AVD's accessibility
    # connection. Dispatch with KeyRelay enabled, then unbind only to read the
    # resulting page. The HID devices remain connected throughout.
    assert not bubble(), 'voice still visible before inspecting the page'
    shell('settings', 'delete', 'secure', 'enabled_accessibility_services')
    shell('settings', 'put', 'secure', 'accessibility_enabled', '0')
    time.sleep(.5)
    path = '/data/local/tmp/tide-after-voice.xml'
    for _ in range(5):
        try:
            shell('uiautomator', 'dump', path)
            xml = shell('cat', path)
            if re.search(pattern, xml) and (absent is None or not re.search(absent, xml)):
                enable_filter()
                return
        except (subprocess.CalledProcessError, subprocess.TimeoutExpired):
            pass
        time.sleep(.5)
    raise AssertionError('missing settings screen ' + pattern)


def run(device):
    def send(number, command, **kwargs):
        device.stdin.write(json.dumps(dict(id=number, command=command, **kwargs)) + '\n')
        device.stdin.flush()

    def press(usage, number=1):
        send(number, 'report', report=[0, 0, usage, 0, 0, 0, 0, 0])
        time.sleep(.08)
        send(number, 'report', report=[0] * 8)
        time.sleep(.18)

    for i, name in enumerate(('CMCC_Voice_Remote', 'Tide Test Keyboard'), 1):
        send(i, 'register', name=name, vid=0xf010, pid=i, descriptor=list(KEYBOARD))
    wait_for(lambda: 'Tide Test Keyboard' in shell('dumpsys', 'input')
             and 'CMCC_Voice_Remote' in shell('dumpsys', 'input'), 'HID devices missing')
    # UIAutomator suspends accessibility filters during a hierarchy dump. Only
    # examine window titles and focus while testing the bound service.
    shell('am', 'start', '-W', '-n', PACKAGE + '/.HarborActivity')
    enable_filter()
    press(0x3e, 2)  # A desktop F5 must not wake the assistant.
    assert not bubble(), 'keyboard started voice'
    for key in (0x29, 0x4f):  # Escape cancels. Right dismisses and enters the list.
        press(0x3e)
        wait_for(bubble, 'remote F5 did not open the bubble')
        assert any('mCurrentFocus=' in line and 'HarborActivity' in line
                   for line in shell('dumpsys', 'window', 'windows').splitlines()), 'overlay took focus'
        press(key)
        wait_for(lambda: not bubble(), 'overlay did not release the remote')
    press(0x28)  # The first Enter must open Ethernet details.
    assert not bubble(), 'late callback reopened voice'
    # Read the result after dispatch, with the same HID devices still present.
    # Removing the last keyboard can recreate the Activity and reset its page.
    time.sleep(.5)
    screen('网络接口|未连接网线')
    press(0x29)
    screen('有线网络', '网络接口|未连接网线')
    shell('input', 'keyevent', 'KEYCODE_HOME')
    wait_for(lambda: any('mCurrentFocus=' in line and 'HarborActivity' not in line and 'null' not in line
             for line in shell('dumpsys', 'window', 'windows').splitlines()),
             'Home did not leave settings')
    print('Verified desktop F5 isolation, two HID wake-ups, exit by Escape and D-pad, and underlying focus.')
    print('Verified the first Enter, Back and Home after voice, before removing the virtual keyboards.')


if __name__ == '__main__':
    if shell('getprop', 'ro.kernel.qemu') != '1' or shell('getprop', 'ro.build.version.sdk') != '28':
        raise RuntimeError('Android 9 AVD required')
    hid = subprocess.Popen(['adb', 'shell', '-T', 'hid', '-'], stdin=subprocess.PIPE, text=True)
    try:
        run(hid)
    finally:
        hid.stdin.close()
        try:
            hid.wait(timeout=5)
        except subprocess.TimeoutExpired:
            hid.kill()
            hid.wait()
