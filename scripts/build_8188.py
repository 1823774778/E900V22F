#!/usr/bin/env python3
"""Build and verify the 8188/GXLX3 USB image. All changes are offline."""
import argparse
import json
import os
from pathlib import Path
import re
import shutil
import subprocess
import xml.etree.ElementTree as ET
import zipfile

from fh8188 import contract, media, panel, recovery, remote
from fh8188.filesystem import Transaction
from fh8188.panel import require

ROOT = Path(__file__).resolve().parents[1]
WORK = ROOT / 'work/build14'
USB = 'E900V22F-Suite-USB.img'
GRADLE = (ROOT / 'app/build.gradle').read_text(encoding='utf8')
SUITE_VERSION = re.search(r"versionName '([0-9.]+)'", GRADLE)[1]
DEFAULT_BUILD = int(re.search(r"versionCode\s*=.*\?:\s*'(\d+)'", GRADLE)[1])
SUITE_APK = f'E900V22FSuite-{SUITE_VERSION}-signed.apk'
APK_CERT = '590f48560b220da12bc0ae0be0c4ea029e5fc524375239be329bf41745832153'
XIAOBAI_CERT = '6e4cead8b3b709913b83a18563cfb9437903626a3acae4ffd092005a09610c0d'
REMOVED = ['/app/Launcher', '/preinstall', '/app/FHMediaCenter', '/app/ExtServiced.apk',
           '/app/SystemXiri_release-2.0.4', '/app/SettingBridge',
           '/app/SoftDetector_V6.1.0_20220905_37284_x087_encrypt.apk']


def properties(data, updates):
    keys = {k.encode() for k in updates}
    lines = [line for line in data.splitlines(keepends=True) if line.partition(b'=')[0].strip() not in keys]
    return b''.join(lines).rstrip(b'\r\n') + b'\n# E900V22F Suite\n' + b''.join(
        f'{k}={v}\n'.encode() for k, v in updates.items())


def check_settings(aapt, app):
    """Inspect the merged manifest and all DEX files, including dependencies."""
    with zipfile.ZipFile(app) as apk:
        require(not any(k.startswith('lib/x86') for k in apk.namelist()), 'emulator build cannot ship')
        public = 'assets/ota/release-public.der'
        require([k for k in apk.namelist() if k.startswith('assets/ota/')] == [public]
                and apk.read(public) == (ROOT / 'app/src/main' / public).read_bytes(), 'wrong update public key')
        tree = subprocess.check_output([aapt, 'dump', 'xmltree', app, 'AndroidManifest.xml'])
        for permission in contract.OTA_GRANTS:
            require(permission.encode() in tree, 'missing installer permission: ' + permission)
        for denied in ('UpdateActivity', 'SYSTEM_UPDATE_SETTINGS'):
            require(denied.encode() not in tree, 'retired updater component or permission: ' + denied)
        require(b'android.permission.BLUETOOTH_PRIVILEGED' in tree and b'android.permission.RECORD_AUDIO' in tree
                and b'android.permission.INTERNET' in tree, 'missing voice or update check permission')
        for key in apk.namelist():
            if re.fullmatch(r'classes\d*\.dex', key):
                dex = apk.read(key)
                require(all(ref not in dex for ref in (b'/UpdateActivity;',
                        b'scheduleUpdateOnBoot\x00', b'rebootRecoveryWithCommand\x00',
                        b'setupBcb\x00', b'/dev/block/')), 'unsafe recovery access in settings APK')


def check_apks(suite, halotv, tools, build):
    require(media.sha256(halotv) == remote.HALO_SHA256, 'not the pinned HaloTV Standard release')
    for app, package, version in [(suite, remote.SUITE, SUITE_VERSION), (halotv, remote.HALOTV, '5.4')]:
        result = subprocess.check_output(['java', '-jar', tools / 'lib/apksigner.jar', 'verify', '--min-sdk-version',
                                          '28', '--print-certs', app], stderr=subprocess.STDOUT)
        digest = APK_CERT if app == suite else remote.HALO_CERT
        require(digest.encode() in result and b'Signer #2' not in result, 'unexpected APK certificate')
        aapt = tools / ('aapt.exe' if os.name == 'nt' else 'aapt')
        details = subprocess.check_output([aapt, 'dump', 'badging', app])
        require(f"package: name='{package}'".encode() in details and f"versionName='{version}'".encode() in details,
                'unexpected package identity: ' + str(app))
        require(b'application-debuggable' not in details, 'debug APK cannot ship')
        if app == suite:
            require(f"versionCode='{build}'".encode() in details, 'APK and firmware build numbers differ')
        else:
            tree = subprocess.check_output([aapt, 'dump', 'xmltree', app, 'AndroidManifest.xml'])
            require(b"versionCode='443'" in details and remote.HALO_ACTIVITY.encode() in tree
                    and b'android.intent.category.HOME"' in tree and b'app.orchard.tv.guard.ConfigReceiver' in tree,
                    'HaloTV Standard HOME or configuration receiver is missing')
        with zipfile.ZipFile(app) as apk:
            require(apk.testzip() is None, 'damaged APK')
            if app == suite:
                require(all(name in apk.namelist() for name in ('lib/armeabi-v7a/libvosk.so',
                        'lib/armeabi-v7a/libjnidispatch.so', 'lib/armeabi-v7a/libe900voice.so',
                        'lib/armeabi-v7a/libe900brain.so', 'lib/armeabi-v7a/libe900speech.so', 'assets/speech/suqing.gguf',
                        'assets/licenses/mandarin/suqing-LICENSE', 'assets/licenses/mandarin/zh_frontend-NOTICE',
                        'assets/licenses/remote-voice/codec-g7221/COPYING.LGPLv2.1',
                        'assets/licenses/remote-voice/codec-g7221/src/lib.rs', 'assets/model-cn/am/final.mdl', 'assets/model-spell/am/final.mdl',
                        'assets/model-spell/graph/words.txt', 'assets/licenses/VOICE-NOTICE.txt', 'assets/licenses/Apache-2.0.txt', 'classes.dex')), 'missing voice assets')
                require(recovery.sha(apk.read('assets/speech/suqing.gguf')) ==
                        'c6bb940ca0c409737e5ca47c06d633f72885dd107376e86d76daf6fef5ee25c3', 'wrong Mandarin voice')
                for model in ('model-cn', 'model-spell'):
                    root = ROOT / 'app/src/main/assets' / model
                    for source in root.rglob('*'):
                        if source.is_file():
                            name = 'assets/' + model + '/' + source.relative_to(root).as_posix()
                            require(apk.read(name) == source.read_bytes(), 'missing or changed model file: ' + name)
                check_settings(aapt, app)
        print(f'{package} {version}, APK signature and ABI checked')


def check_tv_apps(tools, htv, *, signed):
    require(media.sha256(contract.XIAOBAI_APK) == contract.XIAOBAI_SHA256, 'unexpected Xiaobai TV input')
    for package, path in contract.preloads(htv).values():
        if signed or path == contract.XIAOBAI_APK:
            cert = subprocess.check_output([tools / 'apksigner', 'verify', '--min-sdk-version', '28', '--print-certs', path])
            signer = APK_CERT if path == htv else XIAOBAI_CERT
            require(signer.encode() in cert and b'Signer #2' not in cert, 'signature mismatch: ' + package)
        details = subprocess.check_output([tools / 'aapt', 'dump', 'badging', path])
        sdk = re.search(rb"sdkVersion:'(\d+)'", details)
        require(f"package: name='{package}'".encode() in details and sdk and int(sdk[1]) <= 28
                and b'application-debuggable' not in details and b'launchable-activity:' in details,
                'expected Android 9 launcher app: ' + package)
        if path == contract.XIAOBAI_APK:
            with zipfile.ZipFile(path) as apk:
                libs = [name for name in apk.namelist() if name.startswith('lib/') and name.endswith('.so')]
                require(not libs or any(name.startswith(('lib/armeabi-v7a/', 'lib/armeabi/')) for name in libs),
                        'Xiaobai requires a 32-bit ARM build')
        print(f'{package} {path.stat().st_size} bytes')

    # PackageManager extracts the compressed libraries under /data/app.
    subprocess.run([tools / 'zipalign', '-c', '4', htv], check=True)
    manifest = subprocess.check_output([tools / 'aapt', 'dump', 'xmltree', htv, 'AndroidManifest.xml'])
    require(not re.search(rb'android:extractNativeLibs\([^)]*\)=\(type 0x12\)0x0\s', manifest),
            'HTV must allow native library extraction')
    with zipfile.ZipFile(htv) as apk:
        require(apk.testzip() is None and 'assets/flutter_assets/assets/licenses/HTV.txt' in apk.namelist(),
                'damaged HTV APK or missing license')
        libs = [entry for entry in apk.infolist() if entry.filename.startswith('lib/') and entry.filename.endswith('.so')]
        required = {'libflutter.so', 'libapp.so', 'libijkffmpeg.so', 'libijkplayer.so', 'libijksdl.so', 'libc++_shared.so'}
        require(required <= {Path(entry.filename).name for entry in libs}, 'missing Flutter or player libraries')
        for entry in libs:
            with apk.open(entry) as stream:
                header = stream.read(20)
            require(entry.filename.startswith('lib/armeabi-v7a/') and entry.compress_type == zipfile.ZIP_DEFLATED
                    and header[:5] == b'\x7fELF\x01' and header[18:20] == b'(\0', 'invalid HTV library: ' + entry.filename)


def install(tx, apk, name, package):
    privileged = package == remote.SUITE
    prefix = ('/priv-app/' if privileged else '/app/') + name
    tx.mkdir(prefix)
    tx.write(prefix + '/' + name + '.apk', apk)
    with zipfile.ZipFile(apk) as z:
        libs = [key for key in z.namelist() if re.fullmatch(r'lib/armeabi-v7a/lib[\w.-]+\.so', key)]
        if privileged or any(k.startswith('lib/') and k.endswith('.so') for k in z.namelist()):
            require(libs, 'missing ARM libraries')
            tx.mkdir(prefix + '/lib')
            tx.mkdir(prefix + '/lib/arm')
        for key in libs:
            data = z.read(key)
            require(data[:5] == b'\x7fELF\x01' and data[18:20] == b'(\0', 'not an ARM32 library')
            dest = prefix + '/lib/arm/' + Path(key).name
            tx.write(dest, data)
            if privileged and Path(key).name == 'libe900brain.so':
                tx.attrs(dest, 0o100755, *tx.metadata[dest][1:])
    if not privileged:
        return
    permissions = 'privapp-permissions-e900-suite.xml'
    xml = ROOT / 'rootfs' / permissions
    grant = ET.parse(xml).getroot().find('privapp-permissions')
    require(grant.get('package') == package, 'permission label mismatch')
    expected = {'WRITE_SECURE_SETTINGS', 'PACKAGE_USAGE_STATS', 'BLUETOOTH_PRIVILEGED', 'CHANGE_COMPONENT_ENABLED_STATE'}
    require({p.get('name') for p in grant.findall('permission')} == {'android.permission.'+p for p in expected} | contract.OTA_GRANTS,
            'unexpected privileged permissions')
    tx.write('/etc/permissions/' + permissions, xml)


def system(work, suite, halotv, build, recovery_id):
    with Transaction(work / 'system.raw') as tx:
        for path in REMOVED:
            tx.remove(path)
        install(tx, suite, 'E900V22FSuite', remote.SUITE)
        install(tx, halotv, 'HaloTV', remote.HALOTV)
        tx.write(contract.INSTALLER, ROOT / 'rootfs/e900-preinstall.sh')
        tx.edit('/opt/etc/starthome.xml', remote.start_home)
        tx.edit('/opt/etc/fhkeyfunction.xml', remote.key_policy)
        allow = tx.reader.file('/opt/etc/delayWhiteApps.txt').rstrip() + b'\n'
        for name in [remote.SUITE, remote.HALOTV]:
            if (name + ';').encode() not in allow.splitlines():
                allow += (name + ';\n').encode()
        tx.write('/opt/etc/delayWhiteApps.txt', allow)
        tx.write('/etc/init/e900-panel.rc', ROOT / 'rootfs/e900-panel.rc')
        tx.write('/etc/security/otacerts.zip', recovery.trust_store())
        tx.write(contract.MARKER, contract.ota_marker(build))
        # The donor patch targets a different boot/recovery pair. Do not allow
        # boot-time writes to recovery. A matching USB image provisions it once.
        tx.remove('/recovery-from-boot.p')
        tx.write('/bin/install-recovery.sh', b'#!/system/bin/sh\n# Recovery is installed by the matching USB image.\nexit 0\n')
        props = tx.reader.file('/build.prop')
        require(('ro.build.fingerprint=' + recovery.FINGERPRINT).encode() in props.splitlines(), 'unexpected base')
        require(tx.reader.find('/bin/uncrypt') is not None and b'service setup-bcb ' in tx.reader.file('/etc/init/uncrypt.rc'),
                'missing RecoverySystem service')
        tx.edit('/build.prop', lambda data: properties(data, {**remote.HOME_PROPS, 'ro.e900v22f.build': str(build),
                'ro.expect.recovery_id': recovery_id, 'ro.e900v22f.recovery': recovery.RELEASE_SHA256,
                'ro.e900v22f.suite': SUITE_VERSION, 'ro.e900v22f.desktop': 'halotv',
                'ro.e900v22f.settings': remote.SUITE, 'ro.e900v22f.channel': recovery.CHANNEL}))


def vendor(work, htv):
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
        for pair in remote.VOICE_SCANS:
            name = remote.filename(pair)
            require((tx.reader.find(name) is None) == (pair in remote.MISSING), 'unknown layout inventory')
            old = tx.reader.file(generic if pair in remote.MISSING else name)
            tx.write(name, remote.layout(pair, old), template=generic)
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
        for name, (_, apk) in contract.preloads(htv).items():
            tx.write(f'{contract.PRELOAD}/{name}.apk', apk)


def main():
    os.chdir(ROOT)
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--base', type=Path, default=Path('work/base/dangbei-8188-s905l3s-l3sb.img'))
    parser.add_argument('--suite', type=Path, default=WORK / SUITE_APK)
    parser.add_argument('--halotv', type=Path, default=Path('work/downloads/HaloTV.apk'))
    parser.add_argument('--htv', type=Path, default=Path('work/HTV.apk'))
    parser.add_argument('--tools', type=Path, default=Path('work/tools/android/android-14'))
    parser.add_argument('--work', type=Path, default=WORK / 'firmware')
    parser.add_argument('--output', type=Path, default=ROOT / 'dist')
    parser.add_argument('--build', type=int, default=DEFAULT_BUILD)
    args = parser.parse_args()
    require(14 <= args.build <= 2100000000, 'bad build number')
    work = args.work
    work.mkdir(exist_ok=True, parents=True)
    output = args.output
    output.mkdir(exist_ok=True)
    check_tv_apps(args.tools, args.htv, signed=True)
    check_apks(args.suite, args.halotv, args.tools, args.build)
    assemble(args, work, output)


def assemble(args, work, output):
    require(args.build >= 30, 'expected a new fh8188-v1 build number')
    header, items, original = media.extract(args.base, work)
    require(items[media.RECOVERY].size == recovery.SIZE, 'bad recovery partition size')
    parts = {media.DT: work / 'dt.img', media.SYSTEM: work / 'system.sparse', media.VENDOR: work / 'vendor.sparse'}
    parts[media.DT].write_bytes(panel.patch(original))
    print('AZ201 2G LED wiring updated, all other boards byte-identical')
    parts[media.RECOVERY] = work / 'recovery.img'
    recovery_id, recovery_sha = recovery.build(args.base, items, parts[media.RECOVERY])
    system(work, args.suite, args.halotv, args.build, recovery_id)
    vendor(work, args.htv)
    handoff = contract.verify(args.base, items, work, args.build, args.htv)
    print('Verified remote mic profile, Suite Bluetooth grant, ARM decoder and platform image checks')
    print('::notice::Verified fh8188-v1 Recovery and user preloads:', handoff['user_apps'])
    for i in (media.SYSTEM, media.VENDOR):
        media.encode(work / (items[i].sub + '.raw'), parts[i])
    candidate = work / (USB + '.building')
    media.pack(args.base, candidate, header, items, parts)
    report = media.verify(args.base, candidate, items, parts, work)
    panel.verify(original, parts[media.DT].read_bytes())
    report.update(build=args.build, channel=recovery.CHANNEL, recovery_sha256=recovery_sha,
                  base_sha256=media.BASE_SHA256, halotv_sha256=media.sha256(args.halotv), suite_sha256=media.sha256(args.suite),
                  htv_sha256=media.sha256(args.htv), xiaobai_sha256=media.sha256(contract.XIAOBAI_APK),
                  panel_board=panel.BOARD[:-1].decode(),
                  partitions={items[i].sub: media.sha256(path) for i, path in parts.items()},
                  remote_layouts=remote.VOICE_SCANS, image_checks=handoff, online_ota=args.build in recovery.OTA_BUILDS, hardware_tested=False)
    candidate.replace(output / USB)
    for src, dest in [(args.suite, 'E900V22FSuite.apk'), (args.halotv, 'HaloTV.apk')]:
        if src.resolve() != (output / dest).resolve():
            shutil.copyfile(src, output / dest)
    (output / 'boot-contract.json').write_text(json.dumps(report, indent=2) + '\n', encoding='utf8')
    print(f"USB image verified: {report['verified_partitions']} VERIFY items, CRC {report['crc32']}, SHA-256 {report['sha256']}")


if __name__ == '__main__':
    main()
