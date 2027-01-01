"""Use the pinned South recovery with the release verifier key. Keep the old fh8188-v1
builder and trust store for compatibility with historical audits.
"""
import gzip
import hashlib
import io
from pathlib import Path
import struct
import zipfile
import zlib

from .panel import require

ROOT = Path(__file__).resolve().parents[2]
CHANNEL = 'fh8188-v1'
FINGERPRINT = 'S905L3S/p291_iptv/p291_iptv:9/PPR1/11.356350.01:userdebug/test-keys'
BOOT_SHA256 = '4bc4bf6e684bd83b6274db25015c2ae8c70f7f9d69afa33f796556a5685b3c09'
OEM_RECOVERY = 'eb6fa9726bf57f54e795bb62e23d49f93bbcc0873b4a62dbb7b10b27a0e19745'
KEY_SHA256 = '73aeca6124448a346591296b0f88c4bb8b8e35197068f0532b866b10d3fec5db'
CERT_SHA256 = '5064ab1c9e30775ec60b0d879619f3270b657ca0b7cdb826400f45363ca33232'
CERT = ROOT / 'signing/ota.x509.pem'
PAGE = 2048
SIZE = 24 << 20
RELEASE_SHA256 = '84deec9059f1d322107acbfa575516d3c865340f34310bd037dff3bbe7eb6c9e'


def sha(data):
    return hashlib.sha256(data).hexdigest()


def certificate():
    pem = CERT.read_bytes().replace(b'\r\n', b'\n')
    require(sha(pem) == CERT_SHA256, 'wrong OTA signing certificate')
    return pem


def zip_entry(name):
    # Keep control ZIPs byte-identical to the Linux release on Windows too.
    entry = zipfile.ZipInfo(name)
    entry.create_system = 3
    entry.external_attr = 0o600 << 16
    return entry


def trust_store():
    buf = io.BytesIO()
    with zipfile.ZipFile(buf, 'w') as archive:
        archive.writestr(zip_entry('ota.x509.pem'), certificate())
    return buf.getvalue()


def cpio(data):
    """Parse Android newc. Keep ownership, mode, inode and every unmodified entry byte-exact."""
    entries = {}
    pos = 0
    while pos + 110 <= len(data):
        head = data[pos:pos+110]
        require(head[:6] == b'070701', 'unsupported ramdisk')
        length, nlen = int(head[54:62], 16), int(head[94:102], 16)
        name_end = pos + 110 + nlen
        require(1 < nlen <= 2048 and data[name_end-1] == 0, 'invalid newc name')
        name = data[pos+110:name_end-1].decode('utf8')
        require(name not in entries and not name.startswith('/') and '..' not in name.split('/'), 'invalid cpio path')
        start = (name_end + 3) & ~3
        require(start + length <= len(data), 'truncated ramdisk')
        entries[name] = (data[pos:start], data[start:start+length])
        pos = (start + length + 3) & ~3
        if name == 'TRAILER!!!':
            require(not any(data[pos:]), 'unexpected ramdisk trailer')
            return entries
    raise ValueError('missing newc trailer')


def ramdisk(data, channel=CHANNEL):
    entries = cpio(data)
    public = (ROOT / 'signing/ota.keys').read_bytes().replace(b'\r\n', b'\n')
    require(public.startswith(b'v4 {64,') and sha(public) == KEY_SHA256, 'expected AOSP dumpkey v4')
    require(b'/res/keys' in entries['sbin/recovery'][1] and b'SHA-256 digest' in entries['sbin/recovery'][1],
            'recovery lacks the expected Android verifier')
    props = entries['prop.default'][1]
    require(b'ro.product.device=p291_iptv\n' in props and b'ro.e900v22f.' not in props, 'wrong recovery device')
    overrides = {'res/keys': public, 'prop.default': props.rstrip() + b'\nro.e900v22f.recovery=' + channel.encode() + b'\n'}
    output = bytearray()
    for name, (head, payload) in entries.items():
        if name in overrides:
            payload = overrides[name]
            head = head[:54] + b'%08x' % len(payload) + head[62:]
        output.extend(head + payload + bytes(-len(payload) % 4))
    output.extend(bytes(-len(output) % 512))
    parsed = cpio(bytes(output))
    require(list(parsed) == list(entries), 'ramdisk inventory changed')
    for name, old in entries.items():
        if name in overrides:
            require(parsed[name][1] == overrides[name], 'release configuration differs')
        else:
            require(parsed[name] == old, 'unrelated ramdisk entry differs: ' + name)
    return bytes(output)


def stored_gzip(data):
    # A reproducible gzip stream independent of zlib version and OS. Fits the
    # 24 MiB recovery partition and gives every release the same recovery ID.
    result = bytearray(b'\x1f\x8b\x08\0\0\0\0\0\0\xff')
    for pos in range(0, len(data), 65535):
        block = data[pos:pos+65535]
        result.extend(struct.pack('<BHH', int(pos+len(block) == len(data)), len(block), 65535-len(block)))
        result.extend(block)
    result.extend(struct.pack('<II', zlib.crc32(data), len(data)))
    return bytes(result)


def align(size):
    return (size + PAGE - 1) & -PAGE


def parts(image):
    k, _, r, _, s, _, _, p, version = struct.unpack_from('<9I', image, 8)
    require(image[:8] == b'ANDROID!' and p == PAGE and version == 1, 'wrong Android image format')
    ks, rs, ss = PAGE, PAGE + align(k), PAGE + align(k) + align(r)
    return image[ks:ks+k], image[rs:rs+r], image[ss:ss+s]


def build(base, items, target):
    with base.open('rb') as src:
        boot, original, dtbo = [items[i].bytes(src) for i in (8, 26, 16)]
    require(sha(boot) == BOOT_SHA256 and sha(original) == OEM_RECOVERY, 'unexpected boot set')
    kernel, packed, second = parts(original)
    bootkernel, _, bootsecond = parts(boot)
    require((kernel, second) == (bootkernel, bootsecond), 'inconsistent kernel or second stage')
    require(dtbo[:4] == b'\xd7\xb7\xab\x1e' and len(dtbo) == 438, 'incorrect DTBO')
    release = ramdisk(gzip.decompress(packed))
    compressed = stored_gzip(release)
    # AOSP mkbootimg v1 layout. Only the first page is a header. The stock
    # repack's obsolete recovery DTBO offset must never be used for a new image.
    header = bytearray(original[:PAGE])
    struct.pack_into('<I', header, 16, len(compressed))
    off = PAGE + align(len(kernel)) + align(len(compressed)) + align(len(second))
    struct.pack_into('<IQI', header, 1632, len(dtbo), off, 1648)
    body = bytearray()
    image_id = hashlib.sha1()  # Android boot image v1 identifier, not package authentication
    for data in [kernel, compressed, second, dtbo]:
        image_id.update(data)
        image_id.update(struct.pack('<I', len(data)))
        body.extend(data + bytes(-len(data) % PAGE))
    header[576:608] = image_id.digest().ljust(32, b'\0')
    require(len(body) + PAGE <= SIZE, 'recovery image too large')
    image = bytes(header + body).ljust(SIZE, b'\0')
    require(sha(image) == RELEASE_SHA256, 'recovery changed, review and select a new OTA channel')
    target.write_bytes(image)
    k, r, s = parts(target.read_bytes())
    require(k == bootkernel and s == bootsecond and gzip.decompress(r) == release and image[off:off+len(dtbo)] == dtbo,
            'recovery readback mismatch')
    print('fh8188-v1 recovery verified, unmodified kernel, recovery executable and fstab, SHA-256', sha(image))
    return '0x' + header[576:608].hex(), sha(image)

# Keep historical constants intact for audits and old signed OTA fixtures.
SOUTH_CHANNEL = 'fh8188-south-usb'
SOUTH_FROM = 40
SOUTH_INPUT = '0df78e947996e84736bb3e4f75b2947c2a56258b25c7a22ca6422940949e74d0'
SOUTH_PARTITION = 'e94aca7059bb9b8db78cd37b555fa5583a124ad0127512d87b0b87928bceb847'


def uses_south(build):
    return build in (28, 29, 40)


def south(target):
    image = (ROOT / 'lab/south/recovery.img').read_bytes()
    require(len(image) == 18739200 and sha(image) == SOUTH_INPUT, 'wrong South recovery')
    entries = cpio(gzip.decompress(parts(image)[1]))
    require(b'ro.product.device=p291_iptv' in entries['prop.default'][1].splitlines()
            and b'/udisk/factory_update_param.aml' in entries['sbin/recovery'][1], 'wrong Recovery interface')
    payload = image.ljust(SIZE, bytes(1))
    require(sha(payload) == SOUTH_PARTITION, 'wrong partition payload')
    target.write_bytes(payload)
    return '0x'+image[576:608].hex(), SOUTH_PARTITION

SOUTH_OTA = 'fh8188-south-v1'


def south_ota_image():
    original = (ROOT / 'lab/south/recovery.img').read_bytes()
    require(sha(original) == SOUTH_INPUT, 'wrong South image')
    kernel, packed, second = parts(original)
    require(struct.unpack_from('<I', original, 1632)[0] == 0, 'unexpected DTBO')
    entries = cpio(gzip.decompress(packed))
    require(all(marker in entries['sbin/recovery'][1] for marker in
                (b'update_package', b'META-INF/com/google/android/update-binary', b'/tmp/update-binary')),
            'South Recovery lacks the expected installer interface')
    data = ramdisk(gzip.decompress(packed), SOUTH_OTA)
    # Stable across zlib releases. Keep both clients on the same partition digest.
    compressed = stored_gzip(data)
    header = bytearray(original[:PAGE])
    struct.pack_into('<I', header, 16, len(compressed))
    identifier = hashlib.sha1()
    body = bytearray()
    for part in (kernel, compressed, second, b''):
        identifier.update(part)
        identifier.update(struct.pack('<I', len(part)))
        body.extend(part + bytes(-len(part) % PAGE))
    header[576:608] = identifier.digest().ljust(32, bytes(1))
    require(len(header) + len(body) <= SIZE, 'South recovery too large')
    result = bytes(header + body).ljust(SIZE, bytes(1))
    k, r, s = parts(result)
    require(k == kernel and s == second and gzip.decompress(r) == data, 'South readback mismatch')
    return result


def south_ota_hash():
    import os
    digest = os.environ.get('SOUTH_HASH', '')
    require(len(digest) == 64 and all(c in '0123456789abcdef' for c in digest), 'missing South OTA digest')
    return digest


if __name__ == '__main__':
    image = south_ota_image()
    print('SOUTH_HASH=' + sha(image))
