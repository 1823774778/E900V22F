#!/usr/bin/env python3
"""Assemble a whole-file SHA-256/RSA signed 8188 recovery package, then verify it."""
import argparse
import hashlib
from pathlib import Path
import shutil
import struct
import subprocess
import tempfile
import zipfile

from fh8188 import media, recovery
from fh8188.panel import require
import ota_policy as policy
from verify_ota_signature import verify as verify_signature


def sign_zip(archive, key, temp):
    # Android's signature covers all bytes through the EOCD, except its last
    # two bytes (comment length). Recovery reads the detached CMS in the comment.
    with archive.open('r+b') as stream:
        stream.seek(-22, 2)
        end = stream.read()
        require(end[:4] == b'PK\x05\x06' and end[-2:] == b'\0\0', 'unexpected ZIP footer')
        stream.truncate(stream.tell()-2)
    signed = temp / 'whole.der'
    subprocess.run(['openssl', 'cms', '-sign', '-binary', '-noattr', '-md', 'sha256', '-outform', 'DER',
                    '-signer', recovery.CERT, '-inkey', key, '-keyform', 'DER', '-in', archive, '-out', signed], check=True)
    signature = signed.read_bytes()
    comment = b'signed by E900V22F\0' + signature
    length = len(comment)+6
    comment += struct.pack('<H2sH', len(signature)+6, b'\xff\xff', length)
    require(length < 65536 and b'PK\x05\x06' not in comment, 'ambiguous signed ZIP comment')
    with archive.open('ab') as stream:
        stream.write(struct.pack('<H', length)+comment)


def verify(archive, controls, work, temp):
    require(0 < archive.stat().st_size <= policy.LIMIT, 'OTA exceeds the device limit')
    verify_signature(archive, recovery.CERT, shutil.which('openssl') or 'openssl')
    with zipfile.ZipFile(archive) as src:
        policy.check_entries(src)
        for name, data in controls.items():
            require(src.read(name) == data, 'unexpected control file: '+name)
        pub, sig, info = temp / 'public.pem', temp / 'signature', temp / 'metadata'
        pub.write_bytes(subprocess.check_output(['openssl', 'x509', '-in', recovery.CERT, '-noout', '-pubkey']))
        sig.write_bytes(src.read(policy.METADATA+'.sig'))
        info.write_bytes(src.read(policy.METADATA))
        subprocess.run(['openssl', 'dgst', '-sha256', '-verify', pub, '-signature', sig, info], check=True)
        for part, size in policy.SIZES.items():
            with src.open(part+'.img') as stream:
                digest = hashlib.file_digest(stream, 'sha256').hexdigest()
                require(stream.tell() == size and digest == media.sha256(work / (part+'.raw')), 'bad payload: '+part)
            print(part, 'full recovery payload matches checked USB filesystem', digest)


def build(work, engine, number, key, output):
    output.parent.mkdir(exist_ok=True, parents=True)
    controls = policy.controls(work, engine, number)
    with tempfile.TemporaryDirectory(dir=output.parent) as path:
        tmp = Path(path)
        info = tmp / 'metadata'
        info.write_bytes(controls[policy.METADATA])
        sig = subprocess.check_output(['openssl', 'dgst', '-sha256', '-keyform', 'DER', '-sign', key, info])
        require(len(sig) == 256, 'wrong metadata signature length')
        archive = tmp / 'update.zip'
        with zipfile.ZipFile(archive, 'w', allowZip64=False) as out:
            for name, data in {**controls, policy.METADATA+'.sig': sig}.items():
                out.writestr(recovery.zip_entry(name), data)
            for part in policy.SIZES:
                print('compressing', part, flush=True)
                out.write(work / (part+'.raw'), part+'.img', compress_type=zipfile.ZIP_DEFLATED, compresslevel=5)
        sign_zip(archive, key, tmp)
        verify(archive, controls, work, tmp)
        archive.replace(output)
    print('Verified OTA', output.name, media.sha256(output))


if __name__ == '__main__':
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--work', type=Path, required=True)
    parser.add_argument('--updater', type=Path, required=True)
    parser.add_argument('--build', type=int, required=True)
    parser.add_argument('--key', type=Path, required=True, help='PKCS#8 DER file outside of the repository')
    parser.add_argument('--output', type=Path, default=Path('dist/E900V22F-Suite-OTA.zip'))
    args = parser.parse_args()
    build(args.work, args.updater, args.build, args.key, args.output)
