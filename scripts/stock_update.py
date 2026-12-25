#!/usr/bin/env python3
"""Reconstruct and repack the official E900V22F block-based OTA.

Only the Python standard library plus the ``brotli`` command is required.
The transfer lists in the stock package are Android blockimg version 4 files.
"""

from __future__ import annotations

import argparse
import os
import shutil
import struct
import subprocess
import sys
import tempfile
import zipfile
from pathlib import Path


BLOCK_SIZE = 4096
PART_NAMES = ("system", "vendor", "odm", "product")
SIGNATURE_ENTRIES = {
    "META-INF/MANIFEST.MF",
    "META-INF/CERT.SF",
    "META-INF/CERT.RSA",
}


def parse_transfer(text: str):
    """Return (version, total_blocks, commands) for blockimg v4."""
    lines = [line.strip() for line in text.splitlines() if line.strip()]
    if len(lines) < 4:
        raise ValueError("transfer list has fewer than four header lines")
    version, total_blocks, stash_entries, stash_blocks = map(int, lines[:4])
    if version not in (1, 2, 3, 4):
        raise ValueError(f"unsupported blockimg transfer version: {version}")
    if total_blocks < 0 or stash_entries < 0 or stash_blocks < 0:
        raise ValueError("negative transfer-list header value")

    commands = []
    for line in lines[4:]:
        fields = line.split()
        if len(fields) != 2:
            raise ValueError(f"malformed transfer command: {line!r}")
        op, encoded = fields
        if op not in ("erase", "new", "zero"):
            raise ValueError(f"unsupported transfer command: {op!r}")
        values = [int(v) for v in encoded.split(",")]
        count = values[0]
        if count % 2 or len(values) != count + 1:
            raise ValueError(f"malformed rangeset in {line[:100]!r}")
        ranges = []
        for index in range(1, len(values), 2):
            start, end = values[index], values[index + 1]
            if start < 0 or end <= start:
                raise ValueError(f"invalid range {start}..{end} in {line[:100]!r}")
            ranges.append((start, end))
        commands.append((op, ranges))
    return version, total_blocks, (stash_entries, stash_blocks), commands


def decompress_brotli(compressed: Path, destination: Path) -> None:
    """Decompress a brotli file, streaming either through CLI or module."""
    cli = shutil.which("brotli")
    if cli:
        with compressed.open("rb") as src, destination.open("wb") as dst:
            subprocess.run([cli, "-d", "-c"], stdin=src, stdout=dst, check=True)
        return
    try:
        import brotli  # type: ignore
    except ImportError as exc:
        raise RuntimeError("brotli CLI or Python module is required") from exc
    decompressor = brotli.Decompressor()
    with compressed.open("rb") as src, destination.open("wb") as dst:
        while True:
            chunk = src.read(4 * 1024 * 1024)
            if not chunk:
                break
            dst.write(decompressor.process(chunk))


def compress_brotli(source: Path, destination: Path) -> None:
    """Compress source to destination, streaming either through CLI or module."""
    cli = shutil.which("brotli")
    if cli:
        subprocess.run(
            [cli, "-f", "-q", "5", "-o", str(destination), str(source)],
            check=True,
        )
        return
    try:
        import brotli  # type: ignore
    except ImportError as exc:
        raise RuntimeError("brotli CLI or Python module is required") from exc
    compressor = brotli.Compressor(quality=5)
    with source.open("rb") as src, destination.open("wb") as dst:
        while True:
            chunk = src.read(4 * 1024 * 1024)
            if not chunk:
                break
            dst.write(compressor.process(chunk))
        dst.write(compressor.finish())


def restore_partition(
    transfer_text: str,
    brotli_file: Path,
    output: Path,
) -> dict:
    """Apply a blockimg v4 transfer list to a freshly created raw image."""
    version, total_blocks, stash, commands = parse_transfer(transfer_text)
    if version != 4:
        raise ValueError(f"expected transfer version 4, got {version}")

    new_blocks = sum(
        end - start for op, ranges in commands if op == "new" for start, end in ranges
    )
    zero_blocks = sum(
        end - start for op, ranges in commands if op == "zero" for start, end in ranges
    )
    if new_blocks + zero_blocks != total_blocks:
        raise ValueError(
            "transfer list declares "
            f"{total_blocks} blocks but has {new_blocks} new and {zero_blocks} zero"
        )
    max_end = max(
        (end for _, ranges in commands for _, end in ranges),
        default=0,
    )
    if max_end == 0:
        raise ValueError("transfer list contains no block ranges")

    output.parent.mkdir(parents=True, exist_ok=True)
    fd, temp_name = tempfile.mkstemp(prefix=".new.dat.", dir=str(output.parent))
    os.close(fd)
    temp_new = Path(temp_name)
    try:
        decompress_brotli(brotli_file, temp_new)
        actual_size = temp_new.stat().st_size
        expected_size = new_blocks * BLOCK_SIZE
        if actual_size != expected_size:
            raise ValueError(
                f"{brotli_file.name}: decompressed {actual_size} bytes, "
                f"expected {expected_size} for {new_blocks} new blocks"
            )

        written_blocks = 0
        temp_output = output.with_name(output.name + ".restoring")
        with temp_new.open("rb") as new_data, temp_output.open("wb") as raw:
            raw.truncate(max_end * BLOCK_SIZE)
            zero_chunk = bytes(1024 * 1024)
            for op, ranges in commands:
                for start, end in ranges:
                    byte_offset = start * BLOCK_SIZE
                    byte_count = (end - start) * BLOCK_SIZE
                    raw.seek(byte_offset)
                    if op == "new":
                        remaining = byte_count
                        while remaining:
                            chunk = new_data.read(min(remaining, 8 * 1024 * 1024))
                            if not chunk:
                                raise ValueError("new.dat ended while applying transfer list")
                            raw.write(chunk)
                            remaining -= len(chunk)
                    elif op == "zero" or op == "erase":
                        remaining = byte_count
                        while remaining:
                            piece = min(remaining, len(zero_chunk))
                            raw.write(zero_chunk[:piece])
                            remaining -= piece
                    if op in ("new", "zero"):
                        written_blocks += end - start
            raw.flush()
            os.fsync(raw.fileno())
        if written_blocks != total_blocks:
            raise ValueError(
                f"wrote {written_blocks} new/zero blocks, expected {total_blocks}"
            )
        temp_output.replace(output)
        return {
            "max_end": max_end,
            "total_blocks": total_blocks,
            "new_blocks": new_blocks,
            "zero_blocks": zero_blocks,
            "stash": stash,
        }
    finally:
        temp_new.unlink(missing_ok=True)


def unpack_zip(zip_path: Path, destination: Path) -> None:
    """Extract everything and reconstruct the four raw partition images."""
    destination.mkdir(parents=True, exist_ok=True)
    with zipfile.ZipFile(zip_path) as archive:
        bad = archive.testzip()
        if bad:
            raise ValueError(f"CRC failure in stock OTA member: {bad}")
        archive.extractall(destination)
    print(f"extracted stock OTA to {destination}")

    for part in PART_NAMES:
        transfer_file = destination / f"{part}.transfer.list"
        br_file = destination / f"{part}.new.dat.br"
        if not transfer_file.is_file() or not br_file.is_file():
            raise FileNotFoundError(f"missing blockimg inputs for {part}")
        stats = restore_partition(
            transfer_file.read_text(),
            br_file,
            destination / f"{part}.raw",
        )
        print(f"restored {part}.raw: {stats}")


def new_transfer_list(blocks: int) -> str:
    return f"4\n{blocks}\n0\n0\nnew 2,0,{blocks}\n"


def make_zipinfo(name: str, source: zipfile.ZipInfo, compression: int) -> zipfile.ZipInfo:
    info = zipfile.ZipInfo(name, date_time=source.date_time)
    info.compress_type = compression
    info.external_attr = source.external_attr
    info.internal_attr = source.internal_attr
    info.create_system = source.create_system
    return info


def pack_ota(
    stock_dir: Path,
    original_zip: Path,
    system_raw: Path,
    vendor_raw: Path,
    output: Path,
    work: Path,
) -> None:
    """Replace system/vendor blockimg data and strip two missing-file calls."""
    output.parent.mkdir(parents=True, exist_ok=True)
    work.mkdir(parents=True, exist_ok=True)

    staged: dict[str, Path] = {}
    for part, raw in (("system", system_raw), ("vendor", vendor_raw)):
        raw = raw.resolve()
        size = raw.stat().st_size
        if size == 0 or size % BLOCK_SIZE:
            raise ValueError(f"{raw} is not a non-empty multiple of {BLOCK_SIZE}")
        blocks = size // BLOCK_SIZE
        transfer_path = work / f"{part}.transfer.list"
        transfer_path.write_text(new_transfer_list(blocks), encoding="ascii")
        br_path = work / f"{part}.new.dat.br"
        print(f"brotli-compressing {part}.raw ({size} bytes, {blocks} blocks) ...")
        compress_brotli(raw, br_path)
        staged[f"{part}.transfer.list"] = transfer_path
        staged[f"{part}.new.dat.br"] = br_path

    updater_source = stock_dir / "META-INF/com/google/android/updater-script"
    updater = updater_source.read_text()
    # The stock package references both of these files, but does not ship them.
    # The matching partitions keep their existing contents if these calls are
    # omitted, which lets the rest of the official update run to completion.
    for missing in ("dtbo.img", "vbmeta.img"):
        partition = missing[:-4]
        updater = updater.replace(f'ui_print("update {missing}...");\n', "")
        updater = updater.replace(
            f'package_extract_file("{missing}", "/dev/block/{partition}");\n', ""
        )
        if missing in updater:
            raise ValueError(f"could not remove missing-file reference to {missing}")
    updater_path = work / "updater-script"
    updater_path.write_text(updater, encoding="utf-8")
    staged["META-INF/com/google/android/updater-script"] = updater_path

    if not original_zip.is_file():
        raise FileNotFoundError(f"stock OTA zip not found: {original_zip}")

    temp_output = output.with_name(output.name + ".assembling")
    with zipfile.ZipFile(original_zip) as src, zipfile.ZipFile(
        temp_output, "w", compression=zipfile.ZIP_DEFLATED, allowZip64=True
    ) as dst:
        dst.comment = src.comment
        for source_info in src.infolist():
            name = source_info.filename
            if name in SIGNATURE_ENTRIES:
                continue
            if name in staged:
                replacement = staged[name]
                compression = zipfile.ZIP_STORED if name.endswith(".br") else zipfile.ZIP_DEFLATED
                info = make_zipinfo(name, source_info, compression)
                with replacement.open("rb") as inp, dst.open(info, "w") as out:
                    shutil.copyfileobj(inp, out, length=4 * 1024 * 1024)
            else:
                info = make_zipinfo(name, source_info, source_info.compress_type)
                data = src.read(name)
                dst.writestr(info, data)
    temp_output.replace(output)
    print(f"wrote unsigned OTA: {output} ({output.stat().st_size} bytes)")


def main(argv=None) -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    sub = parser.add_subparsers(dest="command", required=True)

    unpack = sub.add_parser("unpack", help="extract stock OTA and rebuild raw partitions")
    unpack.add_argument("--zip", type=Path, required=True)
    unpack.add_argument("--out", type=Path, required=True)

    pack = sub.add_parser("pack-ota", help="write a replacement unsigned block OTA zip")
    pack.add_argument("--stock-dir", type=Path, required=True)
    pack.add_argument("--original-zip", type=Path, required=True)
    pack.add_argument("--system", type=Path, required=True)
    pack.add_argument("--vendor", type=Path, required=True)
    pack.add_argument("--out", type=Path, required=True)
    pack.add_argument("--work", type=Path, required=True)

    args = parser.parse_args(argv)
    if args.command == "unpack":
        unpack_zip(args.zip, args.out)
    elif args.command == "pack-ota":
        pack_ota(
            args.stock_dir,
            args.original_zip,
            args.system,
            args.vendor,
            args.out,
            args.work,
        )
    return 0


if __name__ == "__main__":
    try:
        sys.exit(main())
    except Exception as exc:
        print(f"ERROR: {exc}", file=sys.stderr)
        raise
