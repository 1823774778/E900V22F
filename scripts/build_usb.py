#!/usr/bin/env python3
"""Build the Amlogic USB-Burning / SD-card image for E900V22F."""

from __future__ import annotations

import argparse
import hashlib
import struct
import sys
import zlib
from pathlib import Path


ITEM_SIZE = 576
TABLE_OFFSET = 64
TEMPLATE_COUNT = 25
ITEM_COUNT = TEMPLATE_COUNT + 2  # dtbo and its VERIFY record
DATA_OFFSET = TABLE_OFFSET + ITEM_COUNT * ITEM_SIZE
SPARSE_MAGIC = b"\x3a\xff\x26\xed"

# Items copied verbatim from the B860AV5.1-M2 / B860AV5.2M S905L3SB
# USB-burning template. Keep the two USB stages and their combined SDC image
# together. None is the payload of the device's bootloader partition.
BASE_FILES = {
    0: "item00.bin",
    1: "item01.bin",
    4: "item04.bin",
    16: "item16.bin",
}

# Items taken from the pinned E900V22F update archive (GXLX3 only).
STOCK_FILES = {
    2: "dt.img",
    5: "boot.img",
    7: "bootloader.img",
    11: "logo.img",
    19: "recovery.img",
    25: "dtbo.img",
}

# Payloads rebuilt with the official partition sizes.
REBUILT_FILES = {
    9: "cache.sparse",  # create empty, never include the donor's recovery state
    14: "odm.sparse",
    17: "product.sparse",
    21: "system.sparse",
    23: "vendor.sparse",
}

SHARED = {
    13: 2,  # dtb/meson1 -> dtb PARTITION
}

VERIFY_OF = {
    3: 2,
    6: 5,
    8: 7,
    10: 9,
    12: 11,
    15: 14,
    18: 17,
    20: 19,
    22: 21,
    24: 23,
    26: 25,
}


def sha1_file(path: Path) -> str:
    digest = hashlib.sha1()
    with path.open("rb") as handle:
        while True:
            chunk = handle.read(4 * 1024 * 1024)
            if not chunk:
                break
            digest.update(chunk)
    return digest.hexdigest()


def payload_type(path: Path) -> int:
    with path.open("rb") as handle:
        magic = handle.read(4)
    return 254 if magic == SPARSE_MAGIC else 0


def set_item_record(
    record: bytearray,
    item_id: int,
    file_type: int,
    offset: int,
    size: int,
) -> None:
    struct.pack_into(
        "<IIQQQ",
        record,
        0,
        item_id,
        file_type,
        0,
        offset,
        size,
    )


def image_crc(path: Path) -> int:
    crc = 0
    with path.open("rb") as handle:
        handle.seek(4)
        while True:
            chunk = handle.read(8 * 1024 * 1024)
            if not chunk:
                break
            crc = zlib.crc32(chunk, crc)
    return crc ^ 0xFFFFFFFF


def build(args: argparse.Namespace) -> None:
    template = args.template.resolve()
    stock = args.stock_dir.resolve()

    prefix = (template / "prefix.bin").read_bytes()
    if len(prefix) != TABLE_OFFSET + TEMPLATE_COUNT * ITEM_SIZE:
        raise ValueError(f"unexpected prefix size: {len(prefix)}")
    magic, version, item_align, count = _check_header(prefix[:64])

    records = [
        bytearray(prefix[TABLE_OFFSET + i * ITEM_SIZE : TABLE_OFFSET + (i + 1) * ITEM_SIZE])
        for i in range(count)
    ]
    # Record 7 in the donor template aliases item 4. Clear both backup fields,
    # not the verify bit, before assigning an independent partition payload.
    struct.pack_into('<HH', records[7], 548, 0, 0)
    for kind in (b'PARTITION', b'VERIFY'):
        record = bytearray(ITEM_SIZE)
        struct.pack_into('<I', record, 0, len(records))
        struct.pack_into('<256s256sI', record, 32, kind, b'dtbo', int(kind == b'PARTITION'))
        records.append(record)
    for index, record in enumerate(records):
        item_id = struct.unpack_from("<I", record, 0)[0]
        if item_id != index:
            raise ValueError(f"template item {index} has id {item_id}")
    files: dict[int, Path] = {}
    for item_id, filename in BASE_FILES.items():
        files[item_id] = template / filename
    for item_id, filename in STOCK_FILES.items():
        files[item_id] = stock / filename
    for item_id, filename in REBUILT_FILES.items():
        files[item_id] = args.rebuilt_dir.resolve() / filename
    missing = [f"{item_id}:{path}" for item_id, path in files.items() if not path.is_file()]
    if missing:
        raise FileNotFoundError("missing USB payloads:\n  " + "\n  ".join(missing))
    if files[4].read_bytes() != files[0].read_bytes() + files[1].read_bytes():
        raise ValueError('inconsistent USB/SDC loader stages')
    if b'AML_LP5_PHY_GXLX3_' not in files[7].read_bytes():
        raise ValueError('expected the GXLX3 bootloader, not the GXL variant')
    with files[9].open('rb') as handle:
        header = handle.read(28)
    if (len(header) != 28 or header[:4] != SPARSE_MAGIC or
            struct.unpack_from('<II', header, 12) != (4096, 262144)):
        raise ValueError('expected a fresh 1 GiB GXLX3 cache')

    print("hashing payloads ...")
    digests = {item_id: sha1_file(path) for item_id, path in files.items()}
    for shared_id, source_id in SHARED.items():
        digests[shared_id] = digests[source_id]

    args.out.parent.mkdir(parents=True, exist_ok=True)
    temp_out = args.out.with_name(args.out.name + ".building")
    offsets: dict[int, int] = {}
    sizes: dict[int, int] = {}
    types: dict[int, int] = {}

    with temp_out.open("wb+") as out:
        out.write(prefix[:TABLE_OFFSET])
        out.seek(DATA_OFFSET)
        for item_id in range(ITEM_COUNT):
            record = records[item_id]
            if item_id in SHARED:
                source = SHARED[item_id]
                if struct.unpack_from("<H", record, 548)[0] != 1:
                    raise ValueError(f"item {item_id} was expected to be a backup item")
                if struct.unpack_from("<H", record, 550)[0] != source:
                    raise ValueError(f"item {item_id} backup id changed")
                offsets[item_id] = offsets[source]
                sizes[item_id] = sizes[source]
                types[item_id] = types[source]
                set_item_record(record, item_id, types[item_id], offsets[item_id], sizes[item_id])
                continue

            if item_id in VERIFY_OF:
                source = VERIFY_OF[item_id]
                verify_bytes = f"sha1sum {digests[source]}".encode("ascii")
                if len(verify_bytes) != 48:
                    raise AssertionError("unexpected verify blob length")
                file_type = 0
                data_path = None
            else:
                data_path = files[item_id]
                verify_bytes = None
                file_type = payload_type(data_path)

            if out.tell() % 4:
                out.write(b"\0" * (4 - out.tell() % 4))
            offset = out.tell()
            if data_path is not None:
                size = data_path.stat().st_size
                with data_path.open("rb") as incoming:
                    while True:
                        chunk = incoming.read(4 * 1024 * 1024)
                        if not chunk:
                            break
                        out.write(chunk)
            else:
                size = len(verify_bytes)
                out.write(verify_bytes)
            if out.tell() - offset != size:
                raise AssertionError(f"short write for item {item_id}")
            offsets[item_id] = offset
            sizes[item_id] = size
            types[item_id] = file_type
            set_item_record(record, item_id, file_type, offset, size)

        image_size = out.tell()
        out.seek(0)
        out.write(struct.pack("<IIIQII", 0, version, magic, image_size, item_align, len(records)))
        out.seek(TABLE_OFFSET)
        for record in records:
            out.write(record)
        out.flush()
        del out
        os_fsync(temp_out)
        crc = image_crc(temp_out)
        with temp_out.open("r+b") as final:
            final.seek(0)
            final.write(struct.pack("<I", crc))
            final.flush()
            os_fsync(temp_out)

    # Verify the checksum before declaring the image ready.
    if image_crc(temp_out) != crc:
        raise AssertionError("self-check of USB image CRC failed")
    temp_out.replace(args.out)
    print(f"wrote {args.out} ({args.out.stat().st_size} bytes, crc=0x{crc:08x})")
    for item_id in (2, 4, 5, 7, 11, 13, 14, 17, 19, 21, 23):
        print(
            f"  item {item_id:2d}: offset=0x{offsets[item_id]:08x} "
            f"size={sizes[item_id]} type={types[item_id]}"
        )


def _check_header(data: bytes):
    if len(data) < 28:
        raise ValueError("truncated AML header")
    crc, version, magic, image_size, item_align, count = struct.unpack("<IIIQII", data[:28])
    if version != 2 or magic != 0x27B51956 or item_align != 4 or count != TEMPLATE_COUNT:
        raise ValueError(
            f"unexpected AML template: version={version} magic=0x{magic:08x} "
            f"align={item_align} count={count}"
        )
    return magic, version, item_align, count


def os_fsync(path: Path) -> None:
    import os

    fd = os.open(str(path), os.O_RDWR)
    try:
        os.fsync(fd)
    finally:
        os.close(fd)


def main(argv=None) -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--template", type=Path, default=Path(__file__).resolve().parent.parent / "usb-base")
    parser.add_argument("--stock-dir", type=Path, required=True, help="directory with unlocked stock OTA files")
    parser.add_argument("--rebuilt-dir", type=Path, required=True, help="directory with official-size sparse images")
    parser.add_argument("--out", type=Path, required=True)
    args = parser.parse_args(argv)
    build(args)
    return 0


if __name__ == "__main__":
    try:
        sys.exit(main())
    except Exception as exc:
        print(f"ERROR: {exc}", file=sys.stderr)
        raise
