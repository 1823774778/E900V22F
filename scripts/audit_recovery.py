"""Check historical USB and OTA artifacts without mounting or executing their contents."""
import argparse
import gzip
import hashlib
from pathlib import Path
import subprocess
import tempfile
import zipfile

from fh8188 import contract, media, panel, recovery
from fh8188.filesystem import Reader
from fh8188.panel import require
import ota_policy as policy
from verify_ota_signature import verify

WORK = Path('work/audit')
USB = {
    16: '5afe7cf93d12fe8a2835f1f82803d43d7a0ee7e643cda19dda016c0c91beccab',
    19: 'd60ff145fb5f9cf07d2b89444bddf8b1f60d4cdeacc30f7d65d698ad21aa8f54',
    22: '28de05d72aebe5b91a49b5bb1962dbc8701ff654b532afff1aab473c42a072ea',
}


def fetch(number, name, digest, directory=WORK):
    dest = directory / f'{number}.{name.rsplit(".", 1)[1]}'
    url = f'https://github.com/1823774778/E900V22F/releases/download/suite-build-{number}/E900V22F-Suite-{name}'
    subprocess.run(['curl', '-fsSL', '--retry', '4', '--proto', '=https', '--proto-redir', '=https',
                    '-o', dest, url], check=True)
    require(media.sha256(dest) == digest, f'wrong artifact: {name} #{number}')
    return dest


def inspect_rec(image, dt):
    require(recovery.sha(image) == recovery.RELEASE_SHA256, 'different recovery')
    entries = recovery.cpio(gzip.decompress(recovery.parts(image)[1]))
    require(entries['res/keys'][1] == Path('signing/ota.keys').read_bytes(), 'wrong recovery keys')
    require(b'ro.e900v22f.recovery=fh8188-v1\n' in entries['prop.default'][1], 'wrong channel')
    binary = entries['sbin/recovery'][1]
    print('Recovery fstab:', entries['etc/recovery.fstab'][1].decode())
    print('Recovery interfaces:', {k: k.encode() in binary for k in
          ['--update_package', 'update_package', '/res/keys', policy.BINARY, '/tmp/update-binary',
           'compatibility.zip', '/cache/recovery/last_log', 'block.map', '/misc', 'update_engine_sideload']})
    tree = panel.target(gzip.decompress(dt))[2]
    print('Partition sizes:', {k: int.from_bytes(v['size'], 'big') for k, v in tree.props.items()
                               if k.startswith('/partitions/') and 'size' in v})
    for marker in [b'update_package', b'/res/keys', policy.BINARY.encode(), b'/tmp/update-binary']:
        require(marker in binary, 'missing recovery interface: ' + marker.decode())


def source_27():
    """Use the real pre-South firmware as the source for the signed OTA rehearsal."""
    WORK.mkdir(parents=True, exist_ok=True)
    with tempfile.TemporaryDirectory(dir=WORK) as tmp:
        image = fetch(27, 'USB.img', '538d431af94e605e365ef7afb4ab8bcbcf1b7b9bec5693df875dec77f72e462c', Path(tmp))
        _, items = media.inspect(image)
        raw = Path(tmp) / 'system.raw'
        with image.open('rb') as src, raw.open('wb') as out:
            require(items[8].digest(src) == recovery.BOOT_SHA256, 'unexpected build 27 boot image')
            inspect_rec(items[media.RECOVERY].bytes(src), items[media.DT].bytes(src))
            system = items[media.SYSTEM]
            src.seek(system.offset)
            media.unpack_sparse(src, system.size, out.write)
        with Reader(raw) as fs:
            contract.verify_identity(fs, 27)
            (WORK / 'build27.prop').write_bytes(fs.file('/build.prop'))
        print('Verified build 27 boot, Recovery, channel and installed OTA trust store')


def audit():
    WORK.mkdir(parents=True, exist_ok=True)
    ota = fetch(19, 'OTA.zip', '7e96f84ab573707202acb1e93211e36d9676633d653a32742aa4b3ffb3c461b0')
    verify(ota, recovery.CERT, 'openssl')
    with zipfile.ZipFile(ota) as z:
        policy.check_entries(z)
        policy.check_engine(z.read(policy.BINARY))
        print('ZIP entries:', [(e.filename, e.file_size) for e in z.infolist()])
        print(z.read(policy.METADATA).decode())
        require(z.read(policy.CERT) == recovery.certificate(), 'incorrect certificate')
        for n, expected in USB.items():
            path = fetch(n, 'USB.img', expected)
            _, items = media.inspect(path)
            with path.open('rb') as src:
                print('Auditing USB build', n)
                require(items[8].digest(src) == recovery.BOOT_SHA256, 'wrong boot')
                inspect_rec(items[media.RECOVERY].bytes(src), items[media.DT].bytes(src))
                for i in (media.SYSTEM, media.VENDOR):
                    item = items[i]
                    raw = WORK / (item.sub + '.raw')
                    src.seek(item.offset)
                    with raw.open('wb') as out:
                        size = media.unpack_sparse(src, item.size, out.write)
                    require(size == policy.SIZES[item.sub], 'unexpected filesystem size')
                    with Reader(raw) as fs:
                        if i == media.SYSTEM:
                            props = fs.file('/build.prop')
                            require(f'ro.e900v22f.build={n}'.encode() in props.splitlines(), 'wrong build')
                            require(fs.file('/etc/security/otacerts.zip') == recovery.trust_store(), 'wrong trust store')
                            if n == 16:
                                (WORK / 'build16.prop').write_bytes(props)
                        else:
                            print('Android fstab:', fs.file('/etc/fstab.amlogic').decode())
                    if n == 19:
                        with z.open(item.sub + '.img') as payload:
                            digest = hashlib.file_digest(payload, 'sha256').hexdigest()
                        require(media.sha256(raw) == digest, 'OTA differs from USB: ' + item.sub)
                        print('OTA matches expanded USB', item.sub, digest)
                if n == 19:
                    require(z.read(policy.VINTF) == policy.compatibility(WORK), 'wrong VINTF inputs')
    print('Offline evidence only. Bootloader, hardware and real partition writes not tested.')


if __name__ == '__main__':
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--source-27', action='store_true')
    if parser.parse_args().source_27:
        source_27()
    else:
        audit()
