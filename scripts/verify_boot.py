#!/usr/bin/env python3
"""Boot contract for the pinned E900V22F filesystem, before sparse/OTA conversion."""

import filecmp
import json
import os
from pathlib import Path
import re
import xml.etree.ElementTree as ET
import zipfile


def require(ok, message):
    if not ok:
        raise ValueError(message)


def write_report(system, vendor, build, destination):
    """Write a redacted, reproducible static boot-chain report.

    The report is deliberately explicit that it is an image contract, not a
    serial-console or real-device result.
    """
    props = (system / 'build.prop').read_bytes().splitlines() + (vendor / 'build.prop').read_bytes().splitlines()
    values = {}
    for key in (b'ro.e900v22f.suite', b'ro.e900v22f.build', b'ro.e900v22f.channel',
                b'sys.deflauncher.pkg', b'sys.deflauncher.cls', b'debug.sf.nobootanimation',
                b'service.adb.tcp.port'):
        found = [line.split(b'=', 1)[1].strip().decode('utf-8', 'replace')
                 for line in props if line.split(b'=')[0].strip() == key]
        values[key.decode()] = found[0] if len(found) == 1 else found
    report = {
        'format': 'e900v22f.boot-contract/v1',
        'build': build,
        'scope': 'static image/package verification only',
        'device_validation': False,
        'device_validation_required': 'board, memory, flashed result, and redacted cold-boot serial log',
        'properties': values,
        'stages': [
            {'stage': 'BL2/DDR', 'status': 'not_evaluated', 'evidence': 'USB bootloader is checked by verify_outputs.py; no hardware log'},
            {'stage': 'U-Boot/DTB', 'status': 'not_evaluated', 'evidence': 'USB boot, dt and dtbo source bytes are checked by verify_outputs.py; no hardware log'},
            {'stage': 'kernel/filesystems', 'status': 'contract_checked', 'evidence': 'system/vendor dependencies; CI also checks ext4 and USB-only fresh 1 GiB cache'},
            {'stage': 'SurfaceFlinger/boot animation', 'status': 'contract_checked', 'evidence': 'boot animation service, 36 non-static PNG frames and debug.sf.nobootanimation=0'},
            {'stage': 'system_server/HOME', 'status': 'contract_checked', 'evidence': 'local HOME properties, preferred activity and explicit fallback components'},
            {'stage': 'IR/remote', 'status': 'contract_checked', 'evidence': 'two independent remote table loads and HOME/BACK/D-pad/SETTINGS mappings'},
        ],
        'runtime_markers': ['E900IR: tab1=<exit> tab2=<exit>', 'E900Boot: home_request',
                            'E900Boot: home_created', 'E900Boot: home_first_draw', 'E900Boot: home_first_key'],
        'next_evidence': [
            'cold boot, reboot and standby-wake observations',
            'redacted serial log split by BL2/DDR, U-Boot/DTB, kernel, SurfaceFlinger, system_server and HOME',
            'only an already-authorized local ADB read-only capture; never enable network ADB',
        ],
    }
    destination = Path(destination)
    destination.parent.mkdir(parents=True, exist_ok=True)
    destination.write_text(json.dumps(report, ensure_ascii=False, indent=2) + '\n', encoding='utf-8')
    print(f'Boot contract report: {destination}')


def verify_boot(system, vendor, suite, gentv, build, report=None):
    require((system / 'build.prop').stat().st_size <= 65536, 'build.prop exceeds recovery file_getprop limit')
    props = (system / 'build.prop').read_bytes().splitlines() + (vendor / 'build.prop').read_bytes().splitlines()
    for key, value in ((b'sys.deflauncher.pkg', b'com.e900v22f.suite'),
                       (b'sys.deflauncher.cls', b'com.e900v22f.suite.HomeActivity'),
                       (b'ro.e900v22f.build', str(build).encode()),
                       (b'ro.e900v22f.channel', b'gxlx3-20240426'), (b'ro.e900v22f.suite', b'1.1.0'),
                       (b'debug.sf.nobootanimation', b'0'), (b'service.adb.tcp.port', b'-1')):
        values = [line.split(b'=', 1)[1].strip() for line in props if line.split(b'=')[0].strip() == key]
        require(values == [value], f'wrong or duplicate {key}: {values}')
    from ota_policy import FINGERPRINT
    require(b'ro.build.fingerprint=' + FINGERPRINT.encode() in props, 'OTA source fingerprint mismatch')
    home = ET.parse(system / 'etc/preferred-apps/e900-home.xml').find('item')
    require(home.get('name') == 'com.e900v22f.suite/.HomeActivity' and
            home.find("filter/cat[@name='android.intent.category.HOME']") is not None, 'wrong HOME preference')
    for apk, src in ((system / 'priv-app/E900V22FSuite/E900V22FSuite.apk', suite),
                     (system / 'app/GenTV/GenTV.apk', gentv)):
        require(filecmp.cmp(apk, src, shallow=False), f'APK mismatch: {apk}')
        require(apk.stat().st_mode & 0o777 == 0o644, f'bad APK mode: {apk}')
        require(os.getxattr(apk, 'security.selinux').rstrip(b'\0') == b'u:object_r:system_file:s0',
                f'bad APK label: {apk}')
        with zipfile.ZipFile(apk) as z:
            for name in z.namelist():
                if name.startswith('lib/armeabi-v7a/') and name.endswith('.so'):
                    lib = apk.parent / 'lib/arm' / Path(name).name
                    require(z.read(name) == lib.read_bytes(), f'JNI mismatch: {name}')
            if src == suite:
                for lib in ('libjnidispatch.so', 'libvosk.so'):
                    require('lib/armeabi-v7a/' + lib in z.namelist(), f'missing voice library {lib}')
                template = Path(__file__).resolve().parents[1] / 'app/src/main/assets/ota/updater-script.in'
                require(z.read('assets/ota/updater-script.in') == template.read_bytes(), 'OTA template differs')
                require(z.getinfo('assets/model-cn/am/final.mdl').file_size > 0, 'no voice model')
    permissions = ET.parse(system / 'etc/permissions/privapp-permissions-e900-suite.xml')
    grants = permissions.find("privapp-permissions[@package='com.e900v22f.suite']")
    require({p.get('name') for p in grants} == {'android.permission.WRITE_SECURE_SETTINGS'}, 'wrong privileges')
    for path in (system / 'priv-app/SkySettings_new/SkySettings_new.apk',
                 vendor / 'app/MboxLauncher/MboxLauncher.apk', vendor / 'bin/remotecfg',
                  vendor / 'etc/remote.cfg', vendor / 'bin/toybox_vendor', system / 'bin/bootanimation',
                  system / 'lib/libbootanimation.so'):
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
    board = (vendor / 'etc/init/hw/init.amlogic.board.rc').read_text()
    require(re.search(r'(?m)^\s*start load_remote\s*$', board) and
            'service load_remote /vendor/bin/sh /vendor/bin/remotecfg.sh' in board and
            'chmod 666 /vendor/bin/remotecfg.sh' not in board, 'bad board IR startup')
    require('set -e' not in loader and 'one=$?' in loader and 'two=$?' in loader and 'E900IR' in loader,
            'IR loads not independent')
    require((vendor / 'bin/log').is_symlink() or (vendor / 'bin/log').is_file(), 'missing IR log tool')
    require('/vendor/etc/remote.conf\n    disabled' in (vendor / 'etc/init/hw/init.amlogic.rc').read_text(),
            'obsolete IR service still active')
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
    if report is not None:
        write_report(system, vendor, build, report)
    print('Boot contract: launcher, fallback, Bluetooth settings, JNI, animation and IR keymaps OK')


if __name__ == '__main__':
    import argparse
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('system', type=Path)
    parser.add_argument('vendor', type=Path)
    parser.add_argument('suite', type=Path)
    parser.add_argument('gentv', type=Path)
    parser.add_argument('build', type=int)
    parser.add_argument('--report', type=Path)
    args = parser.parse_args()
    verify_boot(args.system, args.vendor, args.suite, args.gentv, args.build, args.report)
