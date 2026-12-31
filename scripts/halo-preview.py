"""Exercise the unmodified launcher with Suite on the disposable Android 9 AVD."""
from pathlib import Path
import re
import subprocess
import time
import xml.etree.ElementTree as ET

from fh8188.remote import key_policy

SUITE = 'com.e900v22f.suite'
HALO = 'app.halotv.launcher'
HOME = HALO + '/app.orchard.tv.MainActivity'
SETTINGS = SUITE + '/' + SUITE + '.SettingsActivity'
OUT = Path('work/screens')


def adb(*args):
    return subprocess.check_output(['adb', *args], text=True, timeout=60).strip()


def shell(*args):
    return adb('shell', *args)


def focus(component):
    for _ in range(40):
        current = [s for s in shell('dumpsys', 'window', 'windows').splitlines() if 'mCurrentFocus=' in s]
        if any(component in line for line in current):
            return
        time.sleep(.3)
    raise AssertionError((component, current))


def shot(name, *labels):
    time.sleep(.8)
    image = subprocess.check_output(['adb', 'exec-out', 'screencap', '-p'], timeout=15)
    assert image.startswith(b'\x89PNG') and len(image) > 10000, (name, len(image))
    (OUT / (name + '.png')).write_bytes(image)
    if labels:
        focus(SETTINGS)
        for _ in range(3):
            if 'dumped to' in shell('uiautomator', 'dump', '/sdcard/halo.xml'):
                break
        else:
            raise AssertionError('missing hierarchy ' + name)
        data = adb('exec-out', 'cat', '/sdcard/halo.xml')
        (OUT / (name + '.xml')).write_text(data, encoding='utf8')
        shown = [n.get(key, '') for n in ET.fromstring(data).iter('node') for key in ('text', 'content-desc')]
        assert all(any(label in text for text in shown) for label in labels), (name, labels, shown)


def settings(action, *args):
    shell('am', 'start', '-W', '-a', action, '-n', SUITE + '/.SettingsActivity', *args)
    focus(SETTINGS)


def fh_settings_key():
    # The stock AVD has no FH key dispatcher. Its injected SETTINGS goes to
    # AOSP Settings. Exercise the explicit route produced by the firmware patch.
    home = (b'<keyFunction><packageName>com.dangbei.tvlauncher</packageName>'
            b'<className>com.dangbei.launcher.ui.main.MainActivity</className></keyFunction>')
    policy = key_policy(b'<keyType name="singlekey"><keyFunction><keyValue>176</keyValue>'
                        b'<packageName>com.android.settings</packageName>'
                        b'<className>com.android.settings.fh.MainActivity</className></keyFunction>'
                        + home * 2 + b'</keyType>')
    route = ET.fromstring(policy).find("keyFunction[keyValue='176']")
    component = route.findtext('packageName') + '/' + route.findtext('className')
    assert component == SETTINGS, component
    shell('am', 'start', '-W', '-n', component)
    focus(SETTINGS)


def wallpaper():
    return shell('am', 'broadcast', '-a', 'app.orchard.tv.CONFIG', '-n', HALO + '/app.orchard.tv.guard.ConfigReceiver',
                 '--es', 'wallpaper', "''")


def paired_desktop():
    # Use the address displayed by the launcher on this disposable AVD only.
    # Keep the pairing screen and its temporary code out of logs and artifacts.
    shell('input', 'tap', '1131', '146')
    for _ in range(4):
        time.sleep(1)
        ui = adb('exec-out', 'uiautomator', 'dump', '/dev/tty')
        address = re.search(r'http://[0-9.]+:(879\d)/([a-z0-9]{8})/', ui)
        if address:
            break
    assert address, 'HaloTV did not display its phone connection address'
    port, code = address.groups()
    shell('input', 'keyevent', 'BACK')
    settings('com.e900v22f.suite.HALO_SETTINGS')
    time.sleep(.6)
    shell('input', 'keyevent', 'DPAD_CENTER')
    time.sleep(.6)
    subprocess.run(['adb', 'shell', 'input', 'text', code if port == '8790' else port + '/' + code],
                   stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL, timeout=10)
    shell('input', 'keyevent', 'DPAD_DOWN', 'DPAD_CENTER')
    time.sleep(2)
    # A touch on the launcher puts Android into touch mode. Check the actual
    # dialog state before capturing the screen, including when an IME is open.
    ui = adb('exec-out', 'uiautomator', 'dump', '/dev/tty')
    if '连接本机 HaloTV' in ui:
        button = next(n for n in ET.fromstring(ui[:ui.index('</hierarchy>') + 12]).iter('node')
                      if n.get('text') == '连接')
        x1, y1, x2, y2 = map(int, re.findall(r'\d+', button.get('bounds')))
        shell('input', 'tap', str((x1 + x2) // 2), str((y1 + y2) // 2))
        time.sleep(2)
    assert '已选 3/3' in adb('exec-out', 'uiautomator', 'dump', '/dev/tty'), 'Pairing did not finish'
    shot('halo-linked', '已选 3/3', '自动', '右边')
    shell('input', 'keyevent', 'DPAD_DOWN', 'DPAD_DOWN', 'DPAD_DOWN', 'DPAD_RIGHT', 'DPAD_RIGHT', 'DPAD_CENTER')
    time.sleep(1)
    shot('halo-removed', '已选 2/3')
    shell('input', 'keyevent', 'DPAD_CENTER')
    time.sleep(1)
    shell('input', 'keyevent', 'BACK')
    shot('halo-shortcuts', '已选 3/3', '✓ 清理后台', '✓ 扫码设置', '✓ 切换壁纸')
    shell('input', 'keyevent', 'DPAD_DOWN', 'DPAD_RIGHT', 'DPAD_DOWN')
    shot('halo-layout', '每行 4 个', '桌面排列', '应用名称显示')
    shell('input', 'keyevent', 'DPAD_CENTER', 'DPAD_DOWN', 'DPAD_CENTER')
    time.sleep(1)
    shot('halo-layout-saved', '每行 5 个')
    settings('android.settings.SETTINGS')
    shell('input', 'keyevent', 'DPAD_DOWN', 'DPAD_DOWN', 'DPAD_DOWN')
    shot('halo-layout-updated', '每行 5 个')
    print('Verified paired desktop settings, shortcut edits and HaloTV column readback')


def run():
    assert shell('getprop', 'ro.kernel.qemu') == '1' and shell('getprop', 'ro.build.version.sdk') == '28'
    shell('wm', 'size', '1280x720')
    print(adb('install', '-r', 'work/halotv/HaloTV.apk'))
    shell('cmd', 'package', 'set-home-activity', HOME)
    assert HOME in shell('cmd', 'package', 'resolve-activity', '--brief', '-a', 'android.intent.action.MAIN',
                         '-c', 'android.intent.category.HOME')
    shell('input', 'keyevent', 'HOME')
    focus(HOME)
    time.sleep(4)
    shot('halo-home')
    focus(HOME)
    fh_settings_key()
    shot('halo-settings', '网络连接', '桌面外观')
    settings('android.settings.HOME_SETTINGS')
    shot('halo-default', '默认桌面', '当前默认', HALO)
    shell('input', 'keyevent', 'BACK')
    shot('halo-desktop', '默认桌面', '打开 HaloTV', 'HaloTV 应用详情')
    settings('com.e900v22f.suite.HALO_SETTINGS')
    shot('halo-options', '文字与快捷图标', '壁纸与屏保', '桌面文字颜色', '桌面快捷栏')
    shell('input', 'keyevent', 'BACK', 'DPAD_DOWN', 'DPAD_RIGHT', 'DPAD_RIGHT', 'DPAD_DOWN', 'DPAD_CENTER')
    shot('halo-columns', '每行 4 个', '每行 6 个', '每行 8 个')
    shell('input', 'keyevent', 'DPAD_CENTER', 'BACK', 'DPAD_UP', 'DPAD_RIGHT', 'DPAD_RIGHT', 'DPAD_DOWN', 'DPAD_CENTER')
    shot('halo-wallpapers', '山海一日', '黑胶唱片')
    before = wallpaper()
    assert 'wallpaper_before=' in before and 'wallpaper_before=land:sea ' not in before, before
    shell('input', 'keyevent', 'DPAD_DOWN', 'DPAD_CENTER')
    time.sleep(1)
    after = wallpaper()
    assert 'wallpaper_before=land:sea ' in after, after
    shell('am', 'start', '-W', '-n', SUITE + '/.HomeDispatchActivity')
    focus(HOME)
    time.sleep(2)
    shot('halo-sea')
    paired_desktop()
    settings('android.settings.APPLICATION_DETAILS_SETTINGS', '-d', 'package:' + HALO)
    shot('halo-details', HALO, 'HaloTV 桌面设置', '权限明细')
    shell('input', 'keyevent', 'HOME')
    focus(HOME)
    crash = adb('logcat', '-b', 'crash', '-d')
    assert HALO not in crash and SUITE not in crash, crash[-2000:]
    print('Passed HaloTV Standard HOME, FH settings route, default picker, layout, wallpaper readback and application details')


if __name__ == '__main__':
    run()
