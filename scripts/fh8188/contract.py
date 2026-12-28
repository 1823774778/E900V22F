"""Offline checks for the exact 8188 board, stock Recovery environment and OTA handoff."""
import gzip
import xml.etree.ElementTree as ET
import zlib

from . import panel, recovery
from .filesystem import Reader
from .panel import require

SIZES = {'system': 768 << 20, 'vendor': 256 << 20, 'boot': 16 << 20, 'recovery': 24 << 20}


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


def verify(base, items, work):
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
    init = recovery.cpio(gzip.decompress(initramfs))['init.rc'][1]
    require(b'mkdir /cache/recovery 0770 system cache' in init, 'missing Recovery staging directory')
    ramdisk = recovery.cpio(gzip.decompress(recovery.parts((work / 'recovery.img').read_bytes())[1]))
    table = mount_table(ramdisk['etc/recovery.fstab'][1])
    for name in ('system', 'vendor', 'data', 'cache'):
        require(name in ramdisk and ('/dev/block/' + name, '/' + name, 'ext4') in table,
                'Recovery mount mismatch: ' + name)
    with Reader(work / 'vendor.raw') as vendor:
        table = mount_table(vendor.file('/etc/fstab.amlogic'))
        require(('/dev/block/data', '/data', 'ext4') in table, 'unexpected uncrypt data mapping')
    with Reader(work / 'system.raw') as system:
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
    return {'partition_bytes': SIZES, 'kernel': '4.9.113', 'kernel_matrix_checks': checks,
            'recovery_paths_checked': True, 'cache_and_uncrypt_rules_checked': True}
