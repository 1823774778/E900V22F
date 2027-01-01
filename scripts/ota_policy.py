"""Full, non-A/B South OTA contract. No donor updater or transfer lists."""
import hashlib
import io
from pathlib import Path
import struct
import zipfile

from fh8188 import contract, media, recovery
from fh8188.filesystem import Reader
from fh8188.panel import require

BINARY = 'META-INF/com/google/android/update-binary'
METADATA = 'META-INF/com/android/metadata'
CERT = 'META-INF/com/android/otacert'
VINTF = 'compatibility.zip'
SIZES = {'system': 805306368, 'vendor': 239673344}
LIMIT = 1024 << 20
CONTROL = {BINARY: 8 << 20, METADATA: 4096, METADATA+'.sig': 256, CERT: 4096, VINTF: 256 << 10}
VINTF_INPUTS = [
    ('system', '/etc/vintf/manifest.xml', 'system_manifest.xml',
     'e878e8b5857964b8ebb229389d8cfdb85b5c1a7b5ec0dfa066bb61e40f7fd95f'),
    ('system', '/compatibility_matrix.xml', 'system_matrix.xml',
     'fbac339d71453601e0c7dc907387605ad89beeefb492c2c7e7def60ba87eabb9'),
    ('vendor', '/etc/vintf/manifest.xml', 'vendor_manifest.xml',
     'e7e0428919d7d11b6b05551cca0fda6d17f724456fc119eeb25e1bc97c2e3d25'),
    ('vendor', '/etc/vintf/compatibility_matrix.xml', 'vendor_matrix.xml',
     '1b54446961a14dc02f1346e8834a1d36311b66195a8404ab509eda054f5459ae'),
]


def compatibility(work):
    result = io.BytesIO()
    with zipfile.ZipFile(result, 'w') as out:
        for part, path, name, digest in VINTF_INPUTS:
            with Reader(work / (part+'.raw')) as fs:
                data = fs.file(path)
            require(recovery.sha(data) == digest, 'VINTF input differs: '+path)
            out.writestr(recovery.zip_entry(name), data)
    return result.getvalue()


def check_engine(data):
    # Android recovery has no system linker available during the update.
    require(1024 < len(data) <= CONTROL[BINARY] and data[:6] == b'\x7fELF\x01\x01' and
            struct.unpack_from('<HH', data, 16) == (2, 40), 'expected an ARM32 executable')
    offset, = struct.unpack_from('<I', data, 28)
    stride, count = struct.unpack_from('<HH', data, 42)
    require(stride == 32 and 0 < count <= 128 and offset + stride*count <= len(data), 'invalid program headers')
    require(all(struct.unpack_from('<I', data, offset+i*stride)[0] not in (2, 3) for i in range(count)),
            'updater must be statically linked')
    for evidence in [recovery.SOUTH_OTA, recovery.BOOT_SHA256, recovery.south_ota_hash(), recovery.CERT_SHA256]:
        require(evidence.encode() in data, 'missing updater release guard')


def metadata(build, hashes):
    require(type(build) is int and 14 <= build <= 2_100_000_000, 'invalid Suite build number')
    require(not recovery.uses_south(build), 'South Recovery builds are USB-only')
    channel, digest = (recovery.SOUTH_OTA, recovery.south_ota_hash()) if build >= 41 else (recovery.CHANNEL, recovery.RELEASE_SHA256)
    return (f'ota-type=BLOCK\nota-required-cache=0\npre-device=p291_iptv\npost-build={recovery.FINGERPRINT}\n'
            'post-build-incremental=11.356350.01\npost-sdk-level=28\npost-security-patch-level=2018-08-05\n'
            f'post-timestamp=1717055604\nsuite-channel={channel}\nsuite-mode=full-keep-data\n'
            f'suite-boot-sha256={recovery.BOOT_SHA256}\nsuite-recovery-sha256={digest}\n'
            f'suite-build={build}\n' + ''.join(f'suite-{part}-sha256={hashes[part]}\n'
            for part in ['updater', 'vintf', 'system', 'vendor'])).encode('ascii')


def controls(work, engine, build):
    require(build >= 41, 'legacy OTA targets are retired')
    binary = engine.read_bytes()
    check_engine(binary)
    vintf = compatibility(work)
    hashes = {'updater': recovery.sha(binary), 'vintf': recovery.sha(vintf)}
    for part, size in SIZES.items():
        raw = work / (part+'.raw')
        require(raw.stat().st_size == size, 'wrong size: '+part)
        hashes[part] = media.sha256(raw)
    with Reader(work / 'system.raw') as fs:
        contract.verify_identity(fs, build)
        props = fs.file('/build.prop').splitlines()
        require([line for line in props if line.startswith(b'ro.build.fingerprint=')] ==
                [b'ro.build.fingerprint=' + recovery.FINGERPRINT.encode()], 'wrong ro.build.fingerprint')
    return {BINARY: binary, VINTF: vintf, CERT: recovery.certificate(), METADATA: metadata(build, hashes)}


def check_entries(z):
    expected = set(CONTROL) | {part+'.img' for part in SIZES}
    require(len(z.infolist()) == len(expected) and set(z.namelist()) == expected, 'unexpected or duplicate OTA entry')
    for entry in z.infolist():
        name = entry.filename
        require(entry.orig_filename == name and entry.flag_bits & 1 == 0, 'invalid ZIP entry')
        if name in CONTROL:
            require(0 < entry.file_size <= CONTROL[name] and entry.compress_type == zipfile.ZIP_STORED,
                    'bad control file: '+name)
        else:
            require(entry.file_size == SIZES[name[:-4]] and entry.compress_type == zipfile.ZIP_DEFLATED,
                    'invalid full partition payload: '+name)
