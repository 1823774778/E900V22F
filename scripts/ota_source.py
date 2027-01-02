"""Read the installed build identity from a pinned, previously published USB image for Recovery CI."""
import argparse
from pathlib import Path
import tempfile

from fh8188 import contract, media, recovery
from fh8188.filesystem import Reader
from fh8188.panel import require


def source_props(image, number, digest):
    require(number >= 41 and media.sha256(image) == digest, 'unexpected source image')
    _, items = media.inspect(image)
    with tempfile.TemporaryDirectory() as tmp:
        raw = Path(tmp) / 'system.raw'
        with image.open('rb') as src, raw.open('wb') as target:
            require(items[8].digest(src) == recovery.BOOT_SHA256, 'source boot mismatch')
            require(items[media.RECOVERY].digest(src) == recovery.south_ota_hash(), 'source Recovery mismatch')
            system = items[media.SYSTEM]
            src.seek(system.offset)
            media.unpack_sparse(src, system.size, target.write)
        with Reader(raw) as fs:
            contract.verify_identity(fs, number)
            return fs.file('/build.prop')


if __name__ == '__main__':
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--image', type=Path, required=True)
    parser.add_argument('--build', type=int, required=True)
    parser.add_argument('--sha256', required=True)
    parser.add_argument('--out', type=Path, required=True)
    args = parser.parse_args()
    args.out.write_bytes(source_props(args.image, args.build, args.sha256))
    print('Verified source boot, Recovery, update marker and trust store for build', args.build)
