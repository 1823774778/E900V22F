"""Offline recovery-only experiment. No device access, installer, signing or release."""
import gzip
import json
from pathlib import Path
import struct

from fh8188 import media, panel, recovery as rec
from fh8188.panel import require

BASE = Path('work/27.img')
STOCK = Path('work/base.img')
DONOR = Path('work/skyworth.img')
RELEASE = '538d431af94e605e365ef7afb4ab8bcbcf1b7b9bec5693df875dec77f72e462c'
SKY = '0df78e947996e84736bb3e4f75b2947c2a56258b25c7a22ca6422940949e74d0'
CAP = 24 << 20


def inspect(data):
    require(data[:8] == b'ANDROID!' and len(data) <= CAP, 'not Android recovery')
    k, _, r, _, s, _, _, p, v = struct.unpack_from('<9I', data, 8)
    require(p == 2048 and v == 1 and k and r, 'unexpected header')
    start = p + rec.align(k)
    end = start + rec.align(r) + rec.align(s)
    require(end <= len(data), 'truncated payload')
    dt_size, dt_pos, hdr = struct.unpack_from('<IQI', data, 1632)
    files = rec.cpio(gzip.decompress(data[start:start+r]))
    props = files['prop.default'][1].splitlines()
    require(b'ro.product.device=p291_iptv' in props, 'unexpected device')
    binary = files['sbin/recovery'][1]
    table = [line.split()[:3] for line in files['etc/recovery.fstab'][1].decode().splitlines()
             if line.startswith('/dev/block/')]
    return dict(size=len(data), sha256=rec.sha(data), kernel=rec.sha(data[p:p+k]),
                second=rec.sha(data[start+rec.align(r):end][:s]), executable=rec.sha(binary),
                fstab=table, keys=rec.sha(files['res/keys'][1]), header=hdr,
                dtbo_size=dt_size, dtbo_offset=dt_pos, expected_offset=end,
                udisk=b'/udisk/factory_update_param.aml' in binary,
                fingerprint=next(line.decode() for line in props if line.startswith(b'ro.build.fingerprint=')))


def main():
    require(media.sha256(BASE) == RELEASE and media.sha256(STOCK) == media.BASE_SHA256, 'wrong input')
    head, items = media.inspect(BASE)
    _, original = media.inspect(STOCK)
    with STOCK.open('rb') as f:
        oem = original[media.RECOVERY].bytes(f)
    with BASE.open('rb') as f:
        current = items[media.RECOVERY].bytes(f)
        tree = panel.target(gzip.decompress(items[media.DT].bytes(f)))[2]
        require(items[8].digest(f) == rec.BOOT_SHA256, 'boot mismatch')
    require(len(current) == CAP and rec.sha(current) == rec.RELEASE_SHA256, 'unexpected installed Recovery')
    require(rec.sha(oem) == rec.OEM_RECOVERY, 'stock Recovery mismatch')
    sizes = {k.split('/')[-1]: int.from_bytes(v['size'], 'big') for k, v in tree.props.items()
             if k.startswith('/partitions/') and 'size' in v}
    require(sizes['recovery'] == CAP, 'partition geometry')
    raw = dict(release=current, original=oem)
    if DONOR.exists():
        require(DONOR.stat().st_size == 18739200 and media.sha256(DONOR) == SKY, 'wrong donor')
        raw['skyworth'] = DONOR.read_bytes()
    reports = {key: inspect(data) for key, data in raw.items()}
    for key, row in reports.items():
        missing = sorted({a.rsplit('/',1)[-1] for a,b,_ in row['fstab']
                          if b not in ('/sdcard','/udisk') and a.rsplit('/',1)[-1] not in sizes})
        row['absent_from_dt'] = missing
        print(f"::notice::{key}: size={row['size']} udisk={row['udisk']} header={row['header']} "
              f"dtbo={row['dtbo_size']}@{row['dtbo_offset']} expected={row['expected_offset']} "
              f"absent={missing} fingerprint={row['fingerprint']}")
    for field in ('kernel', 'second', 'executable', 'fstab'):
        require(reports['release'][field] == reports['original'][field], 'unexpected change: '+field)
    # Only a temporary control image is produced. A different key set must never be advertised
    # to the online updater as fh8188-v1. Do not distribute this control as a working ROM.
    name = 'skyworth' if DONOR.exists() else 'original'
    donor = raw[name]
    require(len(donor) <= CAP, 'oversize')
    buf = donor.ljust(CAP,b'\0')
    out = Path('work/control.img')
    offset = items[media.RECOVERY].offset
    check = items[media.RECOVERY+1]
    require(check.sub == 'recovery' and check.name == 'VERIFY' and check.size == 48, 'unknown table')
    import hashlib
    import shutil
    shutil.copyfile(BASE,out)
    with out.open('r+b') as f:
        f.seek(offset)
        f.write(buf)
        f.seek(check.offset)
        f.write(b'sha1sum '+hashlib.sha1(buf).hexdigest().encode())
    with out.open('r+b') as f:
        f.write(struct.pack('<I',media.crc(out)))
    after, final = media.inspect(out)
    require(head[4:] == after[4:], 'header changed')
    with BASE.open('rb') as a, out.open('rb') as b:
        for old,new in zip(items,final):
            require(old.record == new.record, 'table changed')
            if old.index == media.RECOVERY:
                require(new.bytes(b) == buf, 'wrong replacement')
            elif old.index != check.index:
                require(old.digest(a) == new.digest(b), 'unexpected write '+old.sub)
    Path('work/report.json').write_text(json.dumps(dict(partitions=sizes, images=reports,
        control=name, hardware_tested=False, online_ota_compatible=False), indent=2))
    print(f'::notice::Read back {name} control, 34 records, only Recovery and VERIFY changed, CRC valid')
    out.unlink()


if __name__ == '__main__':
    try:
        main()
    except Exception as error:
        print('::error::'+repr(error))
        raise
