"""Offline checks for the exact 8188 board, stock Recovery environment and OTA handoff."""
import gzip
import re
from pathlib import Path
import xml.etree.ElementTree as ET
import zlib

from . import panel, recovery, remote
from .filesystem import Reader
from .panel import require

SIZES = {'system': 768 << 20, 'vendor': 256 << 20, 'boot': 16 << 20, 'recovery': 24 << 20}
HTV = 'com.htwmedia.htv'
XIAOBAI = 'com.xiaobaifile.tv'
XIAOBAI_APK = Path(__file__).resolve().parents[2] / 'prebuilt/Xiaobai.apk'
XIAOBAI_SHA256 = '443e088719041cc8938d05338f9f96fc06740444499e3c5abe449981022edf37'
INSTALLER = '/bin/opt/etc/preinstall.sh'
PRELOAD = '/etc/e900-preload'
OTA_GRANTS = {'android.permission.RECOVERY', 'android.permission.REBOOT', 'android.permission.ACCESS_CACHE_FILESYSTEM'}
MARKER = '/etc/e900v22f-ota.prop'


def ota_marker(build):
    require(type(build) is int and 14 <= build <= 2100000000, 'invalid firmware build')
    channel, digest = (recovery.SOUTH_CHANNEL, recovery.SOUTH_PARTITION) if build in recovery.SOUTH_BUILDS else (recovery.CHANNEL, recovery.RELEASE_SHA256)
    return (f'ro.e900v22f.build={build}\nro.e900v22f.channel={channel}\n'
            f'ro.e900v22f.recovery={digest}\n').encode('ascii')


def verify_identity(system, build):
    # The 8188 build.prop is 0600. Verify the same public, minimal file the UI reads.
    paths = {MARKER: ota_marker(build), '/etc/security/otacerts.zip': recovery.trust_store()}
    for path, expected in paths.items():
        node = system.find(path)
        require(node is not None and system.metadata(node) == (0o100644, 0, 0, b'u:object_r:system_file:s0\0'),
                'OTA file is not readable by Suite: ' + path)
        require(system.file(path) == expected, 'OTA file mismatch: ' + path)
    props = system.file('/build.prop').splitlines()
    for expected in paths[MARKER].splitlines():
        name = expected.split(b'=', 1)[0]
        require([line for line in props if line.partition(b'=')[0].strip() == name] == [expected],
                'OTA marker and Recovery source identity differ: ' + name.decode())


def verify_voice(system, vendor):
    require(vendor.file(remote.CMCC_IDC) == remote.CMCC_MIC, 'missing CMCC microphone capability')
    root = ET.fromstring(system.file('/etc/permissions/privapp-permissions-e900-suite.xml'))
    grant = root.find('privapp-permissions')
    require(grant is not None and grant.get('package') == remote.SUITE, 'invalid microphone grant owner')
    require(grant.find("permission[@name='android.permission.BLUETOOTH_PRIVILEGED']") is not None,
            'missing Bluetooth HID grant')
    decoder = system.file('/priv-app/E900V22FSuite/lib/arm/libe900voice.so')
    require(decoder[:5] == b'\x7fELF\x01' and decoder[18:20] == b'(\0' and
            b'Java_com_e900v22f_suite_RemoteDecoder_decode' in decoder, 'missing ARM remote receiver')
    return {'mic_idc': remote.CMCC_IDC, 'bluetooth_privileged': remote.SUITE, 'arm_receiver': True}


def verify_home(system, vendor):
    require(recovery.sha(system.file('/app/HaloTV/HaloTV.apk')) == remote.HALO_SHA256,
            'unexpected HaloTV image content')
    require(all(system.find(path) is None for path in ('/priv-app/HaloTV', '/priv-app/GenTV', '/app/GenTV',
            '/app/GenTV.apk', '/priv-app/GenTV.apk', '/preinstall',
            '/etc/permissions/privapp-permissions-gentv.xml')), 'unexpected privileged launcher')
    for path, image in [('/build.prop', system)] + [('/' + name, vendor) for name in remote.STB_PROPS]:
        rows = image.file(path).splitlines()
        for key, value in remote.HOME_PROPS.items():
            require([row for row in rows if row.partition(b'=')[0].strip() == key.encode()] ==
                    [f'{key}={value}'.encode()], 'wrong launcher property: ' + path + ' ' + key)
    require((remote.HALOTV + ';').encode() in system.file('/opt/etc/delayWhiteApps.txt').splitlines(),
            'missing startup allowlist entry')
    return remote.HALOTV + '/' + remote.HALO_ACTIVITY


def kernel_requirements(config, matrix):
    values = {line.split('=', 1)[0]: line.split('=', 1)[1].strip('"')
              for line in config.decode().splitlines() if line.startswith('CONFIG_') and '=' in line}

    def matches(spec):
        return values.get(spec.findtext('key'), 'n') == spec.findtext('value')

    checks = [item for kernel in ET.fromstring(matrix).findall('kernel')
              if kernel.get('version') == '4.9.84' and all(matches(c) for c in kernel.findall('conditions/config'))
              for item in kernel.findall('config')]
    failed = [item.findtext('key') for item in checks if not matches(item)]
    require(not failed, 'kernel does not match the 8188 framework matrix: ' + ', '.join(failed))
    return len(checks)


def mount_table(raw):
    rows = [line.partition('#')[0].split() for line in raw.decode().splitlines()]
    return {(fields[0], fields[1], fields[2]) for fields in rows if len(fields) >= 3}


def preloads(htv):
    return {'HTV': (HTV, htv), 'Xiaobai': (XIAOBAI, XIAOBAI_APK)}


def verify_preloads(system, vendor, htv, boot_files):
    rules = b'\n'.join(data for name, (_, data) in boot_files.items() if name.endswith('.rc'))
    require(b'service preinstall /system' + INSTALLER.encode() in rules and
            re.search(rb'on property:init\.svc\.bootanim=stopped\s+(?:[ \t]*[^\n]+\n[ \t]+)*?start preinstall\b', rules),
            'missing stock preinstall trigger')
    mode, uid, _, label = system.metadata(system.find(INSTALLER))
    require(uid == 0 and mode & 0o100 and not mode & 0o022 and label.rstrip(b'\0') == b'u:object_r:fh_preinstall_exec:s0',
            'unexpected preinstall executable metadata')
    script = system.file(INSTALLER)
    require(script == (Path(__file__).resolve().parents[2] / 'rootfs/e900-preinstall.sh').read_bytes(),
            'wrong preinstall script')
    for image in (system, vendor):
        for prefix in ('/app/', '/priv-app/'):
            for name in ('SkyLive', 'WhiteFiles', 'HTV', 'Xiaobai'):
                require(image.find(prefix + name) is None and image.find(prefix + name + '.apk') is None,
                        'unexpected system app: ' + name)
    apps = preloads(htv)
    for name, (package, apk) in apps.items():
        path = f'{PRELOAD}/{name}.apk'
        require(vendor.metadata(vendor.find(path)) == (0o100644, 0, 0, b'u:object_r:vendor_configs_file:s0\0')
                and vendor.file(path) == apk.read_bytes(), 'invalid preloaded APK: ' + name)
        require(f'preload {name} {package}'.encode() in script.splitlines(), 'missing installer entry: ' + name)
    return [package for package, _ in apps.values()]


def verify(base, items, work, build, htv):
    tree = panel.target(gzip.decompress((work / 'dt.img').read_bytes()))[2]
    for name, size in SIZES.items():
        actual = int.from_bytes(tree.props['/partitions/' + name]['size'], 'big')
        require(actual == size, 'unexpected partition capacity: ' + name)
    with base.open('rb') as src:
        boot = items[8].bytes(src)
    require(recovery.sha(boot) == recovery.BOOT_SHA256, 'unexpected boot image')
    kernel, initramfs, _ = recovery.parts(boot)
    unpacked = zlib.decompress(kernel[kernel.index(b'\x1f\x8b\x08'):], 31)
    config = zlib.decompress(unpacked[unpacked.index(b'IKCFG_ST')+8:], 31)
    require(b'Linux version 4.9.113-' in unpacked and recovery.sha(config) ==
            '50c83b3fa2b22952939a266e5ae826ae560e52653761e168deeea6df64c7357c', 'unexpected kernel config')
    boot_files = recovery.cpio(gzip.decompress(initramfs))
    init = boot_files['init.rc'][1]
    require(b'mkdir /cache/recovery 0770 system cache' in init, 'missing Recovery staging directory')
    image = (work / 'recovery.img').read_bytes()
    require(recovery.sha(image) == recovery.RELEASE_SHA256, 'unexpected OTA Recovery')
    ramdisk = recovery.cpio(gzip.decompress(recovery.parts(image)[1]))
    require(recovery.sha(ramdisk['res/keys'][1]) == recovery.KEY_SHA256 and
            b'ro.e900v22f.recovery=' + recovery.CHANNEL.encode() in ramdisk['prop.default'][1].splitlines(),
            'wrong OTA verification key or Recovery channel')
    table = mount_table(ramdisk['etc/recovery.fstab'][1])
    for name in ('system', 'vendor', 'data', 'cache'):
        require(name in ramdisk and ('/dev/block/' + name, '/' + name, 'ext4') in table,
                'Recovery mount mismatch: ' + name)
    require(('/dev/block/misc', '/misc', 'emmc') in table, 'missing Recovery BCB mapping')
    for name, size in [('misc', 8 << 20), ('cache', 64 << 20)]:
        require(int.from_bytes(tree.props['/partitions/' + name]['size'], 'big') == size,
                'unexpected partition capacity: ' + name)
    with Reader(work / 'system.raw') as system, Reader(work / 'vendor.raw') as vendor:
        table = mount_table(vendor.file('/etc/fstab.amlogic'))
        require(('/dev/block/misc', '/misc', 'emmc') in table and
                ('/dev/block/cache', '/cache', 'ext4') in table, 'wrong Android misc/cache mapping')
        require(('/dev/block/data', '/data', 'ext4') in table, 'unexpected uncrypt data mapping')
        policy = ET.fromstring(system.file('/etc/permissions/privapp-permissions-e900-suite.xml'))
        require(OTA_GRANTS <= {p.get('name') for p in policy.findall('privapp-permissions/permission')},
                'missing OTA grant in finished image')
        engine = '/priv-app/E900V22FSuite/lib/arm/libe900brain.so'
        require(system.metadata(system.find(engine))[0] == 0o100755, 'question engine cannot execute')
        speaker = system.file('/priv-app/E900V22FSuite/lib/arm/libe900speech.so')
        require(b'Java_com_e900v22f_suite_Mandarin_render' in speaker, 'missing ARM speech renderer')
        apps = verify_preloads(system, vendor, htv, boot_files)
        voice = verify_voice(system, vendor)
        home = verify_home(system, vendor)
        verify_identity(system, build)
        checks = kernel_requirements(config, system.file('/compatibility_matrix.xml'))
        require(checks == 188, 'unexpected ARM kernel requirement count')
        platform = ET.fromstring(system.file('/etc/permissions/platform.xml'))
        require(platform.find("permission[@name='android.permission.ACCESS_CACHE_FILESYSTEM']/group[@gid='cache']")
                is not None, 'missing cache group')
        policy = system.file('/etc/selinux/plat_sepolicy.cil')
        for rule in (b'(allow priv_app config_gz (file (read getattr open)))',
                     b'(allow priv_app selinuxfs (file (ioctl read getattr lock map open)))',
                     b'(allow priv_app recovery_service (service_manager (find)))',
                     b'(allow priv_app cache_recovery_file (dir (ioctl read write create',
                     b'(allow priv_app cache_recovery_file (file (ioctl read write create',
                     b'(allow uncrypt app_data_file (file (ioctl read getattr lock map open)))'):
            require(rule in policy, 'missing OTA policy rule: ' + rule.decode())
    return {'default_home': home, 'remote_voice': voice, 'partition_bytes': SIZES, 'kernel': '4.9.113', 'kernel_matrix_checks': checks,
            'user_apps': apps, 'recovery_paths_checked': True, 'cache_and_uncrypt_rules_checked': True,
            'misc_mapping_checked': True, 'cache_bytes': 64 << 20, 'recovery_boot_tested': False,
            'readable_ota_identity': MARKER, 'identity_matches_build_prop': True}
