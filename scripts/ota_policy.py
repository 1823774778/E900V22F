"""The only allowed update format for this single-slot GXLX3 build."""
import hashlib
from pathlib import Path

GOOGLE = 'META-INF/com/google/android/'
SCRIPT = GOOGLE + 'updater-script'
BINARY = GOOGLE + 'update-binary'
METADATA = 'META-INF/com/android/metadata'
FIXED = {
    BINARY: '180d588c85baa0da690abb8ba206abd43778a03be6b27ad8b515185a67b1cc74',
    'META-INF/com/android/otacert': 'a4384ba815b9499a5ce349b4e33c1755278873fe2eac150a068823f526e6dbde',
    'compatibility.zip': '18d6149c53ffd7272c9329cbb6fb06d697d1112b7f43465f4af511ef7504ceb6',
}
BLOCKS = {'system': 327680, 'vendor': 81920}
TEMPLATE = Path(__file__).resolve().parents[1] / 'app/src/main/assets/ota/updater-script.in'
# Both the generator and verifier read the same template. Pin the reviewed
# bytes separately so neither can silently accept a new write or a lost guard.
# Path.read_text normalizes CRLF checkouts to the LF bytes used in the OTA.
TEMPLATE_SHA256 = '1a235b3cbb71374ebc35758fe3dae35a628ea7aaf24d962a0382207e405b8de4'
FINGERPRINT = 'E900V22F/E900V22F/E900V22F:9/PPR1.180610.011/20240426:userdebug/test-keys'


def fixed_files(archive):
    files = {}
    for name, digest in FIXED.items():
        members = [i for i in archive.infolist() if i.filename == name]
        if len(members) != 1 or members[0].orig_filename != name or members[0].file_size > 2 << 20:
            raise ValueError(f'missing, duplicate or invalid OTA dependency: {name}')
        data = archive.read(members[0])
        if hashlib.sha256(data).hexdigest() != digest:
            raise ValueError(f'unexpected OTA dependency: {name}')
        files[name] = data
    return files


def control_files(build, system, vendor):
    if type(build) is not int or not 10 <= build <= 2_100_000_000:
        raise ValueError('invalid Suite build number')
    script = TEMPLATE.read_text(encoding='ascii')
    if hashlib.sha256(script.encode('ascii')).hexdigest() != TEMPLATE_SHA256:
        raise ValueError('unreviewed keep-data updater template')
    script = script.replace('@BUILD@', str(build))
    metadata = (f'ota-type=BLOCK\nota-required-cache=0\npre-device=p291_iptv\npost-build={FINGERPRINT}\n'
                'post-build-incremental=1.0.0\npost-sdk-level=28\npost-security-patch-level=2018-08-05\n'
                'post-timestamp=1714103048\nproduct_chipId=L3\nproduct_device=p291_iptv\n'
                'product_manufacturer=SKYWORTH\nsuite-channel=gxlx3-20240426\n'
                f'suite-mode=full-keep-data\nsuite-build={build}\n')
    for part, path in [('system', system), ('vendor', vendor)]:
        if path.stat().st_size != BLOCKS[part] * 4096:
            raise ValueError(f'wrong {part} size')
        # Recovery implements range_sha1. Package authentication is separate.
        digest = hashlib.sha1()
        with path.open('rb') as f:
            for data in iter(lambda: f.read(4 << 20), b''):
                digest.update(data)
        script = script.replace('@' + part.upper() + '@', digest.hexdigest())
        metadata += f'suite-{part}-sha1={digest.hexdigest()}\n'
    if '@' in script:
        raise ValueError('unexpanded placeholder in keep-data template')
    return {SCRIPT: script.encode('ascii'), METADATA: metadata.encode('ascii')}
