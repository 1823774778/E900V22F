#!/usr/bin/env python3
"""Boot contract for the pinned E900V22F filesystem, before sparse/OTA conversion."""

import filecmp
import os
from pathlib import Path
import re
import sys
import xml.etree.ElementTree as ET
import zipfile


def require(ok, message):
    if not ok:
        raise ValueError(message)


def verify_boot(system, vendor, suite, gentv):
    props = (system / 'build.prop').read_bytes().splitlines() + (vendor / 'build.prop').read_bytes().splitlines()
    for key, value in ((b'sys.deflauncher.pkg', b'com.gentv.tv'),
                       (b'sys.deflauncher.cls', b'com.gentv.tv.MainActivity'),
                       (b'debug.sf.nobootanimation', b'0'), (b'service.adb.tcp.port', b'-1')):
        values = [line.split(b'=', 1)[1].strip() for line in props if line.split(b'=')[0].strip() == key]
        require(values == [value], f'wrong or duplicate {key}: {values}')
    home = ET.parse(system / 'etc/preferred-apps/e900-home.xml').find('item')
    require(home.get('name') == 'com.gentv.tv/.MainActivity' and
            home.find("filter/cat[@name='android.intent.category.HOME']") is not None, 'wrong HOME preference')
    for apk, src in ((system / 'priv-app/E900V22FSuite/E900V22FSuite.apk', suite),
                     (system / 'app/GenTV/GenTV.apk', gentv)):
        require(filecmp.cmp(apk, src, shallow=False), f'APK mismatch: {apk}')
        require(apk.stat().st_mode & 0o777 == 0o644, f'bad APK mode: {apk}')
        require(os.getxattr(apk, 'security.selinux').rstrip(b'\0') == b'u:object_r:system_file:s0',
                f'bad APK label: {apk}')
    with zipfile.ZipFile(gentv) as z:
        for name in z.namelist():
            if name.startswith('lib/armeabi-v7a/') and name.endswith('.so'):
                lib = system / 'app/GenTV/lib/arm' / Path(name).name
                require(z.read(name) == lib.read_bytes(), f'JNI mismatch: {name}')
    for path in (system / 'priv-app/SkySettings_new/SkySettings_new.apk',
                 vendor / 'app/MboxLauncher/MboxLauncher.apk', vendor / 'bin/remotecfg',
                 vendor / 'etc/remote.cfg', system / 'bin/bootanimation', system / 'lib/libbootanimation.so'):
        require(path.is_file() and path.stat().st_size, f'boot dependency missing: {path}')
    require(b'service bootanim /system/bin/bootanimation' in (system / 'etc/init/bootanim.rc').read_bytes(),
            'bootanim service missing')
    with zipfile.ZipFile(system / 'media/bootanimation.zip') as z:
        frames = [entry for entry in z.infolist() if entry.filename.endswith('.png')]
        require(z.testzip() is None and z.read('desc.txt') == b'960 540 18\np 0 0 part0\n'
                and len(frames) == 36 and all(e.compress_type == zipfile.ZIP_STORED for e in frames)
                and len({e.CRC for e in frames}) >= 18, 'invalid or static boot animation')
    for script in ('install-recovery', 'add_mobile_properties', 'remotecfg', 'stb_manage_tool', 'wifi_improve'):
        data = (system / f'bin/{script}.sh').read_bytes()
        require(b'service.adb.tcp.port' not in data and b'pm uninstall' not in data, f'unsafe hook: {script}')
    loader = (vendor / 'bin/remotecfg.sh').read_text()
    require(re.findall(r'/vendor/etc/(remote\.tab\d+)', loader) == ['remote.tab1', 'remote.tab2'], 'IR init')
    layout = (vendor / 'usr/keylayout/Vendor_0001_Product_0001.kl').read_bytes()
    for number in (1, 2):
        table = (vendor / f'etc/remote.tab{number}').read_bytes()
        keys = {int(scan, 16): int(key) for scan, key in re.findall(rb'(?m)^\s*(0x\w+)\s+(\d+)', table)}
        for scan, key, android in ((0x88, 102, 'HOME'), (0x95, 158, 'BACK'), (0xce, 97, 'DPAD_CENTER'),
                                   (0xca, 103, 'DPAD_UP'), (0xd2, 108, 'DPAD_DOWN'),
                                   (0x99, 105, 'DPAD_LEFT'), (0xc1, 106, 'DPAD_RIGHT'), (0x8d, 176, 'SETTINGS')):
            require(keys.get(scan) == key and re.search(fr'(?m)^key\s+{key}\s+{android}\b'.encode(), layout),
                    f'IR table {number}: {scan:#x} -> {key} -> {android} broken')
    print('Boot contract: launcher, fallback, Bluetooth settings, JNI, animation and IR keymaps OK')


if __name__ == '__main__':
    verify_boot(*map(Path, sys.argv[1:]))
