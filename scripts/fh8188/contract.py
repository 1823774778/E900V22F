"""Offline checks for the exact 8188 board, stock settings, HOME routes and Recovery environment."""
import gzip
import re
from pathlib import Path
import xml.etree.ElementTree as ET
import zlib

from . import panel, recovery, remote
from .filesystem import Reader
from .panel import require

SIZES = {'system': 768 << 20, 'vendor': 256 << 20, 'boot': 16 << 20, 'recovery': 24 << 20}
XIAOBAI = 'com.xiaobaifile.tv'
XIAOBAI_APK = Path(__file__).resolve().parents[2] / 'prebuilt/Xiaobai.apk'
XIAOBAI_SHA256 = '443e088719041cc8938d05338f9f96fc06740444499e3c5abe449981022edf37'
INSTALLER = '/bin/opt/etc/preinstall.sh'
PRELOAD = '/etc/e900-preload'
XIAOBAI_PAYLOAD = PRELOAD + '/Xiaobai.apk'
# Stock bridge exports .fh.MainActivity. FHSettings implements android.settings.SETTINGS.
STOCK_SETTINGS = {
    '/app/SettingBridge/SettingBridge.apk': '00e3e9084513b33e28d1f7317e4d706a342769bf388336ac630092897a067bf9',
    '/app/FHSettings/FHSettings.apk': '6e5990de34da384c68e657b5608c7e1e3b8b72d50e7905bb5b779ab1b814ca88',
}
MARKER = '/etc/e900v22f-ota.prop'
CHANGES = '/etc/tide-changes.json'
DEBUG_INIT = '/etc/init/e900-adb.rc'
NETWORK_INIT = '/etc/init/e900-network.rc'


def ota_marker(build):
    require(type(build) is int and 14 <= build <= 2100000000, 'invalid firmware build')
    channel, digest = (recovery.SOUTH_CHANNEL, recovery.SOUTH_PARTITION) if recovery.uses_south(build) else (recovery.CHANNEL, recovery.RELEASE_SHA256)
    if build >= 41:
        channel, digest = recovery.SOUTH_OTA, recovery.south_ota_hash()
    return (f'ro.e900v22f.build={build}\nro.e900v22f.channel={channel}\n'
            f'ro.e900v22f.recovery={digest}\n').encode('ascii')


def verify_identity(system, build):
    # The 8188 build.prop is 0600. Check the readable build identity independently.
    paths = {MARKER: ota_marker(build), '/etc/security/otacerts.zip': recovery.trust_store()}
    for path, expected in paths.items():
        node = system.find(path)
        require(node is not None and system.metadata(node) == (0o100644, 0, 0, b'u:object_r:system_file:s0\0'),
                'OTA file is not readable: ' + path)
        require(system.file(path) == expected, 'OTA file mismatch: ' + path)
    props = system.file('/build.prop').splitlines()
    for expected in paths[MARKER].splitlines():
        name = expected.split(b'=', 1)[0]
        require([line for line in props if line.partition(b'=')[0].strip() == name] == [expected],
                'OTA marker and Recovery source identity differ: ' + name.decode())


TIDE_ROOT = '/priv-app/Tide'
TIDE_APK = TIDE_ROOT + '/Tide.apk'
TIDE_POLICY = '/etc/permissions/privapp-permissions-tide.xml'


def verify_settings(system, vendor):
    require(system.find(TIDE_APK) is not None, 'Tide settings missing')
    policy = ET.fromstring(system.file(TIDE_POLICY))
    grants = policy.findall('privapp-permissions')
    require(len(grants) == 1 and grants[0].get('package') == remote.SETTINGS
            and {p.get('name') for p in grants[0]} == {
                'android.permission.WRITE_SECURE_SETTINGS',
                'android.permission.CHANGE_COMPONENT_ENABLED_STATE',
                'android.permission.SET_TIME',
                'android.permission.SET_TIME_ZONE',
                'android.permission.CHANGE_CONFIGURATION',
                'android.permission.GET_APP_OPS_STATS',
                'android.permission.PACKAGE_USAGE_STATS',
                'android.permission.BLUETOOTH_PRIVILEGED',
                'android.permission.REBOOT', 'android.permission.RECOVERY', 'android.permission.ACCESS_CACHE_FILESYSTEM'},
            'unexpected Tide permissions')
    for name in ('libvosk.so', 'libjnidispatch.so', 'libe900voice.so', 'libe900brain.so'):
        require(system.find(TIDE_ROOT + '/lib/arm/' + name) is not None, 'missing recognition library ' + name)

    require(system.metadata(system.find(TIDE_ROOT + '/lib/arm/libe900brain.so'))[0] == 0o100755,
            'Qwen engine mode')
    for path, digest in STOCK_SETTINGS.items():
        require(recovery.sha(system.file(path)) == digest, 'wrong stock settings APK: ' + path)
    require(system.find('/etc/permissions/privapp-permissions-e900-suite.xml') is None,
            'retired settings grants found')
    start = system.file('/opt/etc/starthome.xml')
    keys = system.file('/opt/etc/fhkeyfunction.xml')
    remote.verify_routes(start, keys)
    configs = [start, keys, system.file('/opt/etc/delayWhiteApps.txt'), system.file('/build.prop')]
    configs.extend(vendor.file('/' + name) for name in remote.STB_PROPS)
    for config in configs:
        require(b'com.e900v22f.suite' not in config and b'com.htwmedia.htv' not in config,
                'retired package referenced in boot or key configuration')
    require(b'ro.e900v22f.settings=' + remote.SETTINGS.encode() in system.file('/build.prop').splitlines(),
            'incorrect Tide settings property')
    return remote.SETTINGS + '/' + remote.SETTINGS_ACTIVITY


def verify_home(system, vendor):
    require(recovery.sha(system.file('/app/HaloTV/HaloTV.apk')) == remote.HALO_SHA256,
            'unexpected HaloTV image content')
    require(all(system.find(path) is None for path in ('/priv-app/FHStartHome', '/priv-app/HaloTV', '/priv-app/GenTV', '/app/GenTV',
            '/app/GenTV.apk', '/priv-app/GenTV.apk', '/preinstall',
            '/etc/permissions/privapp-permissions-gentv.xml')), 'unexpected privileged launcher')
    for path, image in [('/build.prop', system)] + [('/' + name, vendor) for name in remote.STB_PROPS]:
        rows = image.file(path).splitlines()
        for key, value in remote.HOME_PROPS.items():
            require([row for row in rows if row.partition(b'=')[0].strip() == key.encode()] ==
                    [f'{key}={value}'.encode()], 'wrong launcher property: ' + path + ' ' + key)
    allow = system.file('/opt/etc/delayWhiteApps.txt').splitlines()
    for name in (remote.HALOTV, remote.SETTINGS, remote.FH_SETTINGS):
        require((name + ';').encode() in allow, 'missing startup allowlist entry: ' + name)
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


def verify_preloads(system, vendor, boot_files):
    rules = b'\n'.join(data for name, (_, data) in boot_files.items() if name.endswith('.rc'))
    require(b'service preinstall /system' + INSTALLER.encode() in rules and
            re.search(rb'on property:init\.svc\.bootanim=stopped\s+(?:[ \t]*[^\n]+\n[ \t]+)*?start preinstall\b', rules),
            'missing stock preinstall trigger')
    mode, uid, _, label = system.metadata(system.find(INSTALLER))
    require(uid == 0 and mode & 0o100 and not mode & 0o022 and label.rstrip(b'\0') == b'u:object_r:fh_preinstall_exec:s0',
            'unexpected preinstall executable metadata')
    require(system.file('/etc/init/e900-access.rc') ==
            (Path(__file__).resolve().parents[2] / 'rootfs/e900-access.rc').read_bytes(),
            'wrong permission worker')
    script = system.file(INSTALLER)
    require(script == (Path(__file__).resolve().parents[2] / 'rootfs/e900-preinstall.sh').read_bytes(),
            'wrong preinstall script')
    for image in (system, vendor):
        for prefix in ('/app/', '/priv-app/'):
            for name in ('E900V22FSuite', 'HTV', 'Xiaobai', 'SkyLive', 'WhiteFiles'):
                require(image.find(prefix + name) is None and image.find(prefix + name + '.apk') is None,
                        'unexpected system app: ' + name)
    require([name for name, _ in vendor.entries(vendor.find(PRELOAD))] == ['Xiaobai.apk'],
            'unexpected preloaded app inventory')
    require(vendor.metadata(vendor.find(XIAOBAI_PAYLOAD)) == (0o100644, 0, 0, b'u:object_r:vendor_configs_file:s0\0')
            and recovery.sha(vendor.file(XIAOBAI_PAYLOAD)) == XIAOBAI_SHA256, 'invalid Xiaobai installer')
    commands = [line.strip() for line in script.splitlines() if line.strip().startswith(b'preload ')]
    require(commands == [f'preload Xiaobai {XIAOBAI}'.encode()], 'unexpected first-boot installer entry')
    return [XIAOBAI]


def verify(base, items, work, build):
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
    require(build >= 41 and len(image) == recovery.SIZE
            and recovery.sha(image) == recovery.south_ota_hash(), 'unexpected South Recovery')
    ramdisk = recovery.cpio(gzip.decompress(recovery.parts(image)[1]))
    require(recovery.sha(ramdisk['res/keys'][1]) == recovery.KEY_SHA256 and
            b'ro.e900v22f.recovery=' + recovery.SOUTH_OTA.encode() in ramdisk['prop.default'][1].splitlines(),
            'wrong South OTA channel or key')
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
        apps = verify_preloads(system, vendor, boot_files)
        settings = verify_settings(system, vendor)
        require(vendor.file(remote.CMCC_IDC) == remote.CMCC_MIC, 'missing CMCC microphone capability')
        generic = vendor.file('/usr/keylayout/Generic.kl')
        for name in remote.NAMED_REMOTES:
            require(vendor.file(remote.named_layout(name)) == remote.layout(name, generic),
                    'incorrect fallback key layout for ' + name)
        home = verify_home(system, vendor)
        verify_identity(system, build)
        expected_id = b'ro.expect.recovery_id=0x' + image[576:608].hex().encode()
        require(expected_id in system.file('/build.prop').splitlines(), 'wrong South recovery ID')
        require(system.find('/recovery-from-boot.p') is None, 'unexpected Recovery overwrite patch')
        debug = [line.strip() for line in system.file(DEBUG_INIT).splitlines()
                 if line.strip() and not line.lstrip().startswith(b'#')]
        require(debug == [b'on property:service.adb.tcp.port=5555 && property:ro.adb.secure=1',
                          b'restart adbd'], 'unexpected network debugging trigger')
        commands = [line.strip() for line in system.file(NETWORK_INIT).splitlines()
                    if line.strip() and not line.lstrip().startswith(b'#')]
        require(commands == [b'on post-fs-data', b'setprop net.hostname E900V22F'],
                'expected DHCP hostname before Android network services')
        require(system.metadata(system.find(CHANGES)) == (0o100644, 0, 0, b'u:object_r:system_file:s0\0'),
                'firmware release notes must be readable by Tide')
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
    return {'default_home': home, 'settings': settings, 'dhcp_hostname': 'E900V22F', 'partition_bytes': SIZES, 'kernel': '4.9.113', 'kernel_matrix_checks': checks,
            'user_apps': apps, 'recovery_paths_checked': True, 'cache_and_uncrypt_rules_checked': True,
            'misc_mapping_checked': True, 'cache_bytes': 64 << 20, 'recovery_boot_tested': False,
            'readable_ota_identity': MARKER, 'identity_matches_build_prop': True}
