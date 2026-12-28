"""Rebuild model-spell from the pinned Alpha Cephei archive, without Vosk or a network."""
import argparse
import hashlib
import math
from pathlib import Path
import string
import struct
import zipfile

SOURCE = 'vosk-model-small-en-us-0.15'
SHA256 = '30f26242c4eb449f948e42cb302dd7a686cb29a3423a8367f99ff41780942498'
DEST = Path(__file__).resolve().parents[1] / 'app/src/main/assets/model-spell'
# Word IDs queried with vosk_model_find_word on this exact unmodified model.
TOKENS = list(string.ascii_lowercase) + 'zero one two three four five six seven eight nine zed zee double oh [unk]'.split()
IDS = [94782, 95510, 64266, 123079, 42889, 150713, 40149, 129256, 105150, 42685,
       39449, 151647, 150977, 150402, 5579, 87469, 30216, 118568, 149914, 52724,
       59230, 49641, 126315, 151993, 24437, 130026, 129355, 23882, 55019, 51729,
       146497, 146907, 64163, 76770, 128871, 10056, 130144, 130029, 126326, 5582, 152208]


def grammar():
    # OpenFst vector/standard. One final state with equiprobable self loops.
    words = '<eps> 0\n' + ''.join(f'{w} {i}\n' for w, i in zip(TOKENS, IDS, strict=True))
    header = struct.pack('<Ii6si8siiQqqq', 0x7eb2fdd6, 6, b'vector', 8, b'standard', 2, 0, 3, 0, 1, len(IDS))
    state = struct.pack('<fq', 0.0, len(IDS))
    arcs = b''.join(struct.pack('<iifi', i, i, math.log(len(IDS)), 0) for i in sorted(IDS))
    return {'graph/words.txt': words.encode('ascii'), 'graph/Gr.fst': header + state + arcs}


def build(archive, dest):
    if hashlib.sha256(archive.read_bytes()).hexdigest() != SHA256:
        raise ValueError('unexpected source model archive')
    generated = grammar()
    with zipfile.ZipFile(archive) as z:
        for item in z.infolist():
            if item.is_dir():
                continue
            name = Path(item.filename).relative_to(SOURCE).as_posix()
            if name not in generated:
                generated[name] = z.read(item)
    for name, data in generated.items():
        target = dest / name
        target.parent.mkdir(parents=True, exist_ok=True)
        target.write_bytes(data)


if __name__ == '__main__':
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('archive', type=Path, help='https://alphacephei.com/vosk/models/' + SOURCE + '.zip')
    parser.add_argument('--dest', type=Path, default=DEST)
    args = parser.parse_args()
    build(args.archive, args.dest)
