"""Prepare Tide's signed download information from the verified USB partitions."""
import argparse
import base64
import json
from pathlib import Path
import subprocess
import tempfile

import build_ota
import release
from fh8188 import contract, media, recovery
from fh8188.filesystem import Reader
from fh8188.panel import require

PACKAGE = 'E900V22F-Suite-OTA.zip'
TICKET = 'tide.json'


def signed_body(build, package):
    require(not recovery.uses_south(build), 'South Recovery builds are USB-only')
    version, notes = release.changelog()
    fields = dict(device='p291_iptv', channel=recovery.CHANNEL, recovery=recovery.RELEASE_SHA256,
                  mode='full-keep-data', file=PACKAGE, build=build, version=version,
                  size=package.stat().st_size, sha256=media.sha256(package), notes=notes)
    return b'TIDE-FW/1\n' + json.dumps(fields, ensure_ascii=False, separators=(',', ':')).encode()


def prepare(build, work, updater, key, out):
    require(34 <= build < recovery.SOUTH_FROM, 'bad Tide build number')
    out.mkdir(exist_ok=True, parents=True)
    package = out / PACKAGE
    version, notes = release.changelog()
    with Reader(work / 'system.raw') as system:
        embedded = json.loads(system.file(contract.CHANGES))
        require(embedded == dict(build=build, version=version, notes=notes), 'installed changes differ from release')
    build_ota.build(work, updater, build, key, package)
    body = signed_body(build, package)
    with tempfile.TemporaryDirectory() as tmp:
        public = Path(tmp) / 'public.pem'
        proof = Path(tmp) / 'signature'
        public.write_bytes(subprocess.check_output(['openssl', 'x509', '-in', recovery.CERT, '-noout', '-pubkey']))
        proof.write_bytes(subprocess.check_output(['openssl', 'dgst', '-sha256', '-keyform', 'DER',
                                                   '-sign', key], input=body))
        subprocess.run(['openssl', 'dgst', '-sha256', '-verify', public, '-signature', proof],
                       input=body, check=True)
        ticket = dict(payload=base64.b64encode(body).decode(),
                      signature=base64.b64encode(proof.read_bytes()).decode())
    data = json.dumps(ticket, separators=(',', ':')).encode()
    require(len(data) <= 16384, 'ticket exceeds the Tide client limit')
    (out / TICKET).write_bytes(data)
    (out / 'SHA256SUMS.txt').write_text(
        ''.join(f'{media.sha256(out / item)}  {item}\n' for item in (PACKAGE, TICKET)), encoding='ascii')
    require({p.name for p in out.iterdir()} == {PACKAGE, TICKET, 'SHA256SUMS.txt'}, 'unexpected Tide artifacts')


if __name__ == '__main__':
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--build', type=int, required=True)
    parser.add_argument('--work', type=Path, required=True)
    parser.add_argument('--updater', type=Path, required=True)
    parser.add_argument('--key', type=Path, required=True)
    parser.add_argument('--out', type=Path, required=True)
    args = parser.parse_args()
    prepare(args.build, args.work, args.updater, args.key, args.out)
