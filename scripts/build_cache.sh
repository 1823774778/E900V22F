#!/usr/bin/env bash
# Fresh, empty 1 GiB cache for all four GXLX3 DTs. Never copy a donor's logs or recovery state.
set -euo pipefail
image=work/stock/cache.raw
mnt=work/cache-mount
test ! -e "$image" && test ! -L "$image" || { echo 'unexpected existing cache image'; exit 1; }
mkdir "$mnt"
truncate -s 1G "$image"
mke2fs -q -F -t ext4 -b 4096 -I 256 -m 0 -L cache -E lazy_itable_init=0 \
  -O none,ext_attr,resize_inode,filetype,extent,sparse_super,large_file,uninit_bg "$image"
sudo mount -o loop,rw,nosuid,nodev,noexec "$image" "$mnt"
trap 'sudo umount "$mnt"' EXIT
sudo python3 - <<'PY'
import os
from pathlib import Path
root = Path('work/cache-mount')
assert list(root.iterdir()) == [root / 'lost+found']
for path in (root, root / 'lost+found'):
    os.setxattr(path, 'security.selinux', b'u:object_r:cache_file:s0\0')
    assert os.getxattr(path, 'security.selinux').rstrip(b'\0') == b'u:object_r:cache_file:s0'
PY
sudo umount "$mnt"
trap - EXIT
e2fsck -fn "$image" 2>&1 | tee work/e2fsck-cache.txt
