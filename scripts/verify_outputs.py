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
from stock_update import BLOCK_SIZE, decompress_brotli

ITEM_SIZE = 576
TABLE_OFFSET = 64
DATA_OFFSET = 0x3880
SPARSE_MAGIC = b"\x3a\xff\x26\xed"


def sha1_of(data: bytes) -> str:
    return hashlib.sha1(data).hexdigest()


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


def verify_ota(ota: Path, system_raw: Path, vendor_raw: Path, allow_unsigned: bool = False) -> None:
    print(f"verifying OTA {ota} ...")
    with zipfile.ZipFile(ota) as archive:
        bad = archive.testzip()
        if bad:
            raise ValueError(f"zip CRC failure: {bad}")
        names = set(archive.namelist())
        required_entries = [
            "META-INF/com/google/android/updater-script",
            "system.transfer.list",
            "system.new.dat.br",
            "vendor.transfer.list",
            "vendor.new.dat.br",
        ]
        if not allow_unsigned:
            required_entries.extend(
                ["META-INF/MANIFEST.MF", "META-INF/CERT.SF", "META-INF/CERT.RSA"]
            )
        for required in required_entries:
            if required not in names:
                raise ValueError(f"OTA is missing {required}")
        script = archive.read("META-INF/com/google/android/updater-script").decode("utf-8")
        referenced = sorted(set(re.findall(r'package_extract_file\("([^"\n]+)"', script)))
        # The ctc branch is guarded by package_file_exist() and is optional.
        missing = [name for name in referenced if name not in names and not name.startswith("ctc.")]
        if missing:
            raise ValueError(f"updater-script references files absent from zip: {missing}")
        if 'dtbo.img' in script or 'vbmeta.img' in script:
            raise ValueError("the two missing stock files are still referenced")

        for part, raw_path in (("system", system_raw), ("vendor", vendor_raw)):
            raw_size = raw_path.stat().st_size
            expected_blocks = raw_size // BLOCK_SIZE
            transfer = archive.read(f"{part}.transfer.list").decode("ascii").splitlines()
            if transfer != ["4", str(expected_blocks), "0", "0", f"new 2,0,{expected_blocks}"]:
                raise ValueError(f"unexpected generated transfer list for {part}")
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


def verify_usb(image: Path) -> None:
    print(f"verifying USB image {image} ...")
    total_size = image.stat().st_size
    with image.open("rb") as handle:
        header = handle.read(64)
        crc_stored, version, magic, image_size, item_align, count = struct.unpack(
            "<IIIQII", header[:28]
        )
        if (version, magic, item_align, count) != (2, 0x27B51956, 4, 25):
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
        for index in range(count):
            record = table[index * ITEM_SIZE : (index + 1) * ITEM_SIZE]
            item_id, file_type, curoffset, offset, size = struct.unpack_from("<IIQQQ", record, 0)
            main = record[32:288].split(b"\0", 1)[0].decode("ascii", "replace")
            sub = record[288:544].split(b"\0", 1)[0].decode("ascii", "replace")
            if item_id != index:
                raise ValueError(f"item id {item_id} at position {index}")
            if offset + size > total_size or offset < DATA_OFFSET:
                raise ValueError(f"item {index} has out-of-range offset/size")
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
        for record in records:
            handle.seek(record["offset"])
            data = handle.read(record["size"])
            if len(data) != record["size"]:
                raise ValueError(f"truncated data for item {record['id']}")
            # Verify blobs are validated against their target below.
            if record["type"] == 254 and not data.startswith(SPARSE_MAGIC):
                raise ValueError(f"item {record['id']} declared sparse without sparse magic")

        for record in records:
            if record["main"] != "VERIFY":
                continue
            if record["size"] != 48:
                raise ValueError("verify item is not 48 bytes")
            target = records[record["id"] - 1]
            handle.seek(target["offset"])
            target_data = handle.read(target["size"])
            expected = f"sha1sum {sha1_of(target_data)}".encode("ascii")
            handle.seek(record["offset"])
            actual = handle.read(48)
            if actual != expected:
                raise ValueError(f"verify digest mismatch for item {record['id'] - 1}")

        for record in records:
            if record["backup"]:
                source = records[record["backup_id"]]
                if record["offset"] != source["offset"] or record["size"] != source["size"]:
                    raise ValueError(f"backup item {record['id']} does not share its source data")
    print("  AML header CRC, table, verification hashes: OK")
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
    args = parser.parse_args(argv)
    verify_ota(args.ota, args.system_raw, args.vendor_raw, args.allow_unsigned)
    verify_usb(args.usb)
    return 0


if __name__ == "__main__":
    try:
        sys.exit(main())
    except Exception as exc:
        print(f"ERROR: {exc}", file=sys.stderr)
        raise
