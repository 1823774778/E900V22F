#!/usr/bin/env python3
"""Build and verify the 8188/GXLX3 USB image. All changes are offline."""
import argparse
import json
import os
from pathlib import Path
import re
import shutil
import subprocess
import zipfile

from fh8188 import contract, media, panel, recovery, remote
from fh8188.filesystem import Transaction
from fh8188.panel import require

ROOT = Path(__file__).resolve().parents[1]
USB = 'E900V22F-Suite-USB.img'
VERSION = '1.23.0'
# Publish the signed Tide update alongside the USB release.
TIDE_OTA = True
XIAOBAI_CERT = '6e4cead8b3b709913b83a18563cfb9437903626a3acae4ffd092005a09610c0d'
REMOVED = ['/priv-app/FHStartHome', '/app/Launcher', '/preinstall', '/app/FHMediaCenter', '/app/ExtServiced.apk',
           '/app/SystemXiri_release-2.0.4',
           '/app/SoftDetector_V6.1.0_20220905_37284_x087_encrypt.apk']


def changelog():
    text = (ROOT / 'CHANGELOG.md').read_text(encoding='utf8')
    section = text.split('\n## ', 2)
    require(len(section) > 1, 'missing release notes')
    title, _, body = section[1].strip().partition('\n')
    version = title.partition(' ')[0]
    require(re.fullmatch(r'\d+\.\d+\.\d+', version) and 0 < len(body.strip()) <= 1200, 'invalid current changelog')
    require(version == VERSION, 'wrong changelog version')
    return version, body.strip()


def properties(data, updates):
    keys = {k.encode() for k in updates}
    lines = [line for line in data.splitlines(keepends=True) if line.partition(b'=')[0].strip() not in keys]
    return b''.join(lines).rstrip(b'\r\n') + b'\n# E900V22F Suite\n' + b''.join(
        f'{k}={v}\n'.encode() for k, v in updates.items())


def check_apks(halotv, tools):
    apps = [(halotv, remote.HALOTV, remote.HALO_SHA256, remote.HALO_CERT),
            (contract.XIAOBAI_APK, contract.XIAOBAI, contract.XIAOBAI_SHA256, XIAOBAI_CERT)]
    for path, package, digest, signer in apps:
        require(media.sha256(path) == digest, 'unexpected APK: ' + package)
        cert = subprocess.check_output([tools / 'apksigner', 'verify', '--min-sdk-version', '28', '--print-certs', path])
        require(signer.encode() in cert and b'Signer #2' not in cert, 'signature mismatch: ' + package)
        details = subprocess.check_output([tools / 'aapt', 'dump', 'badging', path])
        sdk = re.search(rb"sdkVersion:'(\d+)'", details)
        require(f"package: name='{package}'".encode() in details and sdk and int(sdk[1]) <= 28
                and b'application-debuggable' not in details, 'unexpected Android 9 package: ' + package)
        with zipfile.ZipFile(path) as apk:
            require(apk.testzip() is None, 'damaged APK: ' + package)
            libs = [name for name in apk.namelist() if name.startswith('lib/') and name.endswith('.so')]
            require(not libs or any(name.startswith(('lib/armeabi-v7a/', 'lib/armeabi/')) for name in libs),
                    'missing ARM32 support: ' + package)
        if package == remote.HALOTV:
            tree = subprocess.check_output([tools / 'aapt', 'dump', 'xmltree', path, 'AndroidManifest.xml'])
            code = re.search(rb"versionCode='(\d+)'", details)
            require(code and int(code[1]) >= 443
                    and f"versionName='{os.environ['HALO_VERSION']}'".encode() in details
                    and remote.HALO_ACTIVITY.encode() in tree and b'android.intent.category.HOME"' in tree,
                    'HaloTV Standard HOME is missing')
        else:
            require(b'launchable-activity:' in details, 'Xiaobai launcher entry is missing')
        print(f'{package} {path.stat().st_size} bytes, signature and ABI verified')


def check_tide(path, tools, build):
    result = subprocess.check_output([tools / 'apksigner', 'verify', '--min-sdk-version', '28', '--print-certs', path])
    expected = b'590f48560b220da12bc0ae0be0c4ea029e5fc524375239be329bf41745832153'
    require(expected in result and b'Signer #2' not in result, 'wrong Tide signing identity')
    info = subprocess.check_output([tools / 'aapt', 'dump', 'badging', path])
    require(f"package: name='{remote.SETTINGS}'".encode() in info and f"versionCode='{build}'".encode() in info
            and remote.SETTINGS_ACTIVITY.encode() in info and b'application-debuggable' not in info,
            'unexpected Tide package or version')
    with zipfile.ZipFile(path) as apk:
        require(apk.testzip() is None, 'invalid Tide APK')
        require(apk.read('assets/HaloTV-MIT.txt') == (ROOT / 'tide/src/main/assets/HaloTV-MIT.txt').read_bytes(),
                'missing settings source notice')
        require(not any(name.startswith('assets/listen/') or name.lower().endswith(('.gguf', '.fst', '.mdl'))
                        for name in apk.namelist()), 'bundled model detected')


def install_app(tx, apk, destination):
    prefix = destination.rsplit('/', 1)[0]
    tx.mkdir(prefix)
    tx.write(destination, apk)
    with zipfile.ZipFile(apk) as z:
        libs = [key for key in z.namelist() if re.fullmatch(r'lib/armeabi-v7a/lib[\w.-]+\.so', key)]
        if any(k.startswith('lib/') and k.endswith('.so') for k in z.namelist()):
            require(libs, 'missing ARM libraries')
            tx.mkdir(prefix + '/lib')
            tx.mkdir(prefix + '/lib/arm')
        for key in libs:
            data = z.read(key)
            require(data[:5] == b'\x7fELF\x01' and data[18:20] == b'(\0', 'not an ARM32 library')
            dest = prefix + '/lib/arm/' + Path(key).name
            tx.write(dest, data)
            if dest == contract.TIDE_ROOT + '/lib/arm/libe900brain.so':
                tx.attrs(dest, 0o100755, 0, 0, tx.new_context(dest))


def system(work, halotv, tide, build, recovery_id):
    with Transaction(work / 'system.raw') as tx:
        for path in REMOVED:
            tx.remove(path)
        install_app(tx, halotv, '/app/HaloTV/HaloTV.apk')
        install_app(tx, tide, contract.TIDE_APK)
        tx.write(contract.TIDE_POLICY, ROOT / 'rootfs/privapp-permissions-tide.xml')
        tx.write(contract.INSTALLER, ROOT / 'rootfs/e900-preinstall.sh')
        tx.edit('/opt/etc/starthome.xml', remote.start_home)
        tx.edit('/opt/etc/fhkeyfunction.xml', remote.key_policy)
        allow = tx.reader.file('/opt/etc/delayWhiteApps.txt').rstrip() + b'\n'
        for name in [remote.SETTINGS, remote.FH_SETTINGS, remote.HALOTV]:
            if (name + ';').encode() not in allow.splitlines():
                allow += (name + ';\n').encode()
        tx.write('/opt/etc/delayWhiteApps.txt', allow)
        tx.write('/etc/init/e900-panel.rc', ROOT / 'rootfs/e900-panel.rc')
        tx.write('/etc/init/e900-access.rc', ROOT / 'rootfs/e900-access.rc')
        tx.write(contract.DEBUG_INIT, ROOT / 'rootfs/e900-adb.rc')
        tx.write(contract.NETWORK_INIT, ROOT / 'rootfs/e900-network.rc')
        tx.write('/etc/security/otacerts.zip', recovery.trust_store())
        tx.write(contract.MARKER, contract.ota_marker(build))
        version, notes = changelog()
        tx.write(contract.CHANGES, json.dumps(dict(build=build, version=version, notes=notes),
                                              ensure_ascii=False).encode('utf8'))
        # The donor patch targets a different boot/recovery pair. Do not allow
        # boot-time writes to recovery. A matching USB image provisions it once.
        tx.remove('/recovery-from-boot.p')
        tx.write('/bin/install-recovery.sh', b'#!/system/bin/sh\n# Recovery is installed by the matching USB image.\nexit 0\n')
        props = tx.reader.file('/build.prop')
        require(('ro.build.fingerprint=' + recovery.FINGERPRINT).encode() in props.splitlines(), 'unexpected base')
        require(tx.reader.find('/bin/uncrypt') is not None and b'service setup-bcb ' in tx.reader.file('/etc/init/uncrypt.rc'),
                'missing RecoverySystem service')
        tx.edit('/build.prop', lambda data: properties(data, {**remote.HOME_PROPS, 'ro.e900v22f.build': str(build),
                'ro.expect.recovery_id': recovery_id, 'ro.e900v22f.recovery': recovery.south_ota_hash(),
                'ro.e900v22f.suite': VERSION, 'ro.e900v22f.desktop': 'halotv',
                'ro.e900v22f.settings': remote.SETTINGS, 'ro.e900v22f.channel': recovery.SOUTH_OTA}))


def vendor(work):
    with Transaction(work / 'vendor.raw') as tx:
        for name in remote.STB_PROPS:
            tx.edit('/' + name, lambda data: properties(data, remote.HOME_PROPS))
        tx.edit('/etc/init/hw/init.amlogic.rc', remote.vendor_init)
        tx.edit('/etc/init/hw/init.amlogic.board.rc', remote.board_init)
        loader = tx.reader.file('/bin/remotecfg.sh')
        for i, code in enumerate(('1104', 'dd22', 'ff00'), start=1):
            require(f'/vendor/etc/remote.tab{i}'.encode() in loader, 'missing IR table')
            table = tx.reader.file(f'/etc/remote.tab{i}').lower()
            require(f'custom_code = 0x{code}'.encode() in table, 'wrong IR protocol')
        for tool in ('log', 'remotecfg'):
            require(tx.reader.find('/bin/'+tool) is not None, 'missing vendor '+tool)
        tx.write('/bin/remotecfg.sh', remote.ir_loader(loader))
        generic = '/usr/keylayout/Generic.kl'
        for pair in remote.REMOTES:
            name = remote.filename(pair)
            require((tx.reader.find(name) is None) == (pair in remote.MISSING), 'unknown layout inventory')
            old = tx.reader.file(generic if pair in remote.MISSING else name)
            tx.write(name, remote.layout(pair, old), template=generic)
        for device in remote.NAMED_REMOTES:
            name = remote.named_layout(device)
            require(tx.reader.find(name) is None, 'unexpected named remote layout: ' + name)
            tx.write(name, remote.layout(device, tx.reader.file(generic)), template=generic)
        template = '/usr/idc/Vendor_1d5a_Product_c082.idc'
        mic = tx.reader.file(template)
        require(b'audio.mic = 1' in mic, 'inconsistent HBG microphone configuration')
        tx.write(template.replace('c082', 'c081'), mic, template=template)
        # Physical mic capability only. Do not remap scan 63 on unrelated keyboards
        # or change the HBG-specific binder service, audio policy or vendor IDs.
        require(tx.reader.find(remote.CMCC_IDC) is None, 'unexpected existing CMCC microphone profile')
        tx.write(remote.CMCC_IDC, remote.CMCC_MIC, template=template)
        hbg = tx.reader.file('/etc/remote.txt')
        require(all(v in hbg for v in (b'VENDOR_ID:0x1d5a', b'PRODUCT_ID:0xc081', b'AUDIOKEY_VALUE:0x0221',
                b'DYNAMIC_BLE:1', b'DEBUG_LOG:1')), 'unexpected HBG remote')
        tx.write('/etc/remote.txt', hbg.replace(b'DEBUG_LOG:1', b'DEBUG_LOG:0'))
        tx.mkdir(contract.PRELOAD)
        tx.write(contract.XIAOBAI_PAYLOAD, contract.XIAOBAI_APK)


def main():
    os.chdir(ROOT)
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--base', type=Path, default=Path('work/base/dangbei-8188-s905l3s-l3sb.img'))
    parser.add_argument('--tide', type=Path, default=Path('work/Tide.apk'))
    parser.add_argument('--halotv', type=Path, default=Path('work/halotv/HaloTV.apk'))
    parser.add_argument('--tools', type=Path, default=Path('work/tools/android/android-14'))
    parser.add_argument('--work', type=Path, default=Path('work/firmware'))
    parser.add_argument('--output', type=Path, default=ROOT / 'dist')
    parser.add_argument('--build', type=int, required=True)
    args = parser.parse_args()
    require(41 <= args.build <= 2100000000, 'bad build number')
    work = args.work
    work.mkdir(exist_ok=True, parents=True)
    output = args.output
    output.mkdir(exist_ok=True)
    check_apks(args.halotv, args.tools)
    check_tide(args.tide, args.tools, args.build)
    assemble(args, work, output)


def assemble(args, work, output):
    header, items, original = media.extract(args.base, work)
    require(items[media.RECOVERY].size == recovery.SIZE, 'bad recovery partition size')
    parts = {media.DT: work / 'dt.img', media.SYSTEM: work / 'system.sparse', media.VENDOR: work / 'vendor.sparse'}
    parts[media.DT].write_bytes(panel.patch(original))
    print('AZ201 2G LED wiring updated, all other boards byte-identical')
    parts[media.RECOVERY] = work / 'recovery.img'
    image = recovery.south_ota_image()
    recovery_id, recovery_sha = '0x' + image[576:608].hex(), recovery.sha(image)
    require(recovery_sha == recovery.south_ota_hash(), 'South OTA digest changed')
    parts[media.RECOVERY].write_bytes(image)
    system(work, args.halotv, args.tide, args.build, recovery_id)
    vendor(work)
    handoff = contract.verify(args.base, items, work, args.build)
    print('Verified Tide settings and HOME routes:', handoff['settings'], handoff['default_home'])
    print('::notice::Verified fh8188-south-v1 Recovery and user preloads:', handoff['user_apps'])
    for i in (media.SYSTEM, media.VENDOR):
        media.encode(work / (items[i].sub + '.raw'), parts[i])
    candidate = work / (USB + '.building')
    media.pack(args.base, candidate, header, items, parts)
    report = media.verify(args.base, candidate, items, parts, work)
    panel.verify(original, parts[media.DT].read_bytes())
    report.update(build=args.build, version=VERSION, channel=recovery.SOUTH_OTA, recovery_sha256=recovery_sha,
                  base_sha256=media.BASE_SHA256, halotv_sha256=media.sha256(args.halotv),
                  halotv_version=os.environ['HALO_VERSION'],
                  tide_sha256=media.sha256(args.tide),
                  xiaobai_sha256=media.sha256(contract.XIAOBAI_APK),
                  panel_board=panel.BOARD[:-1].decode(),
                  partitions={items[i].sub: media.sha256(path) for i, path in parts.items()},
                  remote_layouts=remote.REMOTES, image_checks=handoff, online_ota=False, tide_ota=TIDE_OTA, hardware_tested=False)
    candidate.replace(output / USB)
    for src, dest in [(contract.XIAOBAI_APK, 'Xiaobai.apk'), (args.halotv, 'HaloTV.apk')]:
        if src.resolve() != (output / dest).resolve():
            shutil.copyfile(src, output / dest)
    (output / 'boot-contract.json').write_text(json.dumps(report, indent=2) + '\n', encoding='utf8')
    print(f"USB image verified: {report['verified_partitions']} VERIFY items, CRC {report['crc32']}, SHA-256 {report['sha256']}")


if __name__ == '__main__':
    main()
