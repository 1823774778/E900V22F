"""Offline editing via e2fsprogs plus read-back of extents, ownership, mode and inline xattrs."""
import os
from pathlib import Path
import re
import shutil
import struct
import subprocess

from .panel import require


class Reader:
    """Small, read-only reader for the extents-only, 4 KiB 8188 ext4 images."""
    def __init__(self, image):
        self.fd = image.open('rb')
        self.size = image.stat().st_size
        sb = self.read(1024, 1024)
        self.inodes, self.blocks = struct.unpack_from('<II', sb)
        self.per_group, = struct.unpack_from('<I', sb, 40)
        self.inode_size, = struct.unpack_from('<H', sb, 88)
        self.free, = struct.unpack_from('<I', sb, 12)
        require(sb[56:58] == b'\x53\xef' and self.inode_size == 256 and self.blocks*4096 == self.size
                and struct.unpack_from('<I', sb, 24)[0] == 2 and struct.unpack_from('<I', sb, 96)[0] == 0x42,
                'unsupported ext4 geometry or flags')

    def __enter__(self):
        return self

    def __exit__(self, *_):
        self.fd.close()

    def read(self, offset, size):
        require(0 <= offset <= offset + size <= self.size, 'ext4 read outside partition')
        self.fd.seek(offset)
        data = self.fd.read(size)
        require(len(data) == size, 'truncated ext4')
        return data

    def inode(self, number):
        require(1 <= number <= self.inodes, 'invalid inode')
        group, idx = divmod(number-1, self.per_group)
        table, = struct.unpack('<I', self.read(4096 + group*32 + 8, 4))
        return self.read(table*4096 + idx*self.inode_size, self.inode_size)

    def extents(self, data, expected=None):
        magic, count, _, depth = struct.unpack_from('<4H', data)
        require(magic == 0xf30a and (expected is None or depth == expected) and depth < 5
                and 12*(count+1) <= len(data), 'invalid extent tree')
        for i in range(count):
            off = (i+1)*12
            if depth:
                low, high = struct.unpack_from('<IH', data, off+4)
                yield from self.extents(self.read(((high << 32) | low)*4096, 4096), depth-1)
            else:
                logical, length, high, low = struct.unpack_from('<IHHI', data, off)
                if length <= 32768:
                    yield logical*4096, ((high << 32) | low)*4096, length*4096

    def content(self, inode):
        length, = struct.unpack_from('<I', inode, 4)
        require(length <= self.size and struct.unpack_from('<I', inode, 32)[0] & 0x80000, 'non-extent inode')
        out = bytearray(length)
        for begin, source, amount in self.extents(inode[40:100]):
            if begin < length:
                amount = min(amount, length-begin)
                out[begin:begin+amount] = self.read(source, amount)
        return bytes(out)

    def entries(self, inode):
        require(struct.unpack_from('<H', inode)[0] & 0xf000 == 0x4000, 'expected directory')
        data = self.content(inode)
        pos = 0
        while pos < len(data):
            ino, step, nlen = struct.unpack_from('<IHB', data, pos)
            require(step >= 8+nlen and step % 4 == 0 and pos+step <= len(data), 'invalid directory entry')
            name = data[pos+8:pos+8+nlen].decode('utf8')
            if ino and name not in ('.', '..'):
                yield name, ino
            pos += step

    def find(self, path):
        node = self.inode(2)
        for segment in path.strip('/').split('/'):
            if not segment:
                continue
            number = dict(self.entries(node)).get(segment)
            if number is None:
                return None
            node = self.inode(number)
        return node

    def file(self, path):
        node = self.find(path)
        if node is None:
            raise FileNotFoundError(path)
        return self.content(node)

    @staticmethod
    def metadata(inode):
        mode, uid = struct.unpack_from('<HH', inode)
        gid, = struct.unpack_from('<H', inode, 24)
        start = 128 + struct.unpack_from('<H', inode, 128)[0]
        require(struct.unpack_from('<I', inode, start)[0] == 0xea020000, 'missing inline xattrs')
        base = pos = start + 4
        while pos + 16 <= len(inode):
            nlen, namespace, value_off, _, size = struct.unpack_from('<BBHII', inode, pos)
            if not nlen:
                break
            if namespace == 6 and inode[pos+16:pos+16+nlen] == b'selinux':
                return mode, uid, gid, inode[base+value_off:base+value_off+size]
            pos += (16 + nlen + 3) & ~3
        raise ValueError('missing SELinux context')


def native(path):
    absolute = Path(path).resolve().as_posix()
    if os.name == 'nt':
        absolute = '/cygdrive/' + absolute[0].lower() + absolute[2:]
    require('"' not in absolute and '\n' not in absolute, 'unsupported build path')
    return absolute


def tool(name, args, log):
    root = Path(__file__).resolve().parents[2] / 'work/cygwin'
    env = {**os.environ, 'LC_ALL': 'C'}
    if os.name == 'nt':
        env['PATH'] = os.pathsep.join([str(root / 'bin'), str(root / 'usr/sbin'), env['PATH']])
        executable = root / 'usr/sbin' / (name + '.exe')
    else:
        executable = shutil.which(name) or '/usr/sbin/' + name
    result = subprocess.run([executable, *args], env=env, stdin=subprocess.DEVNULL, stdout=subprocess.PIPE, stderr=subprocess.PIPE)
    log.write_bytes(result.stdout + result.stderr)
    errors = [line for line in result.stderr.decode(errors='replace').splitlines()
              if line and not line.startswith(('debugfs ', 'e2fsck '))]
    require(result.returncode == 0 and not errors, f'{name} failed: {errors[:4]}, see {log}')


class Transaction:
    """Stage only whitelisted, named paths in a freshly unpacked image. Verify all writes before packing."""
    def __init__(self, image):
        self.image = image
        self.stage = image.parent / (image.stem + '-stage')
        self.stage.mkdir(exist_ok=True)
        self.reader = Reader(image)
        self.commands = []
        self.files, self.metadata = {}, {}
        self.removed = set()

    def __enter__(self):
        return self

    def __exit__(self, kind, *_):
        self.reader.fd.close()
        if kind is not None:
            return
        script = self.image.with_suffix('.debugfs.txt')
        script.write_bytes(('\n'.join(self.commands) + '\n').encode())
        tool('debugfs', ['-w', '-f', native(script), native(self.image)], self.image.with_suffix('.debugfs.log'))
        tool('e2fsck', ['-fn', native(self.image)], self.image.with_suffix('.e2fsck.log'))
        with Reader(self.image) as fs:
            for name in self.removed:
                require(fs.find(name) is None, 'not removed: ' + name)
            for name, meta in self.metadata.items():
                node = fs.find(name)
                require(node is not None, 'file not installed: ' + name)
                require(fs.metadata(node) == meta, 'wrong metadata: ' + name)
                if name in self.files:
                    require(fs.content(node) == self.files[name].read_bytes(), 'file differs: ' + name)
            print(f'{self.image.name} e2fsck clean, {len(self.files)} files read back, {fs.free*4096} bytes free')

    @staticmethod
    def check(name):
        require(re.fullmatch(r'/[A-Za-z0-9_./+@=-]+', name) and '..' not in name.split('/'), 'invalid image path ' + name)

    def remove(self, name):
        self.check(name)
        node = self.reader.find(name)
        require(node is not None, 'expected original: ' + name)
        if struct.unpack_from('<H', node)[0] & 0xf000 == 0x4000:
            for child, _ in self.reader.entries(node):
                self.remove(name + '/' + child)
            self.commands.append('rmdir ' + name)
        else:
            self.commands.append('rm ' + name)
        self.removed.add(name)

    def attrs(self, name, mode, uid, gid, context):
        self.metadata[name] = (mode, uid, gid, context)
        file = self.stage / f'context-{len(self.metadata)}'
        file.write_bytes(context)
        self.commands.extend([f'sif {name} mode 0{mode:o}', f'sif {name} uid {uid}', f'sif {name} gid {gid}',
                              f'ea_set -f "{native(file)}" {name} security.selinux'])

    def new_context(self, name):
        if self.image.stem == 'vendor' and (name == '/app' or name.startswith('/app/')):
            return b'u:object_r:vendor_app_file:s0\0'
        require(self.image.stem == 'system', 'vendor file needs a context template')
        return b'u:object_r:system_file:s0\0'

    def mkdir(self, name):
        self.check(name)
        require(self.reader.find(name) is None and name not in self.metadata, 'existing directory ' + name)
        parent, leaf = name.rsplit('/', 1)
        self.commands.extend([f"cd {parent or '/'}", 'mkdir ' + leaf, 'cd /'])
        self.attrs(name, 0o40755, 0, 0, self.new_context(name))

    def write(self, name, payload, *, template=None):
        self.check(name)
        require(name not in self.metadata, 'duplicate write ' + name)
        node = self.reader.find(name)
        if node is not None:
            require(struct.unpack_from('<H', node)[0] & 0xf000 == 0x8000, 'not a regular file ' + name)
            metadata = self.reader.metadata(node)
            self.commands.append('rm ' + name)
        elif template:
            metadata = self.reader.metadata(self.reader.find(template))
        else:
            metadata = (0o100644, 0, 0, self.new_context(name))
        if isinstance(payload, bytes):
            file = self.stage / (str(len(self.metadata)) + '-' + name.rsplit('/', 1)[1])
            file.write_bytes(payload)
        else:
            file = Path(payload)
        require(file.is_file() and file.stat().st_size > 0, 'missing payload ' + name)
        self.files[name] = file
        # Old debugfs resolves write destinations relative to the working directory.
        parent, leaf = name.rsplit('/', 1)
        self.commands.extend([f"cd {parent or '/'}", f'write "{native(file)}" {leaf}', 'cd /'])
        self.attrs(name, *metadata)

    def edit(self, name, change):
        data = self.reader.file(name)
        self.write(name, change(data))
