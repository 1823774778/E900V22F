#!/usr/bin/env python3
"""Structural verification for the generated E900V22F OTA and USB image."""

from __future__ import annotations

import argparse
import hashlib
import re
import shutil
import struct
import subprocess
import sys
import tempfile
import zipfile
import zlib
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))
from stock_update import BLOCK_SIZE, SIGNATURE_ENTRIES, decompress_brotli, new_transfer_list
from ota_policy import BLOCKS, FIXED, METADATA, SCRIPT, control_files, fixed_files

ITEM_SIZE = 576
TABLE_OFFSET = 64
SPARSE_MAGIC = b"\x3a\xff\x26\xed"
PARTITIONS = {2: '_aml_dtb', 5: 'boot', 7: 'bootloader', 9: 'cache', 11: 'logo',
              14: 'odm', 17: 'product', 19: 'recovery', 21: 'system', 23: 'vendor', 25: 'dtbo'}


def copy_item(handle, record, dest=None):
    handle.seek(record['offset'])
    remaining = record['size']
    digest = hashlib.sha1()
    while remaining:
        chunk = handle.read(min(remaining, 4 * 1024 * 1024))
        if not chunk:
            raise ValueError(f"truncated item {record['id']}")
        if dest is not None:
            dest.write(chunk)
        digest.update(chunk)
        remaining -= len(chunk)
    return digest.hexdigest()


def sha256_file(path: Path) -> str:
    digest = hashlib.sha256()
    with path.open("rb") as handle:
        for chunk in iter(lambda: handle.read(4 * 1024 * 1024), b""):
            digest.update(chunk)
    return digest.hexdigest()


def decompressed_hash_with_cli(path: Path):
    cli = shutil.which("brotli")
    if not cli:
        with tempfile.TemporaryDirectory(prefix="e900-verify-dec-") as td:
            decoded = Path(td) / "decoded.bin"
            decompress_brotli(path, decoded)
            return decoded.stat().st_size, sha256_file(decoded)
    proc = subprocess.Popen(
        [cli, "-d", "-c", str(path)],
        stdout=subprocess.PIPE,
        stderr=subprocess.PIPE,
    )
    digest = hashlib.sha256()
    size = 0
    assert proc.stdout is not None
    for chunk in iter(lambda: proc.stdout.read(4 * 1024 * 1024), b""):
        digest.update(chunk)
        size += len(chunk)
    stderr = proc.stderr.read() if proc.stderr else b""
    if proc.wait() != 0:
        raise ValueError(f"brotli decompression failed: {stderr.decode(errors='replace')[-500:]}")
    return size, digest.hexdigest()


def check_ota_entries(archive: zipfile.ZipFile, allow_unsigned: bool):
    """Reject unsafe or ambiguous entries before decompressing any ZIP member."""
    expected = set(FIXED) | {METADATA, SCRIPT}
    if not allow_unsigned:
        expected.update(SIGNATURE_ENTRIES)
    for part in BLOCKS:
        expected.update(part + suffix for suffix in ('.transfer.list', '.new.dat.br', '.patch.dat'))
    names = set(archive.namelist())
    if len(names) != len(archive.infolist()) or names != expected:
        raise ValueError(f'duplicate or unexpected OTA entries: {names ^ expected}')
    for info in archive.infolist():
        name = info.filename
        # ZipInfo may normalize a NUL suffix or platform separator. Recovery
        # and the Android preflight must see exactly the same entry names.
        if info.orig_filename != name or info.flag_bits & 1:
            raise ValueError(f'invalid OTA entry: {name}')
        if name.endswith('.new.dat.br'):
            part = name.split('.')[0]
            if info.compress_type != zipfile.ZIP_STORED or info.compress_size != info.file_size:
                raise ValueError(f'compressed zip entry for {part} brotli payload')
            if not 0 < info.file_size <= BLOCKS[part] * BLOCK_SIZE + (1 << 20):
                raise ValueError(f'invalid {part} brotli payload size')
        elif info.compress_type not in (zipfile.ZIP_STORED, zipfile.ZIP_DEFLATED):
            raise ValueError(f'unsupported ZIP compression: {name}')
        elif info.file_size > (2 << 20 if name in FIXED else 64 << 10):
            raise ValueError(f'oversized OTA entry: {name}')


def verify_ota(ota: Path, system_raw: Path, vendor_raw: Path, allow_unsigned: bool = False, build=None) -> None:
    print(f"verifying OTA {ota} ...")
    with zipfile.ZipFile(ota) as archive:
        check_ota_entries(archive, allow_unsigned)
        # Reading every entry to EOF checks CRCs. Whole-file authentication
        # remains a separate mandatory CI step in verify_ota_signature.py.
        if not allow_unsigned:
            for name in SIGNATURE_ENTRIES:
                if not archive.read(name):
                    raise ValueError(f'empty signature entry: {name}')
        fixed_files(archive)
        if build is None:
            match = re.search(rb'(?m)^suite-build=([1-9][0-9]{1,9})$', archive.read(METADATA))
            if not match:
                raise ValueError('not a keep-data package')
            build = int(match[1])
        controls = control_files(build, system_raw, vendor_raw)
        for part, blocks in BLOCKS.items():
            controls[part + '.transfer.list'] = new_transfer_list(blocks).encode('ascii')
            controls[part + '.patch.dat'] = b''
        for name, data in controls.items():
            if archive.getinfo(name).file_size != len(data) or archive.read(name) != data:
                raise ValueError(f'keep-data policy mismatch: {name}')

        for part, raw_path in (("system", system_raw), ("vendor", vendor_raw)):
            raw_size = raw_path.stat().st_size
            with tempfile.TemporaryDirectory(prefix=f"e900-verify-{part}-") as td:
                br_path = Path(td) / f"{part}.new.dat.br"
                with archive.open(f"{part}.new.dat.br") as src, br_path.open("wb") as dst:
                    shutil.copyfileobj(src, dst, length=4 * 1024 * 1024)
                print(f"  decompressing and hashing {part}.new.dat.br ...")
                actual_size, actual_hash = decompressed_hash_with_cli(br_path)
            expected_hash = sha256_file(raw_path)
            if actual_size != raw_size or actual_hash != expected_hash:
                raise ValueError(
                    f"{part}.new.dat.br contents differ from {raw_path} "
                    f"({actual_size} vs {raw_size} bytes)"
                )
    print("  OTA structure and block payloads: OK")


def verify_usb(image: Path, stock: Path, system_raw: Path, vendor_raw: Path) -> None:
    print(f"verifying USB image {image} ...")
    total_size = image.stat().st_size
    with image.open("rb") as handle:
        header = handle.read(64)
        crc_stored, version, magic, image_size, item_align, count = struct.unpack(
            "<IIIQII", header[:28]
        )
        if (version, magic, item_align, count) != (2, 0x27B51956, 4, 27):
            raise ValueError("unexpected AML image header")
        if image_size != total_size:
            raise ValueError(f"header size {image_size} != file size {total_size}")
        handle.seek(4)
        crc = 0
        for chunk in iter(lambda: handle.read(8 * 1024 * 1024), b""):
            crc = zlib.crc32(chunk, crc)
        if (crc ^ 0xFFFFFFFF) != crc_stored:
            raise ValueError("AML header CRC mismatch")
        handle.seek(TABLE_OFFSET)
        table = handle.read(count * ITEM_SIZE)
        records = []
        end = TABLE_OFFSET + len(table)
        expected = {0: ('USB', 'DDR'), 1: ('USB', 'UBOOT'), 4: ('UBOOT', 'aml_sdc_burn'),
                    13: ('dtb', 'meson1'), 16: ('conf', 'platform')}
        for index, name in PARTITIONS.items():
            expected[index] = ('PARTITION', name)
            expected[index + 1] = ('VERIFY', name)
        for index in range(count):
            record = table[index * ITEM_SIZE : (index + 1) * ITEM_SIZE]
            item_id, file_type, curoffset, offset, size = struct.unpack_from("<IIQQQ", record, 0)
            main = record[32:288].split(b"\0", 1)[0].decode("ascii", "replace")
            sub = record[288:544].split(b"\0", 1)[0].decode("ascii", "replace")
            if item_id != index:
                raise ValueError(f"item id {item_id} at position {index}")
            if expected[index] != (main, sub) or curoffset != 0:
                raise ValueError(f'unexpected item metadata at {index}')
            if struct.unpack_from('<IHH', record, 544) != (int(index in PARTITIONS), int(index == 13), 2 if index == 13 else 0):
                raise ValueError(f'wrong verify/backup fields on {sub}')
            if not size or offset + size > total_size or offset < TABLE_OFFSET + len(table):
                raise ValueError(f"item {index} has out-of-range offset/size")
            if index != 13:
                if offset != (end + 3) & ~3:
                    raise ValueError(f'unexpected item alignment or overlap at {index}')
                end = offset + size
            records.append(
                {
                    "id": index,
                    "type": file_type,
                    "offset": offset,
                    "size": size,
                    "main": main,
                    "sub": sub,
                    "verify": struct.unpack_from("<I", record, 544)[0],
                    "backup": struct.unpack_from("<H", record, 548)[0],
                    "backup_id": struct.unpack_from("<H", record, 550)[0],
                }
            )
        if end != total_size or any(records[13][k] != records[2][k] for k in ('offset', 'size', 'type')):
            raise ValueError('bad image end or DTB alias')
        template = Path(__file__).resolve().parents[1] / 'usb-base'
        sources = {i: template / f'item{i:02d}.bin' for i in (0, 1, 4, 16)}
        sources.update({2: stock / 'dt.img', 5: stock / 'boot.img', 7: stock / 'bootloader.img',
                        11: stock / 'logo.img', 19: stock / 'recovery.img', 25: stock / 'dtbo.img'})
        raws = {9: stock / 'cache.raw', 14: stock / 'odm.raw', 17: stock / 'product.raw',
                21: system_raw, 23: vendor_raw}
        if raws[9].stat().st_size != 1 << 30:
            raise ValueError('expected a fresh 1 GiB cache image')
        for index, record in enumerate(records):
            handle.seek(record['offset'])
            sparse = index in raws
            if record['type'] != (254 if sparse else 0) or sparse and handle.read(4) != SPARSE_MAGIC:
                raise ValueError(f'bad payload type at {index}')
            if index in sources:
                handle.seek(record['offset'])
                if handle.read(record['size']) != sources[index].read_bytes():
                    raise ValueError(f'wrong payload source for {index}')
            if index not in PARTITIONS:
                continue
            if index in raws:
                with tempfile.TemporaryDirectory(prefix='e900-usb-') as td:
                    packed, raw = Path(td) / 'item.sparse', Path(td) / 'item.raw'
                    with packed.open('wb') as output:
                        sha1 = copy_item(handle, record, output)
                    subprocess.run(['simg2img', packed.name, raw.name], cwd=td, check=True)
                    if raw.stat().st_size != raws[index].stat().st_size or sha256_file(raw) != sha256_file(raws[index]):
                        raise ValueError(f'USB raw partition mismatch: {record["sub"]}')
                    print(f'  USB expanded {record["sub"]} == {raws[index]}')
            else:
                sha1 = copy_item(handle, record)
            verify = records[index + 1]
            handle.seek(verify['offset'])
            if verify['size'] != 48 or handle.read(48) != f'sha1sum {sha1}'.encode('ascii'):
                raise ValueError(f'verify digest mismatch for item {index}')
    print("  AML header CRC, table, verification hashes and source bytes: OK")
    for record in records:
        print(
            f"  {record['id']:2d} {record['main']:<10} {record['sub']:<18} "
            f"type={record['type']:3d} size={record['size']}"
        )


def main(argv=None) -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--ota", type=Path, required=True)
    parser.add_argument("--usb", type=Path, required=True)
    parser.add_argument("--system-raw", type=Path, required=True)
    parser.add_argument("--vendor-raw", type=Path, required=True)
    parser.add_argument("--allow-unsigned", action="store_true")
    parser.add_argument('--build', type=int, required=True)
    args = parser.parse_args(argv)
    verify_ota(args.ota, args.system_raw, args.vendor_raw, args.allow_unsigned, args.build)
    verify_usb(args.usb, args.system_raw.parent, args.system_raw, args.vendor_raw)
    return 0


if __name__ == "__main__":
    try:
        sys.exit(main())
    except Exception as exc:
        print(f"ERROR: {exc}", file=sys.stderr)
        raise
