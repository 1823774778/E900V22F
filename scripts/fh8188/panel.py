"""Wire the E900V22F AZ201-2G front panel to the LED class used by FH's system service.

GPIO indices are for the E900V22F AZ201 2G board only. Phandles are looked up
in the 8188 FDT. No raw GPIO exports or other board changes.
"""
import gzip
import hashlib
import struct

BASE_SHA256 = 'c559776f00fe42bc204cbb78b42cbdc365a0c5f4ac7eb8c187dd69d809712429'
BOARD = b'gxlx3_az201_2g\0'
AO = '/pinctrl@14/bank@14'
PERIPHS = '/pinctrl@4b0/bank@4b0'
RC = '/rc@c8100580'
LEDS = {
    'sys_green': (AO, 3, 'on'), 'sys_red': (PERIPHS, 76, 'off'),
    'net_green': (AO, 2, 'off'), 'net_red': (AO, 5, 'on'),
    'remote_led': (AO, 6, 'on'),
}


def require(ok, reason):
    if not ok:
        raise ValueError(reason)


def cells(*values):
    return struct.pack('>' + 'I' * len(values), *values)


def align4(data):
    return data + b'\0' * (-len(data) % 4)


class Fdt:
    """Read flattened properties and node spans, preserving the original token and string data."""
    def __init__(self, slot):
        self.slot = slot
        h = struct.unpack_from('>10I', slot)
        magic, size, start, string_pos, reserved, version, _, _, nstrings, nstruct = h
        require(magic == 0xd00dfeed and version == 17 and 40 <= reserved < start and
                start + nstruct == string_pos and string_pos + nstrings == size <= len(slot), 'bad FDT header')
        self.start, self.end = start, string_pos
        self.strings = slot[string_pos:size]
        self.props, self.spans, self.insert = {}, {}, {}
        path, offset = [], start
        while offset < string_pos:
            token, = struct.unpack_from('>I', slot, offset)
            begin = offset
            offset += 4
            if token == 1:
                stop = slot.index(b'\0', offset, string_pos)
                name = slot[offset:stop].decode('ascii')
                key = (path[-1][0] if path else '') + ('/' + name if name else '')
                require(key not in self.props, 'duplicate FDT node')
                self.props[key] = {}
                offset = (stop + 4) & ~3
                path.append((key, begin))
                self.insert[key] = offset
            elif token == 3:
                length, nameoff = struct.unpack_from('>II', slot, offset)
                key = path[-1][0]
                offset += 8
                name = self.strings[nameoff:self.strings.index(b'\0', nameoff)].decode('ascii')
                require(offset + length <= string_pos and name not in self.props[key], 'bad FDT property')
                self.props[key][name] = slot[offset:offset+length]
                offset = (offset + length + 3) & ~3
                self.insert[key] = offset
            elif token == 2:
                key, first = path.pop()
                self.spans[key] = (first, offset)
            elif token == 4:
                continue
            elif token == 9:
                require(not path and offset == string_pos, 'unexpected FDT end')
                break
            else:
                raise ValueError('invalid FDT token')
        else:
            raise ValueError('missing FDT end')

    def gpio(self, bank, index):
        props = self.props[bank]
        require('gpio-controller' in props and props['#gpio-cells'] == cells(2), 'invalid GPIO controller')
        return props['phandle'] + cells(index, 0)


def target(data):
    magic, version, count = struct.unpack_from('<4sII', data)
    require(magic == b'AML_' and version == 2 and 0 < count < 32, 'not an AML v2 DT image')
    result = []
    end = 12 + count * 56
    for i in range(count):
        offset, size = struct.unpack_from('<II', data, 12 + 56*i + 48)
        require(offset % 2048 == 0 and offset >= end and offset + size <= len(data), 'invalid DT slot')
        end = offset + size
        tree = Fdt(data[offset:end])
        if tree.props[''].get('amlogic-dt-id') == BOARD:
            result.append((offset, end, tree))
    require(len(result) == 1, 'expected exactly one AZ201 2G board')
    return result[0]


def expected(tree):
    props = {k: v.copy() for k, v in tree.props.items() if not k.startswith('/gpioleds/')}
    props[RC].update(led_blink=cells(1), led_blink_frq=cells(100), led_default_state=cells(1))
    for label, (bank, index, state) in LEDS.items():
        child = {'label': label.encode() + b'\0', 'gpios': tree.gpio(bank, index),
                 'default-state': state.encode() + b'\0'}
        if label == 'remote_led':
            child['linux,default-trigger'] = b'rc_feedback\0'
        props['/gpioleds/' + label] = child
    return props


def verify(original, patched):
    before, after = gzip.decompress(original), gzip.decompress(patched)
    start, end, old = target(before)
    a, b, new = target(after)
    require((a, b) == (start, end) and before[:start] == after[:a] and before[end:] == after[b:], 'unrelated board changed')
    require(new.props == expected(old), 'unexpected DT property change')
    require(old.slot[40:old.start] == new.slot[40:new.start], 'FDT reserve map changed')


def patch(original):
    require(hashlib.sha256(original).hexdigest() == BASE_SHA256, 'unknown 8188 DT image')
    data = gzip.decompress(original)
    start, end, tree = target(data)
    require(tree.props['/gpioleds'] == {'compatible': b'gpio-leds\0', 'status': b'okay\0'}, 'LED class missing')
    require(tree.props['/gpioleds/sys_led']['gpios'] == tree.gpio(PERIPHS, 76), 'unexpected power LED')
    require(tree.props['/sysled']['status'] == b'disabled\0', 'competing LED driver')
    require(tree.props[RC]['status'] == b'okay\0', 'IR driver disabled')
    require(not any(tree.slot[tree.end + len(tree.strings):]), 'DT slot has nonzero trailer')
    wanted = expected(tree)
    strings = bytearray(tree.strings)

    def prop(name, value):
        key = name.encode() + b'\0'
        offset = strings.find(key)
        if offset < 0:
            offset = len(strings)
            strings.extend(key)
        return cells(3, len(value), offset) + align4(value)

    rc = b''.join(prop(k, v) for k, v in wanted[RC].items() if k not in tree.props[RC])
    panel = bytearray()
    for label in LEDS:
        panel.extend(cells(1) + align4(label.encode() + b'\0'))
        for key, value in wanted['/gpioleds/' + label].items():
            panel.extend(prop(key, value))
        panel.extend(cells(2))
    pos = tree.insert[RC]
    changes = [(pos, pos, rc), (tree.insert['/gpioleds'], tree.spans['/gpioleds'][1]-4, panel)]
    result = bytearray(tree.slot[:tree.end])
    for left, right, replacement in sorted(changes, reverse=True):
        result[left:right] = replacement
    n = len(result)
    result.extend(strings)
    require(len(result) <= end-start, 'DT slot too small')
    for at, value in [(4, len(result)), (12, n), (32, len(strings)), (36, n-tree.start)]:
        struct.pack_into('>I', result, at, value)
    patched = gzip.compress(data[:start] + result.ljust(end-start, b'\0') + data[end:], compresslevel=9, mtime=0)
    verify(original, patched)
    return patched
