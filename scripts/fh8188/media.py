"""Read, rebuild and independently check the pinned 34-item Amlogic 8188 USB image."""
from dataclasses import dataclass
import hashlib
from pathlib import Path
import struct
import zlib

from .panel import require

BASE_SHA256 = '83b5fbcb2cd1a3899912e0e8ee0f2f70bd4d7aed73bc36bdc1d235070008466d'
HEADER, ITEM, COUNT = 64, 576, 34
BUFFER = 4 * 1024 * 1024
MAGIC = 0x27B51956
RAW, SKIP, BLOCK = 0xCAC1, 0xCAC3, 4096
SPARSE = 0xED26FF3A
DT, RECOVERY, SYSTEM, VENDOR, ALIAS = 4, 26, 28, 32, 20
CHANGED = {DT, RECOVERY, SYSTEM, VENDOR}


def transfer(src, count, write):
    while count:
        data = src.read(min(count, BUFFER))
        require(data, 'unexpected end of payload')
        write(data)
        count -= len(data)


def sha256(path):
    with path.open('rb') as src:
        return hashlib.file_digest(src, 'sha256').hexdigest()


def crc(path):
    value = 0
    with path.open('rb') as src:
        src.seek(4)
        for chunk in iter(lambda: src.read(BUFFER), b''):
            value = zlib.crc32(chunk, value)
    return value ^ 0xffffffff


@dataclass
class Item:
    index: int
    record: bytes
    offset: int
    size: int
    kind: int
    name: str
    sub: str

    @classmethod
    def read(cls, fd, pos):
        buf = fd.read(ITEM)
        index, kind, cursor, offset, size = struct.unpack_from('<IIQQQ', buf)
        require(index == pos and cursor == 0, 'invalid item index')
        return cls(index, buf, offset, size, kind, buf[32:288].split(b'\0')[0].decode(),
                   buf[288:544].split(b'\0')[0].decode())

    def move(self, offset, size):
        out = bytearray(self.record)
        struct.pack_into('<QQ', out, 16, offset, size)
        return out

    def digest(self, fd, algorithm='sha256'):
        fd.seek(self.offset)
        h = hashlib.new(algorithm)
        transfer(fd, self.size, h.update)
        return h.hexdigest()

    def bytes(self, fd):
        fd.seek(self.offset)
        buf = fd.read(self.size)
        require(len(buf) == self.size, 'incomplete item')
        return buf


def inspect(path):
    with path.open('rb') as fd:
        header = fd.read(HEADER)
        saved, version, magic, length, align, count = struct.unpack_from('<IIIQII', header)
        require((version, magic, align, count) == (2, MAGIC, 4, COUNT), 'not a 34-item 8188 USB image')
        require(length == path.stat().st_size and saved == crc(path), 'bad image length or CRC')
        items = [Item.read(fd, i) for i in range(COUNT)]
        end = HEADER + ITEM * count
        for i, item in enumerate(items):
            if i == ALIAS:
                require(struct.unpack_from('<HH', item.record, 548) == (1, DT) and
                        (item.offset, item.size) == (items[DT].offset, items[DT].size), 'broken DT alias')
                continue
            if item.name == 'VERIFY':
                parent = items[i - 1]
                require(parent.name == 'PARTITION' and parent.sub == item.sub and item.offset == end,
                        f'misplaced VERIFY {item.sub}')
                want = ('sha1sum ' + parent.digest(fd, 'sha1')).encode()
                require(item.bytes(fd) == want, f'bad VERIFY {item.sub}')
            else:
                require(item.offset == (end + 3) & ~3, f'bad item alignment {i}')
            end = item.offset + item.size
        require(end == length, 'trailing data')
        require([items[i].sub for i in (DT, RECOVERY, SYSTEM, VENDOR)] ==
                ['_aml_dtb', 'recovery', 'system', 'vendor'], 'unexpected partition map')
        return header, items


def unpack_sparse(src, length, write):
    """Consume one sparse payload, checking its declared extents and complete byte count."""
    end = src.tell() + length
    header = struct.unpack('<IHHHHIIII', src.read(28))
    require(header[:6] == (SPARSE, 1, 0, 28, 12, BLOCK), 'unknown sparse format')
    total, chunks, checksum = header[6:]
    require(0 < total <= (1 << 20) and chunks <= total and checksum == 0, 'invalid sparse bounds')
    zero = bytes(BUFFER)
    blocks = 0
    for _ in range(chunks):
        kind, _, count, size = struct.unpack('<HHII', src.read(12))
        blocks += count
        require(count > 0 and blocks <= total and src.tell() + size - 12 <= end, 'sparse extent out of bounds')
        if kind == RAW and size == 12 + count * BLOCK:
            transfer(src, count*BLOCK, write)
        elif kind == SKIP and size == 12:
            amount = count * BLOCK
            while amount:
                take = min(amount, len(zero))
                write(zero[:take])
                amount -= take
        else:
            raise ValueError('invalid or unsupported sparse chunk')
    require(blocks == total and src.tell() == end, 'sparse length mismatch')
    return total * BLOCK


def encode(raw, dest):
    """Preserve the source dialect (RAW + DONT_CARE). Bound each output buffer at 8 MiB."""
    require(raw.stat().st_size % BLOCK == 0, 'unaligned raw image')
    total = raw.stat().st_size // BLOCK
    zero = bytes(BLOCK)
    chunks = 0
    with raw.open('rb') as src, dest.open('wb') as out:
        out.write(bytes(28))
        for data in iter(lambda: src.read(8 * 1024 * 1024), b''):
            start = 0
            while start < len(data):
                skip = data[start:start+BLOCK] == zero
                end = start + BLOCK
                while end < len(data) and (data[end:end+BLOCK] == zero) == skip:
                    end += BLOCK
                out.write(struct.pack('<HHII', SKIP if skip else RAW, 0, (end-start)//BLOCK, 12 if skip else 12+end-start))
                if not skip:
                    out.write(data[start:end])
                chunks += 1
                start = end
        out.seek(0)
        out.write(struct.pack('<IHHHHIIII', SPARSE, 1, 0, 28, 12, BLOCK, total, chunks, 0))


def extract(base, work):
    require(sha256(base) == BASE_SHA256, 'base digest mismatch, refusing to modify a different image')
    header, items = inspect(base)
    with base.open('rb') as src:
        for i in (SYSTEM, VENDOR):
            item = items[i]
            src.seek(item.offset)
            with (work / (item.sub + '.raw')).open('wb') as out:
                unpack_sparse(src, item.size, out.write)
        original_dt = items[DT].bytes(src)
    return header, items, original_dt


def pack(base, out, header, items, parts):
    require(set(parts) == CHANGED, 'unexpected replacement partitions')
    records = []
    sums = {}
    with base.open('rb') as src, out.open('wb') as dst:
        dst.write(header)
        dst.seek(HEADER + COUNT * ITEM)
        for item in items:
            i = item.index
            if i == ALIAS:
                records.append(item.move(*struct.unpack_from('<QQ', records[DT], 16)))
                continue
            if item.name != 'VERIFY':
                dst.write(b'\0' * (-dst.tell() % 4))
            start = dst.tell()
            if i in parts:
                with parts[i].open('rb') as payload:
                    sums[i] = hashlib.file_digest(payload, 'sha1').hexdigest()
                    payload.seek(0)
                    transfer(payload, parts[i].stat().st_size, dst.write)
            elif item.name == 'VERIFY' and i-1 in sums:
                dst.write(('sha1sum ' + sums[i-1]).encode())
            else:
                src.seek(item.offset)
                transfer(src, item.size, dst.write)
            records.append(item.move(start, dst.tell()-start))
        length = dst.tell()
        dst.seek(12)
        dst.write(struct.pack('<Q', length))
        dst.seek(HEADER)
        dst.writelines(records)
    checksum = crc(out)
    with out.open('r+b') as dst:
        dst.write(struct.pack('<I', checksum))


def verify(base, out, items, parts, work):
    header, final = inspect(out)
    with base.open('rb') as src, out.open('rb') as dst:
        for old, cur in zip(items, final):
            i = cur.index
            require(old.move(cur.offset, cur.size) == cur.record, f'metadata changed {i}')
            if i in parts:
                require(cur.digest(dst) == sha256(parts[i]), f'wrong payload {i}')
            elif i != ALIAS and i-1 not in CHANGED:
                require(cur.digest(dst) == old.digest(src), f'changed source item {i}')
            if i in (SYSTEM, VENDOR):
                raw = work / (cur.sub + '.raw')
                dst.seek(cur.offset)
                result = hashlib.sha256()
                size = unpack_sparse(dst, cur.size, result.update)
                require(result.hexdigest() == sha256(raw) and size == raw.stat().st_size, f'bad sparse round trip {i}')
                src.seek(old.offset + 16)
                require(size == struct.unpack('<I', src.read(4))[0] * BLOCK, f'partition size changed {i}')
    return {'crc32': '%08x' % struct.unpack_from('<I', header)[0], 'items': COUNT,
            'verified_partitions': sum(item.name == 'VERIFY' for item in final),
            'size': out.stat().st_size, 'sha256': sha256(out)}
