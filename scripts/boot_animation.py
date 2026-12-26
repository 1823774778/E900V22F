"""A small, visibly moving Android boot-stage indicator (no external assets)."""

import struct
import zipfile
import zlib


def chunk(kind, data):
    return (struct.pack('>I', len(data)) + kind + data
            + struct.pack('>I', zlib.crc32(kind + data)))


def write_animation(path):
    width, height = 960, 540
    glyphs = {
        'E': [31, 16, 16, 30, 16, 16, 31], '9': [14, 17, 17, 15, 1, 1, 14],
        '0': [14, 17, 17, 17, 17, 17, 14], 'V': [17, 17, 17, 17, 17, 10, 4],
        '2': [14, 17, 1, 2, 4, 8, 31], 'F': [31, 16, 16, 30, 16, 16, 16],
    }
    # RGB scanlines with PNG filter 0. Keep each PNG uncompressed at the ZIP level.
    stride = 1 + width * 3
    pixels = bytearray((b'\0' + b'\x08\x12\x22' * width) * height)

    def rect(x, y, w, h, color):
        for row in range(y, y + h):
            pos = row * stride + 1 + 3 * x
            pixels[pos:pos + w * 3] = bytes(color) * w

    for index, char in enumerate('E900V22F'):
        for y, bits in enumerate(glyphs[char]):
            for x in range(5):
                if bits & (16 >> x):
                    rect(264 + index * 56 + x * 8, 210 + y * 8, 8, 8, (235, 247, 255))

    header = b'\x89PNG\r\n\x1a\n' + chunk(b'IHDR', struct.pack('>IIBBBBB', width, height, 8, 2, 0, 0, 0))
    with zipfile.ZipFile(path, 'w', compression=zipfile.ZIP_STORED) as archive:
        archive.writestr('desc.txt', f'{width} {height} 18\np 0 0 part0\n')
        for frame in range(36):
            rect(264, 310, 432, 12, (33, 57, 79))
            rect(264 + (18 - abs(frame - 18)) * 18, 310, 108, 12, (50, 212, 255))
            png = header + chunk(b'IDAT', zlib.compress(pixels, 5)) + chunk(b'IEND', b'')
            archive.writestr(f'part0/{frame:03d}.png', png)
